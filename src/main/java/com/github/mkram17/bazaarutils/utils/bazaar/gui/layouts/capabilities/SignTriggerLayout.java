package com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities;

import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.BazaarContainerLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.BazaarSignLayout;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotSpec;

import org.jspecify.annotations.NullMarked;

import java.util.Optional;

/**
 * Capability interface for Bazaar container screens containing a slot that opens a sign-input screen.
 */
@NullMarked
public interface SignTriggerLayout extends BazaarContainerLayout {
    SlotSpec getSignTriggerSpec();

    BazaarSignLayout getSignLayout();

    default Optional<ItemInfo> resolveSignTrigger(ScreenContext context) {
        return resolve(context, getSignTriggerSpec());
    }
}
