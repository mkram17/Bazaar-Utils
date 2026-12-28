package com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities;

import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.BazaarContainerLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.BazaarSignLayout;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotSpec;
import org.jetbrains.annotations.NotNull;

import java.util.Optional;

/**
 * Capability interface for Bazaar container screens containing a slot that opens a sign-input screen.
 */
public interface SignTriggerLayout extends BazaarContainerLayout {
    @NotNull SlotSpec getSignTriggerSpec();

    @NotNull BazaarSignLayout getSignLayout();

    default @NotNull Optional<ItemInfo> resolveSignTrigger(@NotNull ScreenContext context) {
        return resolve(context, getSignTriggerSpec());
    }
}
