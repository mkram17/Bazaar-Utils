package com.github.mkram17.bazaarutils.features.gui.inventory.restrictions;

import com.github.mkram17.bazaarutils.config.features.gui.InventoryConfig;
import com.teamresourceful.resourcefulconfig.api.types.info.TooltipProvider;
import com.teamresourceful.resourcefulconfig.api.types.info.Translatable;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

import java.util.Locale;

public enum RestrictionFeature implements TooltipProvider, Translatable {
    INSTANT_SELL,
    SELL_SACKS,
    COOP_ORDERS;

    @Override
    public String getTranslationKey() {
        return "bazaarutils.config.inventory.restrictions.features.target." + name().toLowerCase(Locale.ROOT) + ".label";
    }

    @Override
    public Component getTooltip() {
        return Component.translatable(getTranslationKey());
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
