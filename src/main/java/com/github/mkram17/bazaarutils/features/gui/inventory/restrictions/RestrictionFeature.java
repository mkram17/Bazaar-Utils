package com.github.mkram17.bazaarutils.features.gui.inventory.restrictions;

import com.github.mkram17.bazaarutils.config.features.gui.InventoryConfig;
import com.github.mkram17.bazaarutils.config.util.api.TranslatableEnum;
import org.jetbrains.annotations.NotNull;

public enum RestrictionFeature implements TranslatableEnum.WithLabelTooltip {
    INSTANT_SELL,
    SELL_SACKS,
    COOP_ORDERS;

    @Override
    public @NotNull String translationPrefix() {
        return "bazaarutils.restrictions.target";
    }

    public static boolean isEnabled(@NotNull RestrictionFeature feature) {
        RestrictionFeature[] enabledFeatures = InventoryConfig.RestrictionRules.RESTRICTIONS_ENABLED_FEATURES;
        if (enabledFeatures == null) return false;

        for (RestrictionFeature enabled : enabledFeatures) {
            if (enabled == feature) return true;
        }

        return false;
    }
}
