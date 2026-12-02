package com.github.mkram17.bazaarutils.utils.storage;

import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.mojang.serialization.Codec;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

public class FolderStorage<T> {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(FolderStorage.class);
    private final String folder;
    private final Codec<T> codec;
    private final Map<String, DataStorage<T>> storages = new LinkedHashMap<>();
    private final Path folderPath;

    public FolderStorage(@NotNull String folder, @NotNull Codec<T> codec) {
        this.folder = folder;
        this.codec = codec;
        this.folderPath = DataStorage.DEFAULT_PATH.resolve(folder);
        load();
    }

    public void add(@NotNull T value) {
        set(String.valueOf(value.hashCode()), value);
    }

    public void set(@NotNull String id, @NotNull T value) {
        final T captured = value;

        // computeIfAbsent only seeds the value for brand new entries — existing entries keep whatever
        // was loaded from disk, so the value has to be written explicitly afterwards.
        storages.computeIfAbsent(id, k -> new DataStorage<>(
                () -> captured,
                folder + "/" + id,
                codec
        )).set(captured);
    }

    @Nullable
    public T get(@NotNull String id) {
        DataStorage<T> s = storages.get(id);
        return s != null ? s.get() : null;
    }

    public void remove(@NotNull String id) {
        DataStorage<T> s = storages.remove(id);
        if (s != null) s.delete();
    }

    public @NotNull Map<String, T> getAll() {
        Map<String, T> result = new LinkedHashMap<>();
        storages.forEach((k, v) -> result.put(k, v.get()));
        return Collections.unmodifiableMap(result);
    }

    public boolean contains(@NotNull String id) {
        return storages.containsKey(id);
    }

    public void refresh() {
        storages.clear(); load();
    }

    private void load() {
        try {
            Files.createDirectories(folderPath);
        } catch (IOException e) {
            LOG.error("Failed to create folder storage directory — path={}", folderPath, e);

            return;
        }

        try (Stream<Path> files = Files.list(folderPath)) {
            files.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".json"))
                    .forEach(file -> {
                        String id = file.getFileName().toString().replace(".json", "");
                        try {
                            storages.put(id, new DataStorage<>(
                                    () -> { throw new IllegalStateException("No default for folder entry: %s".formatted(id)); },
                                    folder + "/" + id, codec
                            ));
                        } catch (Exception exception) {
                            LOG.error("Failed to load folder entry — skipping file={}", file, exception);
                        }
                    });
        } catch (IOException exception) {
            LOG.error("Failed to list folder storage directory — path={}", folderPath, exception);

            return;
        }

        LOG.debug("Loaded folder={} entries={}", folder, storages.size());
    }
}