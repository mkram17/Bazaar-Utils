package com.github.mkram17.bazaarutils.config.patcher;

import com.github.mkram17.bazaarutils.utils.FabricEnvironment;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

@NullMarked
public final class ConfigPatches {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(ConfigPatches.class);

    public static final Codec<Patch> CODEC = Patch.CODEC;

    private ConfigPatches() {}

    public static @Nullable Map<Integer, UnaryOperator<JsonObject>> loadPatches() {
        Path patchDir = FabricEnvironment.self().findPath("repo/patches").orElse(null);

        if (patchDir == null || !Files.exists(patchDir)) {
            return Map.of();
        }

        List<Map.Entry<Integer, UnaryOperator<JsonObject>>> patches = new ArrayList<>();

        Gson gson = new Gson();

        try (Stream<Path> stream = Files.walk(patchDir)) {
            stream.filter(Files::isRegularFile).forEach(path -> {
                int id = Integer.parseInt(path.getFileName().toString().replaceAll("[^0-9]", ""));

                try {
                    JsonElement json = gson.fromJson(Files.readString(path), JsonObject.class);
                    Patch patch = CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();

                    LOG.debug("Loaded patch #{} ({}) from {}", id, patch.id(), path.getFileName());

                    patches.add(Map.entry(id, patch));
                } catch (Exception exception) {
                    throw new RuntimeException("Failed to load patch: " + path, exception);
                }
            });
        } catch (Exception exception) {
            throw new RuntimeException("Failed to walk patches directory", exception);
        }

        Map<Integer, UnaryOperator<JsonObject>> sorted = new LinkedHashMap<>();

        patches.stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> sorted.put(entry.getKey(), entry.getValue()));

        return sorted;
    }
}
