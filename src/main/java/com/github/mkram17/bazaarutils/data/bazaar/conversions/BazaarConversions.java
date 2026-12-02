package com.github.mkram17.bazaarutils.data.bazaar.conversions;

import com.github.mkram17.bazaarutils.misc.NotificationType;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.github.mkram17.bazaarutils.utils.Util;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.jetbrains.annotations.NotNull;

import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

/**
 * In-memory lookup cache for Bazaar product conversions.
 */
public final class BazaarConversions {

    private BazaarConversions() {}

    private record ConversionCache(@NotNull Map<String, String> nameToId, @NotNull Map<String, String> idToName) {
        static final ConversionCache EMPTY = new ConversionCache(Map.of(), Map.of());
    }

    private static final AtomicReference<ConversionCache> CACHE = new AtomicReference<>(ConversionCache.EMPTY);

    /** @return lowercase display name → product ID, never null */
    public static Map<String, String> getNameToProductIdCache() {
        return CACHE.get().nameToId();
    }

    /** @return product ID → display name, never null */
    public static Map<String, String> getProductIdToNameCache() {
        return CACHE.get().idToName();
    }

    public static void ensureLoaded() {
        if (isLoaded()) return;
        BazaarConversions.load(BazaarConversionsUpdater.readResourceJson());
    }

    public static boolean isLoaded() {
        return CACHE.get() != ConversionCache.EMPTY;
    }

    /**
     * Parses {@code resourceJson} and atomically replaces the live cache.
     * Safe to call from any thread.
     */
    static void load(JsonObject resourceJson) {
        try {
            var nameToIdBuilder = ImmutableMap.<String, String>builderWithExpectedSize(resourceJson.size());
            var idToNameBuilder = ImmutableMap.<String, String>builderWithExpectedSize(resourceJson.size());

            for (String key : resourceJson.keySet()) {
                JsonElement element = resourceJson.get(key);
                if (element == null || !element.isJsonPrimitive()) continue;

                String value = element.getAsString();
                if (value != null) {
                    nameToIdBuilder.put(value.toLowerCase(Locale.ROOT), key);
                    idToNameBuilder.put(key, value);
                }
            }

            ImmutableMap<String, String> nameToId = nameToIdBuilder.buildKeepingLast();
            ImmutableMap<String, String> idToName = idToNameBuilder.buildOrThrow();

            CACHE.set(new ConversionCache(nameToId, idToName));

            PlayerChat.info("Resource cache loaded — %d entries".formatted(nameToId.size()), NotificationType.BAZAARDATA);
        } catch (Exception exception) {
            Util.notifyError("Failed to load resource cache — most features will not work. Try /bu updateresources or restart the game.", exception);
            CACHE.set(ConversionCache.EMPTY);
        }
    }
}
