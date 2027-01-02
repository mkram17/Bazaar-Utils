package com.github.mkram17.bazaarutils.utils.storage;

import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.core.lifecycle.FlushableIO;
import com.github.mkram17.bazaarutils.utils.FabricEnvironment;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.io.AsyncWriter;
import com.github.mkram17.bazaarutils.utils.io.FileIO;
import com.github.mkram17.bazaarutils.utils.io.JsonIO;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;

import com.mojang.serialization.Codec;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * Single-file versioned JSON storage backed by {@link AsyncWriter}.
 *
 * <p>Writes stage snapshots in O(1) for debounced off-thread persistence and drain synchronously
 * at client shutdown via {@link #ON_STOPPING} ({@code Priority.NORMAL}).
 */
@NullMarked
public class DataStorage<T> implements FlushableIO {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(DataStorage.class);

    private static final ErrorSource.Scope ERRORS = ErrorSource.scope("storage/data");

    private static final Duration DRAIN_TIMEOUT = Duration.ofSeconds(5);

    public static final Path DEFAULT_PATH = FabricEnvironment.getModConfigDir().resolve("data");

    private static final Set<DataStorage<?>> INSTANCES = ConcurrentHashMap.newKeySet();

    @FlushableIO.Managed
    public static final FlushableIO ON_STOPPING = FlushableIO.of("DataStorage", DataStorage::flushAll);

    private final GenerationKeyed.Counter generation = GenerationKeyed.counter();

    private final int version;
    private final Function<Integer, Codec<T>> codec;
    private final Path path;
    private final StoragePolicy policy;

    private final AsyncWriter<T> writer;

    private volatile T data;

    private final Object updateLock = new Object();

    private DataStorage(
            int version,
            Function<Integer, Codec<T>> codec,
            Path path,
            StoragePolicy policy,
            T data
    ) {
        this.version = version;
        this.codec = codec;
        this.path = path;
        this.policy = policy;
        this.writer = JsonIO.asyncVersionedWriter(
                version,
                codec.apply(version),
                savedPath -> LOG.debug("Saved {} (v{})", DataStorage.DEFAULT_PATH.relativize(savedPath), version),
                this::reportSaveFailure
        );
        this.data = data;
        INSTANCES.add(this);
    }

    public DataStorage(
            int version,
            Supplier<T> defaultData,
            String fileName,
            Function<Integer, Codec<T>> codec,
            StoragePolicy policy
    ) {
        this.version = version;
        this.codec = codec;
        this.path = FileIO.Format.JSON.resolve(DEFAULT_PATH, fileName);
        this.policy = policy;
        this.writer = JsonIO.asyncVersionedWriter(
                version,
                codec.apply(version),
                savedPath -> LOG.debug("Saved {} (v{})", DataStorage.DEFAULT_PATH.relativize(savedPath), version),
                this::reportSaveFailure
        );
        this.data = load(defaultData);
        INSTANCES.add(this);
    }

    public DataStorage(int version, Supplier<T> defaultData, String fileName, Function<Integer, Codec<T>> codec) {
        this(version, defaultData, fileName, codec, StoragePolicy.DEFAULT);
    }

    public DataStorage(int version, Supplier<T> defaultData, String fileName, Codec<T> codec) {
        this(version, defaultData, fileName, ignoredVersion -> codec, StoragePolicy.DEFAULT);
    }

    public DataStorage(Supplier<T> defaultData, String fileName, Codec<T> codec) {
        this(0, defaultData, fileName, ignoredVersion -> codec, StoragePolicy.DEFAULT);
    }

    @Override
    public String ioName() {
        return DEFAULT_PATH.relativize(path).toString();
    }

    @Override
    public void flush() {
        writer.drainSync(DRAIN_TIMEOUT);
    }

    /** Synchronously drains all live {@link DataStorage} instances to disk. */
    public static void flushAll() {
        for (DataStorage<?> storage : List.copyOf(INSTANCES)) {
            storage.flush();
        }
    }

    static <T> @Nullable DataStorage<T> loadExisting(int version, String fileName, Function<Integer, Codec<T>> codec) {
        Path path = FileIO.Format.JSON.resolve(DEFAULT_PATH, fileName);
        if (!Files.exists(path)) return null;

        try {
            var result = JsonIO.readAndMigrate(path, version, codec);
            DataStorage<T> storage = new DataStorage<>(version, codec, path, StoragePolicy.DEFAULT, result.value());
            if (result.migrated()) {
                storage.save();
            }

            LOG.debug("Loaded {} (v{})", DEFAULT_PATH.relativize(path), version);

            return storage;
        } catch (Exception e) {
            reportLoadFailure(path, "ignoring corrupt file", e);
            FileIO.quarantineFile(path);

            return null;
        }
    }

    void cancelPendingSave() {
        synchronized (updateLock) {
            writer.cancel(path);
            INSTANCES.remove(this);
        }
    }

    public Generation generation() {
        return Generation.of(generation);
    }

    public T get() {
        return data;
    }

    public void set(T newData) {
        synchronized (updateLock) {
            this.data = newData;
            writer.stage(path, newData);
            generation.bump();
        }
    }

    public T replace(UnaryOperator<T> updater) {
        synchronized (updateLock) {
            T next = updater.apply(this.data);
            this.data = next;

            writer.stage(path, next);
            generation.bump();

            return next;
        }
    }

    public boolean replaceIfChanged(UnaryOperator<T> updater) {
        synchronized (updateLock) {
            T current = this.data;
            T next = updater.apply(current);
            if (Objects.equals(current, next)) return false;

            this.data = next;
            writer.stage(path, next);
            generation.bump();

            return true;
        }
    }

    public void save() {
        synchronized (updateLock) {
            writer.stage(path, data);
        }
    }

    public void delete() {
        synchronized (updateLock) {
            writer.delete(path);
            generation.bump();
        }
    }

    private T load(Supplier<T> defaultData) {
        if (!Files.exists(path)) {
            try {
                FileIO.ensureDirectory(path.getParent());
            } catch (IOException e) {
                PlayerChat.error(
                        LOG,
                        ERRORS.of("mkdir"),
                        "Failed to create data directory",
                        e,
                        ErrorReport.create().field("path", path.getParent()));
            }

            LOG.debug("No existing data at {} — initialising defaults", path);

            return defaultData.get();
        }

        try {
            var result = JsonIO.readAndMigrate(path, this.version, codec);
            if (result.migrated()) {
                writer.stage(path, result.value());
            }

            LOG.debug("Loaded {} (v{})", DataStorage.DEFAULT_PATH.relativize(path), this.version);

            return result.value();
        } catch (Exception e) {
            reportLoadFailure(path, "applying " + policy.corruption().getSerializedName() + " policy", e);

            return policy.corruption().recover(path, e, defaultData);
        }
    }

    private static void reportLoadFailure(Path path, String resolution, Exception e) {
        String relPath = DEFAULT_PATH.relativize(path).toString();

        PlayerChat.error(
                LOG,
                ERRORS.of("load"),
                "Failed to load " + relPath + ", " + resolution,
                e,
                ErrorReport.create().field("path", relPath));
    }

    private void reportSaveFailure(Path failedPath, Exception exception) {
        Path relPath = DataStorage.DEFAULT_PATH.relativize(failedPath);

        PlayerChat.errorThrottled(
                LOG,
                ERRORS.of("save").with(relPath),
                Duration.ofSeconds(60),
                "Failed to save " + relPath + " — data may be lost",
                exception,
                ErrorReport.create().field("path", failedPath));
    }
}
