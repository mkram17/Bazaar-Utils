package com.github.mkram17.bazaarutils.data.bazaar.conversions;

import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.NullMarked;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

/**
 * In-memory lookup cache for Bazaar product conversions.
 */
@NullMarked
public final class BazaarConversions implements GenerationKeyed {
    public static final BazaarConversions INSTANCE = new BazaarConversions();

    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(BazaarConversions.class);

    private static final String UNRESOLVED_HINT_KEY = "unresolved-product-hint";
    private static final GenerationKeyed.Counter GENERATION = GenerationKeyed.counter();

    private BazaarConversions() {}

    public static GenerationKeyed.Token generation() {
        return GENERATION.getGeneration();
    }

    @Override
    public GenerationKeyed.Token getGeneration() {
        return GENERATION.getGeneration();
    }

    private record ConversionCache(Map<String, String> nameToId, Map<String, String> idToName) {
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

    private static final Object LOAD_LOCK = new Object();

    public static void ensureLoaded() {
        if (isLoaded()) return;

        synchronized (LOAD_LOCK) {
            if (!isLoaded()) {
                BazaarConversions.load(BazaarConversionsUpdater.readResourceJson());
            }
        }
    }

    public static boolean isLoaded() {
        return CACHE.get() != ConversionCache.EMPTY;
    }

    public static void reportUnresolvedProduct(BazaarUtilsLogger log, String productName) {
        log.warnThrottled("unresolved-product:" + productName,
                Duration.ofMinutes(1),
                "Unresolved product display name '{}' (conversions cache={})",
                productName, CACHE.get().nameToId().size());

        var component = Component.literal("Unknown Bazaar product '" + productName + "' — click here to run /bu updateresources.")
                .withStyle(ChatFormatting.YELLOW);

        PlayerChat.commandThrottled(UNRESOLVED_HINT_KEY, Duration.ofMinutes(5), component, "bu updateresources");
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
            GENERATION.bump();
            PlayerChat.resetThrottle(UNRESOLVED_HINT_KEY);

            LOG.info("Resource cache loaded — {} entries", nameToId.size());
        } catch (Exception exception) {
            PlayerChat.error(
                    LOG,
                    ErrorSource.of("data/conversions/load"),
                    "Failed to load resource cache — most features will not work. Try /bu updateresources or restart the game",
                    exception,
                    ErrorReport.create().field("entryCount", resourceJson.size()));
        }
    }
}
