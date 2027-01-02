package com.github.mkram17.bazaarutils.utils.storage;

import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.core.lifecycle.FlushableIO;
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
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

/**
 * Folder-backed versioned JSON storage backed by a single path-keyed {@link AsyncWriter},
 * storing one {@code <id>.json} file per entry under {@link DataStorage#DEFAULT_PATH}{@code /<folder>/}.
 *
 * <p>Writes stage immutable snapshots in O(1) for debounced off-thread persistence and drain
 * synchronously at client shutdown via {@link #ON_STOPPING} ({@code Priority.NORMAL}).
 */
@NullMarked
public class FolderStorage<T> implements FlushableIO {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(FolderStorage.class);

    private static final ErrorSource.Scope ERRORS = ErrorSource.scope("storage/folder");

    private static final Duration DRAIN_TIMEOUT = Duration.ofSeconds(5);

    private static final Set<FolderStorage<?>> INSTANCES = ConcurrentHashMap.newKeySet();

    @FlushableIO.Managed
    public static final FlushableIO ON_STOPPING = FlushableIO.of("FolderStorage", FolderStorage::flushAll);

    private final GenerationKeyed.Counter generation = GenerationKeyed.counter();

    private final int version;
    private final String folder;
    private final Function<Integer, Codec<T>> codec;
    private final Path folderPath;
    private final AsyncWriter<T> writer;

    private final Object entriesLock = new Object();
    private final Map<String, T> entries = new LinkedHashMap<>();

    public FolderStorage(int version, String folder, Function<Integer, Codec<T>> codec) {
        this.version = version;
        this.folder = folder;
        this.codec = codec;
        this.folderPath = DataStorage.DEFAULT_PATH.resolve(folder);
        this.writer = JsonIO.asyncVersionedWriter(
                version,
                codec.apply(version),
                savedPath -> LOG.debug("Saved {} (v{})", DataStorage.DEFAULT_PATH.relativize(savedPath), version),
                this::reportSaveFailure
        );
        load();
        INSTANCES.add(this);
    }

    public FolderStorage(int version, String folder, Codec<T> codec) {
        this(version, folder, ignoredVersion -> codec);
    }

    public FolderStorage(String folder, Codec<T> codec) {
        this(0, folder, ignoredVersion -> codec);
    }

    @Override
    public String ioName() {
        return "folder:" + folder;
    }

    @Override
    public void flush() {
        writer.drainSync(DRAIN_TIMEOUT);
    }

    /** Synchronously drains all live {@link FolderStorage} instances to disk. */
    public static void flushAll() {
        for (FolderStorage<?> storage : List.copyOf(INSTANCES)) {
            storage.flush();
        }
    }

    public Generation generation() {
        return Generation.of(generation);
    }

    public void add(T value) {
        set(String.valueOf(value.hashCode()), value);
    }

    public void set(String id, T value) {
        synchronized (entriesLock) {
            entries.put(id, value);
            writer.stage(pathFor(id), value);
            generation.bump();
        }
    }

    public T replace(String id, Supplier<T> defaultValue, UnaryOperator<T> updater) {
        synchronized (entriesLock) {
            T current = entries.get(id);
            T next = updater.apply(current != null ? current : defaultValue.get());
            entries.put(id, next);
            writer.stage(pathFor(id), next);
            generation.bump();

            return next;
        }
    }

    public boolean replaceIfChanged(String id, Supplier<T> defaultValue, UnaryOperator<T> updater) {
        synchronized (entriesLock) {
            T current = entries.get(id);
            T base = current != null ? current : defaultValue.get();
            T next = updater.apply(base);
            if (current != null && Objects.equals(current, next)) return false;

            entries.put(id, next);
            writer.stage(pathFor(id), next);
            generation.bump();

            return true;
        }
    }

    public @Nullable T get(String id) {
        synchronized (entriesLock) {
            return entries.get(id);
        }
    }

    public void remove(String id) {
        synchronized (entriesLock) {
            if (entries.remove(id) == null) return;

            writer.delete(pathFor(id));
            generation.bump();
        }
    }

    public Map<String, T> getAll() {
        synchronized (entriesLock) {
            return Collections.unmodifiableMap(new LinkedHashMap<>(entries));
        }
    }

    public boolean contains(String id) {
        synchronized (entriesLock) {
            return entries.containsKey(id);
        }
    }

    public void refresh() {
        synchronized (entriesLock) {
            writer.cancelAll();
            entries.clear();
            load();
            generation.bump();
        }
    }

    private Path pathFor(String id) {
        return FileIO.Format.JSON.resolve(folderPath, id);
    }

    private void load() {
        try {
            FileIO.ensureDirectory(folderPath);
        } catch (IOException e) {
            PlayerChat.error(
                    LOG,
                    ERRORS.of("mkdir").with(folder),
                    "Failed to create folder storage directory for " + folder,
                    e,
                    ErrorReport.create()
                            .field("folder", folder)
                            .field("path", folderPath));
            return;
        }

        try (Stream<Path> files = Files.list(folderPath)) {
            files.filter(Files::isRegularFile)
                    .forEach(file -> FileIO.Format.JSON.stripExtension(file).ifPresent(id -> loadEntry(id, file)));
        } catch (IOException exception) {
            PlayerChat.error(
                    LOG,
                    ERRORS.of("list").with(folder),
                    "Failed to list folder storage directory for " + folder,
                    exception,
                    ErrorReport.create()
                            .field("folder", folder)
                            .field("path", folderPath));
            return;
        }

        LOG.debug("Loaded folder={} entries={}", folder, entries.size());
    }

    private void loadEntry(String id, Path file) {
        try {
            var result = JsonIO.readAndMigrate(file, version, codec);
            entries.put(id, result.value());
            if (result.migrated()) {
                writer.stage(file, result.value());
            }
        } catch (Exception e) {
            String relPath = DataStorage.DEFAULT_PATH.relativize(file).toString();
            PlayerChat.error(
                    LOG,
                    ERRORS.of("load"),
                    "Failed to load " + relPath + ", ignoring corrupt file",
                    e,
                    ErrorReport.create()
                            .field("folder", folder)
                            .field("path", relPath));
            FileIO.quarantineFile(file);
        }
    }

    private void reportSaveFailure(Path failedPath, Exception exception) {
        Path relPath = DataStorage.DEFAULT_PATH.relativize(failedPath);

        PlayerChat.errorThrottled(
                LOG,
                ERRORS.of("save").with(relPath),
                Duration.ofSeconds(60),
                "Failed to save " + relPath + " — data may be lost",
                exception,
                ErrorReport.create()
                        .field("folder", folder)
                        .field("path", failedPath));
    }
}
