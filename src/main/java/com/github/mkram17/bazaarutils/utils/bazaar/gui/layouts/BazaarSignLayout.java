package com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts;

import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SignLayout;

import org.jspecify.annotations.NullMarked;

/**
 * Bazaar sign layout contract binding a concrete {@link BazaarScreenType} to its sign descriptor.
 */
@NullMarked
public interface BazaarSignLayout extends SignLayout<BazaarScreenType> {}
