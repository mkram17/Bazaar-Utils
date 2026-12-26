package com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities;

import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.BazaarContainerLayout;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotSpec;
import org.jetbrains.annotations.NotNull;

/**
 * Capability interface for Bazaar Order Options container screens.
 */
public interface OrderOptionsLayout extends BazaarContainerLayout {
    @NotNull SlotSpec getCancelSpec();

    default boolean isCancelBlockedByUnclaimedGoods() {
        return false;
    }
}
