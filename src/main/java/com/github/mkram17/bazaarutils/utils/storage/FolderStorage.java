package com.github.mkram17.bazaarutils.utils.storage;

import com.github.mkram17.bazaarutils.utils.dumps.ErrorReport;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.mojang.serialization.Codec;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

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
public class FolderStorage<T> {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(FolderStorage.class);
    private static final String JSON_EXTENSION = ".json";

    private final int version;
    private final String folder;
    private final Function<Integer, Codec<T>> codec;
    private final Map<String, DataStorage<T>> storages = new LinkedHashMap<>();
    private final Path folderPath;

    public FolderStorage(int version, @NotNull String folder, @NotNull Function<Integer, Codec<T>> codec) {
        this.version = version;
        this.folder = folder;
        this.codec = codec;
        this.folderPath = DataStorage.DEFAULT_PATH.resolve(folder);
        load();
    }

    public FolderStorage(int version, @NotNull String folder, @NotNull Codec<T> codec) {
        this(version, folder, ignoredVersion -> codec);
    }

    public FolderStorage(@NotNull String folder, @NotNull Codec<T> codec) {
        this(0, folder, ignoredVersion -> codec);
    }

    public void add(@NotNull T value) {
        set(String.valueOf(value.hashCode()), value);
    }

    public void set(@NotNull String id, @NotNull T value) {
        // computeIfAbsent only seeds brand-new entries — existing entries keep whatever was
        // loaded from disk, so set(value) must still run afterwards.
        storages.computeIfAbsent(id, ignoredKey -> new DataStorage<>(
                version,
                () -> value,
                folder + "/" + id,
                codec
        )).set(value);
    }

    @Nullable
    public T get(@NotNull String id) {
        DataStorage<T> storage = storages.get(id);
        return storage != null ? storage.get() : null;
    }

    public void remove(@NotNull String id) {
        DataStorage<T> storage = storages.remove(id);
        if (storage != null) storage.delete();
    }

    public @NotNull Map<String, T> getAll() {
        Map<String, T> result = new LinkedHashMap<>();
        storages.forEach((key, storage) -> result.put(key, storage.get()));
        return Collections.unmodifiableMap(result);
    }

    public boolean contains(@NotNull String id) {
        return storages.containsKey(id);
    }

    public void refresh() {
        storages.values().forEach(DataStorage::cancelPendingSave);
        storages.clear();
        load();
    }

    private void load() {
        try {
            Files.createDirectories(folderPath);
        } catch (IOException e) {
            PlayerChat.error(
                    LOG,
                    "folder-storage-mkdir-failed:" + folder,
                    "Failed to create folder storage directory for " + folder,
                    e,
                    ErrorReport.create()
                            .field("folder", folder)
                            .field("path", ErrorReport.sanitizePath(folderPath)));
            return;
        }

        try (Stream<Path> files = Files.list(folderPath)) {
            files.filter(path -> Files.isRegularFile(path) && path.getFileName().toString().endsWith(JSON_EXTENSION))
                    .forEach(file -> {
                        String fileName = file.getFileName().toString();
                        String id = fileName.substring(0, fileName.length() - JSON_EXTENSION.length());

                        DataStorage<T> loaded = DataStorage.loadExisting(version, folder + "/" + id, codec);
                        if (loaded != null) {
                            storages.put(id, loaded);
                        }
                    });
        } catch (IOException exception) {
            PlayerChat.error(
                    LOG,
                    "folder-storage-list-failed:" + folder,
                    "Failed to list folder storage directory for " + folder,
                    exception,
                    ErrorReport.create()
                            .field("folder", folder)
                            .field("path", ErrorReport.sanitizePath(folderPath)));
            return;
        }

        LOG.debug("Loaded folder={} entries={}", folder, storages.size());
    }
}
