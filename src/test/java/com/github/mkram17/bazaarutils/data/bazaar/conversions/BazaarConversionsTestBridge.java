package com.github.mkram17.bazaarutils.data.bazaar.conversions;

import com.google.gson.JsonObject;
import org.jetbrains.annotations.NotNull;

import java.util.LinkedHashMap;
import java.util.Map;

/** Package-private test bridge into {@link BazaarConversions#load(JsonObject)}. */
public final class BazaarConversionsTestBridge {
    private BazaarConversionsTestBridge() {}

    // ── Public API ────────────────────────────────────────────────────────

    public static void load(@NotNull Map<String, String> idToDisplayName) {
        JsonObject json = new JsonObject();
        idToDisplayName.forEach(json::addProperty);
        BazaarConversions.load(json);
    }

    public static void seedDefaults() {
        seedDefaults(Map.of());
    }

    public static void seedDefaults(@NotNull Map<String, String> extras) {
        Map<String, String> merged = new LinkedHashMap<>();
        merged.put("MITHRIL", "Mithril");
        merged.put("ENCHANTED_MITHRIL", "Enchanted Mithril");
        merged.put("FIG_LOG", "Fig Log");
        merged.put("ENCHANTED_COAL", "Enchanted Coal");
        merged.put("BOOSTER_COOKIE", "Booster Cookie");
        merged.putAll(extras);
        load(merged);
    }
}
