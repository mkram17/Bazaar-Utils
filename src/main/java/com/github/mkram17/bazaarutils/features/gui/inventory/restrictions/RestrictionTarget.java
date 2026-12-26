package com.github.mkram17.bazaarutils.features.gui.inventory.restrictions;

import com.teamresourceful.resourcefulconfig.api.types.info.TooltipProvider;
import com.teamresourceful.resourcefulconfig.api.types.info.Translatable;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

import java.util.Locale;

public enum RestrictionTarget implements TooltipProvider, Translatable {
    INSTANT_SELL,
    SELL_SACKS;

    @Override
    public @NotNull String getTranslationKey() {
        return "bazaarutils.restrictions.target." + name().toLowerCase(Locale.ROOT) + ".label";
    }

    @Override
    public @NotNull Component getTooltip() {
        return Component.translatable(getTranslationKey());
    }
}