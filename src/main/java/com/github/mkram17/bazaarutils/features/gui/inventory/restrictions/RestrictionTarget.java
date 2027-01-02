package com.github.mkram17.bazaarutils.features.gui.inventory.restrictions;

import com.github.mkram17.bazaarutils.config.util.api.TranslatableEnum;

import org.jspecify.annotations.NullMarked;

@NullMarked
public enum RestrictionTarget implements TranslatableEnum.WithLabelTooltip {
    INSTANT_SELL,
    SELL_SACKS;

    @Override
    public String translationPrefix() {
        return "bazaarutils.restrictions.target";
    }
}
