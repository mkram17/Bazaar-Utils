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
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * {@link FileIO} implementation for JSON files, plus shared pretty-printing {@link Codec}
 * encoding, versioned envelope I/O, and forward schema migration.
 */
@NullMarked
public final class JsonIO implements FileIO {
    public static final JsonIO INSTANCE = new JsonIO();

    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(JsonIO.class);

    private static final String VERSION_KEY = "@bazaarutils:version";
    private static final String DATA_KEY = "@bazaarutils:data";

    private static final Gson PRETTY_GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Splitter DOT_SPLITTER = Splitter.on('.');

    private JsonIO() {}

    @Override
    public FileIO.Format format() {
        return FileIO.Format.JSON;
    }

    /** Navigates a dot-separated {@code path} under {@code root}, returning {@code null} if any segment is missing or non-object. */
    public static @Nullable JsonElement getPath(JsonObject root, @Nullable String path) {
        if (path == null || path.isEmpty()) return root;

        JsonElement current = root;
        for (String part : DOT_SPLITTER.split(path)) {
            if (current == null || !current.isJsonObject()) return null;
            current = current.getAsJsonObject().get(part);
        }

        return current;
    }

    /** Navigates or creates intermediate JSON objects along a dot-separated {@code path} under {@code root}. */
    public static JsonObject getOrCreatePath(JsonObject root, @Nullable String path) {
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
    public static <T> String encodePretty(Codec<T> codec, T value) {
        JsonElement encoded = codec.encodeStart(JsonOps.INSTANCE, value)
                .getOrThrow(message -> new IllegalStateException("Failed to encode JSON: " + message));

        return toPrettyJson(encoded);
    }

    public static String toPrettyJson(JsonElement element) {
        return PRETTY_GSON.toJson(element);
    }

    /** Decoded value along with its persisted schema version and whether migration ran. */
    public record ReadResult<T>(T value, int fileVersion, boolean migrated) {}

    /**
     * Reads a versioned JSON envelope from {@code path}, migrating forward one version
     * step at a time up to {@code targetVersion}.
     *
     * @throws IllegalStateException if the file records a schema version newer than
     *                               {@code targetVersion} or is missing required envelope fields
     */
    public static <T> ReadResult<T> readAndMigrate(
            Path path,
            int targetVersion,
            Function<Integer, Codec<T>> codec) throws IOException {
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
     * Encodes {@code value} into the versioned JSON envelope and renders pretty-printed JSON.
     * Returns empty and logs a warning if encoding fails.
     */
    public static <T> Optional<String> encodeVersionedPretty(
            int version,
            Codec<T> codec,
            T value) {
        var encoded = codec.encodeStart(JsonOps.INSTANCE, value);
        if (encoded.error().isPresent()) {
            LOG.warn("Failed to encode versioned JSON (v{}): {}", version, encoded.error().get().message());

            return Optional.empty();
        }

        JsonObject root = new JsonObject();
        root.addProperty(VERSION_KEY, version);
        root.add(DATA_KEY, encoded.result().orElseThrow());

        return Optional.of(toPrettyJson(root));
    }

    /**
     * Encodes {@code value} at {@code version} into a sibling temp file and atomically
     * moves it into place at {@code path} via {@link FileIO#writeStringAtomic(Path, String)}.
     */
    public static <T> void writeAtomic(
            Path path,
            int version,
            Codec<T> codec,
            T value) throws IOException {
        String pretty = encodeVersionedPretty(version, codec, value)
                .orElseThrow(() -> new IllegalStateException("Failed to encode " + path.getFileName() + " at v" + version));

        FileIO.writeStringAtomic(path, pretty);
    }

    /** Creates a versioned pretty-JSON {@link AsyncWriter} backed by {@link #INSTANCE}. */
    public static <T> AsyncWriter<T> asyncVersionedWriter(
            int version,
            Codec<T> codec,
            Consumer<Path> onWriteSuccess,
            BiConsumer<Path, Exception> onWriteFailure
    ) {
        return INSTANCE.asyncWriter(
                value -> encodeVersionedPretty(version, codec, value),
                onWriteSuccess,
                onWriteFailure
        );
    }

    /** Creates a versioned pretty-JSON {@link AsyncWriter} with a custom debounce backed by {@link #INSTANCE}. */
    public static <T> AsyncWriter<T> asyncVersionedWriter(
            int version,
            Codec<T> codec,
            Duration debounce,
            Consumer<Path> onWriteSuccess,
            BiConsumer<Path, Exception> onWriteFailure
    ) {
        return INSTANCE.asyncWriter(
                value -> encodeVersionedPretty(version, codec, value),
                debounce,
                onWriteSuccess,
                onWriteFailure
        );
    }
}
