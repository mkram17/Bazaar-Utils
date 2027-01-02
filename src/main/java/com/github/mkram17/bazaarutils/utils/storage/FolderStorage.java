package com.github.mkram17.bazaarutils.utils.storage;

import com.github.mkram17.bazaarutils.core.lifecycle.FlushableIO;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.io.FileIO;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.mojang.serialization.Codec;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Folder-backed JSON storage managing one {@link DataStorage} per {@code <id>.json} file
 * under {@link DataStorage#DEFAULT_PATH}{@code /<folder>/}.
 */
@NullMarked
public class FolderStorage<T> implements FlushableIO {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(FolderStorage.class);
    private final ErrorSource.Scope errors = ErrorSource.scope("storage/folder");

    private final int version;
    private final String folder;
    private final Function<Integer, Codec<T>> codec;
    private final Map<String, DataStorage<T>> storages = new LinkedHashMap<>();
    private final Path folderPath;

    public FolderStorage(int version, String folder, Function<Integer, Codec<T>> codec) {
        this.version = version;
        this.folder = folder;
        this.codec = codec;
        this.folderPath = DataStorage.DEFAULT_PATH.resolve(folder);
        load();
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
        storages.values().forEach(DataStorage::flush);
    }

    public void add(T value) {
        set(String.valueOf(value.hashCode()), value);
    }

    public void set(String id, T value) {
        // computeIfAbsent only seeds brand-new entries — existing entries keep whatever was
        // loaded from disk, so set(value) must still run afterwards.
        storages.computeIfAbsent(id, ignoredKey -> new DataStorage<>(
                version,
                () -> value,
                folder + "/" + id,
                codec
        )).set(value);
    }

    public @Nullable T get(String id) {
        DataStorage<T> storage = storages.get(id);
        return storage != null ? storage.get() : null;
    }

    public void remove(String id) {
        DataStorage<T> storage = storages.remove(id);
        if (storage != null) storage.delete();
    }

    public Map<String, T> getAll() {
        Map<String, T> result = new LinkedHashMap<>();
        storages.forEach((key, storage) -> result.put(key, storage.get()));
        return Collections.unmodifiableMap(result);
    }

    public boolean contains(String id) {
        return storages.containsKey(id);
    }

    public void refresh() {
        storages.values().forEach(DataStorage::cancelPendingSave);
        storages.clear();
        load();
    }

    private void load() {
        try {
            FileIO.ensureDirectory(folderPath);
        } catch (IOException e) {
            PlayerChat.error(
                    LOG,
                    errors.of("mkdir").with(folder),
                    "Failed to create folder storage directory for " + folder,
                    e,
                    ErrorReport.create()
                            .field("folder", folder)
                            .field("path", folderPath));
            return;
        }

        try (Stream<Path> files = Files.list(folderPath)) {
            files.filter(Files::isRegularFile)
                    .forEach(file -> FileIO.Format.JSON.stripExtension(file).ifPresent(id -> {
                        DataStorage<T> loaded = DataStorage.loadExisting(version, folder + "/" + id, codec);
                        if (loaded != null) {
                            storages.put(id, loaded);
                        }
                    }));
        } catch (IOException exception) {
            PlayerChat.error(
                    LOG,
                    errors.of("list").with(folder),
                    "Failed to list folder storage directory for " + folder,
                    exception,
                    ErrorReport.create()
                            .field("folder", folder)
                            .field("path", folderPath));
            return;
        }

        LOG.debug("Loaded folder={} entries={}", folder, storages.size());
    }
}
