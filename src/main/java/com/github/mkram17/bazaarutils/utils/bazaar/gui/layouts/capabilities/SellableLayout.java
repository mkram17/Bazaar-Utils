package com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities;

import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.BazaarContainerLayout;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotSpec;
import org.jetbrains.annotations.NotNull;

import java.util.Optional;

/**
 * Capability interface for Bazaar container screens exposing instant-sell and optional sell-sacks controls.
 */
public interface SellableLayout extends BazaarContainerLayout {
    @NotNull SlotSpec getInstantSellSpec();

    @NotNull Optional<SlotSpec> getSellSacksSpec();

    default @NotNull Optional<ItemInfo> resolveInstantSell(@NotNull ScreenContext context) {
        return resolve(context, getInstantSellSpec());
    }

    default @NotNull Optional<ItemInfo> resolveSellSacks(@NotNull ScreenContext context) {
        return getSellSacksSpec().flatMap(spec -> resolve(context, spec));
    }
}
