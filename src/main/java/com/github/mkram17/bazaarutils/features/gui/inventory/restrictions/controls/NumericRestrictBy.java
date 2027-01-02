package com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls;

import com.github.mkram17.bazaarutils.config.util.api.TranslatableEnum;

import org.jspecify.annotations.NullMarked;

@NullMarked
public enum NumericRestrictBy implements TranslatableEnum {
    PRICE,
    VOLUME;

    @Override
    public String translationPrefix() {
        return "bazaarutils.restrictions.numeric_type";
    }
}
