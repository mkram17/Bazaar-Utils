package com.github.mkram17.bazaarutils.utils.minecraft.gui;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * Capability interface for events carrying a {@link ScreenContext} — mirroring
 * {@link com.github.mkram17.bazaarutils.data.stored.ProfileScoped} so
 * {@code BazaarScreenEventPredicateProvider} can resolve screen context uniformly.
 */
@NullMarked
public interface ScreenScoped {
    @Nullable ScreenContext getScreenContext();
}
