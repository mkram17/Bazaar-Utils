package com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities;

import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.BazaarContainerLayout;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotSpec;

import org.jspecify.annotations.NullMarked;

/**
 * Capability interface for Bazaar Order Options container screens.
 */
@NullMarked
public interface OrderOptionsLayout extends BazaarContainerLayout {
    SlotSpec getCancelSpec();

    default boolean isCancelBlockedByUnclaimedGoods() {
        return false;
    }
}
