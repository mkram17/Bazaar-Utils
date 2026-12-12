package com.github.mkram17.bazaarutils.data.bazaar.conversions;

import com.github.mkram17.bazaarutils.utils.dumps.ErrorReport;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * In-memory lookup cache for Bazaar product conversions.
 */
public final class BazaarConversions {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(BazaarConversions.class);

    private static final Duration UNRESOLVED_LOG_THROTTLE = Duration.ofMinutes(1);
    private static final long UNRESOLVED_HINT_COOLDOWN_MS = Duration.ofMinutes(5).toMillis();
    private static final AtomicLong LAST_UNRESOLVED_HINT_MS = new AtomicLong(0L);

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

    public static void reportUnresolvedProduct(@NotNull BazaarUtilsLogger log, @NotNull String productName) {
        log.warnThrottled("unresolved-product:" + productName,
                UNRESOLVED_LOG_THROTTLE,
                "Unresolved product display name '{}' (conversions cache={})",
                productName, CACHE.get().nameToId().size());

        long now = System.currentTimeMillis();
        long prev = LAST_UNRESOLVED_HINT_MS.get();
        if (now - prev >= UNRESOLVED_HINT_COOLDOWN_MS && LAST_UNRESOLVED_HINT_MS.compareAndSet(prev, now)) {
            var component = Component.literal("Unknown Bazaar product '" + productName + "' — click here to run /bu updateresources.")
                    .withStyle(ChatFormatting.YELLOW);

            PlayerChat.command(component, "bu updateresources");
        }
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
            LAST_UNRESOLVED_HINT_MS.set(0L);

            LOG.info("Resource cache loaded — {} entries", nameToId.size());
        } catch (Exception exception) {
            PlayerChat.error(
                    LOG,
                    "bazaar-conversions-load",
                    "Failed to load resource cache — most features will not work. Try /bu updateresources or restart the game",
                    exception,
                    ErrorReport.create().field("entryCount", resourceJson.size()));

            CACHE.set(ConversionCache.EMPTY);
        }
    }
}
