package com.github.mkram17.bazaarutils.utils.storage;

import com.github.mkram17.bazaarutils.core.lifecycle.FlushableIO;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.core.module.InitPhase;
import com.github.mkram17.bazaarutils.utils.FabricEnvironment;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.io.FileIO;
import com.github.mkram17.bazaarutils.utils.io.JsonIO;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.mojang.serialization.Codec;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.TimePassed;
import tech.thatgravyboat.skyblockapi.api.events.time.TickEvent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

public class DataStorage<T> implements FlushableIO {
    private static final @NotNull BazaarUtilsLogger LOG = BazaarUtilsLogger.of(DataStorage.class);
    private static final @NotNull ErrorSource.Scope ERRORS = ErrorSource.scope("storage/data");

    public static final @NotNull Path DEFAULT_PATH = FabricEnvironment.getModConfigDir().resolve("data");

    private static final @NotNull Set<DataStorage<?>> REQUIRES_SAVE = ConcurrentHashMap.newKeySet();

    @BazaarUtilsModule(phase = InitPhase.PRE_INIT)
    public static final class Listener {
        @Subscription
        @TimePassed(duration = "5s")
        private void onTick(@NotNull TickEvent ignored) {
            flushAll();
        }
    }

    @BazaarUtilsBinding
    public static final @NotNull FlushableIO ON_STOPPING = FlushableIO.of("DataStorage", DataStorage::flushAll);

    private final int version;
    private final @NotNull Function<Integer, Codec<T>> codec;
    private final @NotNull Codec<T> currentCodec;
    private final @NotNull Path path;
    private final @NotNull StoragePolicy policy;
    private volatile @NotNull T data;

    private DataStorage(
            int version,
            @NotNull Function<Integer, Codec<T>> codec,
            @NotNull Path path,
            @NotNull StoragePolicy policy,
            @NotNull T data
    ) {
        this.version = version;
        this.codec = codec;
        this.currentCodec = codec.apply(version);
        this.path = path;
        this.policy = policy;
        this.data = data;
    }

    public DataStorage(
            int version,
            @NotNull Supplier<T> defaultData,
            @NotNull String fileName,
            @NotNull Function<Integer, Codec<T>> codec,
            @NotNull StoragePolicy policy
    ) {
        this.version = version;
        this.codec = codec;
        this.currentCodec = codec.apply(version);
        this.path = FileIO.Format.JSON.resolve(DEFAULT_PATH, fileName);
        this.policy = policy;
        this.data = load(defaultData);
    }

    public DataStorage(int version, @NotNull Supplier<T> defaultData, @NotNull String fileName, @NotNull Function<Integer, Codec<T>> codec) {
        this(version, defaultData, fileName, codec, StoragePolicy.DEFAULT);
    }

    public DataStorage(int version, @NotNull Supplier<T> defaultData, @NotNull String fileName, @NotNull Codec<T> codec) {
        this(version, defaultData, fileName, ignoredVersion -> codec, StoragePolicy.DEFAULT);
    }

    public DataStorage(@NotNull Supplier<T> defaultData, @NotNull String fileName, @NotNull Codec<T> codec) {
        this(0, defaultData, fileName, ignoredVersion -> codec, StoragePolicy.DEFAULT);
    }

    @Override
    public @NotNull String ioName() {
        return DEFAULT_PATH.relativize(path).toString();
    }

    @Override
    public void flush() {
        if (!REQUIRES_SAVE.remove(this)) return;
        if (!saveToSystem()) {
            REQUIRES_SAVE.add(this);
        }
    }

    /**
     * Runs synchronously on the main thread. Encoding walks the live data, which {@link #edit} and its
     * callers mutate from the main thread — doing it off-thread throws ConcurrentModificationException
     * mid-encode and loses the save.
     */
    public static void flushAll() {
        if (REQUIRES_SAVE.isEmpty()) return;

        for (DataStorage<?> storage : List.copyOf(REQUIRES_SAVE)) {
            storage.flush();
        }
    }

    static <T> @Nullable DataStorage<T> loadExisting(int version, @NotNull String fileName, @NotNull Function<Integer, Codec<T>> codec) {
        Path path = FileIO.Format.JSON.resolve(DEFAULT_PATH, fileName);
        if (!Files.exists(path)) return null;

        try {
            var result = JsonIO.readAndMigrate(path, version, codec);
            DataStorage<T> storage = new DataStorage<>(version, codec, path, StoragePolicy.DEFAULT, result.value());
            if (result.migrated()) storage.save();

            LOG.debug("Loaded {} (v{})", DEFAULT_PATH.relativize(path), version);

            return storage;
        } catch (Exception e) {
            reportLoadFailure(path, "ignoring corrupt file", e);
            FileIO.quarantineFile(path);

            return null;
        }
    }

    void cancelPendingSave() {
        REQUIRES_SAVE.remove(this);
    }

    public @NotNull T get() {
        return data;
    }

    public void set(@NotNull T newData) {
        this.data = newData;
        save();
    }

    public void edit(@NotNull Consumer<T> modifier) {
        modifier.accept(data);
        save();
    }

    public void save() {
        REQUIRES_SAVE.add(this);
    }

    public void delete() {
        REQUIRES_SAVE.remove(this);
        try {
            Files.deleteIfExists(path);
            LOG.debug("Deleted {}", path);
        } catch (IOException e) {
            PlayerChat.error(
                    LOG,
                    ERRORS.of("delete"),
                    "Failed to delete " + DEFAULT_PATH.relativize(path),
                    e,
                    ErrorReport.create().field("path", path));
        }
    }

    private @NotNull T load(@NotNull Supplier<T> defaultData) {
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
            if (result.migrated()) save();

            LOG.debug("Loaded {} (v{})", DataStorage.DEFAULT_PATH.relativize(path), this.version);

            return result.value();
        } catch (Exception e) {
            reportLoadFailure(path, "applying " + policy.corruption().getSerializedName() + " policy", e);
            return policy.corruption().recover(path, e, defaultData);
        }
    }

    private static void reportLoadFailure(@NotNull Path path, @NotNull String resolution, @NotNull Exception e) {
        String relPath = DEFAULT_PATH.relativize(path).toString();

        PlayerChat.error(
                LOG,
                ERRORS.of("load"),
                "Failed to load " + relPath + ", " + resolution,
                e,
                ErrorReport.create().field("path", relPath));
    }

    private boolean saveToSystem() {
        LOG.trace("Saving {}", path);

        try {
            JsonIO.writeAtomic(path, version, currentCodec, data);
            LOG.debug("Saved {} (v{})", DataStorage.DEFAULT_PATH.relativize(path), version);

            return true;
        } catch (Exception exception) {
            Path relPath = DataStorage.DEFAULT_PATH.relativize(path);
            PlayerChat.errorThrottled(
                    LOG,
                    ERRORS.of("save").with(relPath),
                    Duration.ofSeconds(60),
                    "Failed to save " + relPath + " — data may be lost",
                    exception,
                    ErrorReport.create().field("path", path));

            return false;
        }
    }
}
