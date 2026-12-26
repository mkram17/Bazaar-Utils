package com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities;

import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.BazaarContainerLayout;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotSpec;
import org.jetbrains.annotations.NotNull;

import java.util.Optional;

/**
 * Capability interface for Bazaar confirmation screens exposing a primary confirm control.
 */
public interface ConfirmableLayout extends BazaarContainerLayout {
    @NotNull SlotSpec getConfirmSpec();

    default @NotNull Optional<ItemInfo> resolveConfirm(@NotNull ScreenContext context) {
        return resolve(context, getConfirmSpec());
    }
}
