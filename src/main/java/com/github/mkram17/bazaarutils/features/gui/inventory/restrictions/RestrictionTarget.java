package com.github.mkram17.bazaarutils.features.gui.inventory.restrictions;

import com.github.mkram17.bazaarutils.config.util.api.TranslatableEnum;
import org.jetbrains.annotations.NotNull;

public enum RestrictionTarget implements TranslatableEnum.WithLabelTooltip {
    INSTANT_SELL,
    SELL_SACKS;

    @Override
    public @NotNull String translationPrefix() {
        return "bazaarutils.restrictions.target";
    }
}