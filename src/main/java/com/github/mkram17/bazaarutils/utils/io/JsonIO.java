package com.github.mkram17.bazaarutils.utils.io;

import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.google.common.base.Splitter;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Function;

/**
 * {@link FileIO} implementation for JSON files, plus shared pretty-printing {@link Codec}
 * encoding, versioned envelope I/O, and forward schema migration.
 */
public final class JsonIO implements FileIO {
    public static final @NotNull JsonIO INSTANCE = new JsonIO();

    private static final @NotNull BazaarUtilsLogger LOG = BazaarUtilsLogger.of(JsonIO.class);

    private static final @NotNull String VERSION_KEY = "@bazaarutils:version";
    private static final @NotNull String DATA_KEY = "@bazaarutils:data";

    private static final @NotNull Gson PRETTY_GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final @NotNull Splitter DOT_SPLITTER = Splitter.on('.');

    private JsonIO() {}

    @Override
    public @NotNull FileIO.Format format() {
        return FileIO.Format.JSON;
    }

    /** Navigates a dot-separated {@code path} under {@code root}, returning {@code null} if any segment is missing or non-object. */
    public static @Nullable JsonElement getPath(@NotNull JsonObject root, @Nullable String path) {
        if (path == null || path.isEmpty()) return root;

        JsonElement current = root;
        for (String part : DOT_SPLITTER.split(path)) {
            if (current == null || !current.isJsonObject()) return null;
            current = current.getAsJsonObject().get(part);
        }

        return current;
    }

    /** Navigates or creates intermediate JSON objects along a dot-separated {@code path} under {@code root}. */
    public static @NotNull JsonObject getOrCreatePath(@NotNull JsonObject root, @Nullable String path) {
        if (path == null || path.isEmpty()) return root;

        JsonObject current = root;
        for (String part : DOT_SPLITTER.split(path)) {
            if (!current.has(part) || !current.get(part).isJsonObject()) {
                current.add(part, new JsonObject());
            }
            current = current.getAsJsonObject(part);
        }

        return current;
    }

    /** Encodes {@code value} with {@code codec} and renders pretty-printed JSON using the shared {@link Gson} instance. */
    public static <T> @NotNull String encodePretty(@NotNull Codec<T> codec, @NotNull T value) {
        JsonElement encoded = codec.encodeStart(JsonOps.INSTANCE, value)
                .getOrThrow(message -> new IllegalStateException("Failed to encode JSON: " + message));
        return toPrettyJson(encoded);
    }

    public static @NotNull String toPrettyJson(@NotNull JsonElement element) {
        return PRETTY_GSON.toJson(element);
    }

    /** Decoded value along with its persisted schema version and whether migration ran. */
    public record ReadResult<T>(@NotNull T value, int fileVersion, boolean migrated) {}

    /**
     * Reads a versioned JSON envelope from {@code path}, migrating forward one version
     * step at a time up to {@code targetVersion}.
     *
     * @throws IllegalStateException if the file records a schema version newer than
     *                               {@code targetVersion} or is missing required envelope fields
     */
    public static <T> @NotNull ReadResult<T> readAndMigrate(
            @NotNull Path path,
            int targetVersion,
            @NotNull Function<Integer, Codec<T>> codec) throws IOException {
        JsonElement parsed = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8));
        if (!parsed.isJsonObject()) {
            throw new IllegalStateException("Expected JSON object root in " + path);
        }

        JsonObject root = parsed.getAsJsonObject();
        JsonElement versionEl = root.get(VERSION_KEY);
        JsonElement dataEl = root.get(DATA_KEY);
        if (versionEl == null || !versionEl.isJsonPrimitive() || dataEl == null) {
            throw new IllegalStateException("Missing versioned storage envelope fields in " + path);
        }

        int fileVersion = versionEl.getAsInt();
        if (fileVersion > targetVersion) {
            throw new IllegalStateException(
                    "File %s has schema version v%d, newer than supported v%d — refusing to downgrade"
                            .formatted(path.getFileName(), fileVersion, targetVersion));
        }

        boolean migrated = fileVersion < targetVersion;
        if (migrated) {
            LOG.info("Migrating {} v{} → v{}", path.getFileName(), fileVersion, targetVersion);
        }

        for (int v = fileVersion; v < targetVersion; v++) {
            int currentVersion = v;
            int nextVersion = v + 1;
            T intermediate = codec.apply(currentVersion).parse(JsonOps.INSTANCE, dataEl)
                    .getOrThrow(err -> new IllegalStateException(
                            "Failed to decode " + path.getFileName() + " at v" + currentVersion + ": " + err));
            dataEl = codec.apply(nextVersion).encodeStart(JsonOps.INSTANCE, intermediate)
                    .getOrThrow(err -> new IllegalStateException(
                            "Failed to migrate " + path.getFileName() + " to v" + nextVersion + ": " + err));
        }

        T value = codec.apply(targetVersion).parse(JsonOps.INSTANCE, dataEl)
                .getOrThrow(err -> new IllegalStateException(
                        "Failed to decode " + path.getFileName() + " at v" + targetVersion + ": " + err));

        return new ReadResult<>(value, fileVersion, migrated);
    }

    /**
     * Encodes {@code value} at {@code version} into a sibling temp file and atomically
     * moves it into place at {@code path} via {@link FileIO#writeStringAtomic(Path, String)}.
     */
    public static <T> void writeAtomic(
            @NotNull Path path,
            int version,
            @NotNull Codec<T> codec,
            @NotNull T value) throws IOException {
        JsonElement encoded = codec.encodeStart(JsonOps.INSTANCE, value)
                .getOrThrow(err -> new IllegalStateException(
                        "Failed to encode " + path.getFileName() + " at v" + version + ": " + err));

        JsonObject root = new JsonObject();
        root.addProperty(VERSION_KEY, version);
        root.add(DATA_KEY, encoded);

        FileIO.writeStringAtomic(path, toPrettyJson(root));
    }
}
