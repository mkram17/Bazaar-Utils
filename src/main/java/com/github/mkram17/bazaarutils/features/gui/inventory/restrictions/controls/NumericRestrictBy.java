package com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls;

import com.teamresourceful.resourcefulconfig.api.types.info.Translatable;
import org.jetbrains.annotations.NotNull;

import java.util.Locale;

public enum NumericRestrictBy implements Translatable {
    PRICE,
    VOLUME;

    @Override
    public @NotNull String getTranslationKey() {
        return "bazaarutils.restrictions.numeric_type." + name().toLowerCase(Locale.ROOT) + ".label";
    }
}
