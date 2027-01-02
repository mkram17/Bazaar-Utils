package com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities;

import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.BazaarContainerLayout;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotSpec;
import org.jspecify.annotations.NullMarked;

import java.util.Optional;

/**
 * Capability interface for Bazaar container screens exposing instant-sell and optional sell-sacks controls.
 */
@NullMarked
public interface SellableLayout extends BazaarContainerLayout {
    SlotSpec getInstantSellSpec();

    Optional<SlotSpec> getSellSacksSpec();

    default Optional<ItemInfo> resolveInstantSell(ScreenContext context) {
        return resolve(context, getInstantSellSpec());
    }

    default Optional<ItemInfo> resolveSellSacks(ScreenContext context) {
        return getSellSacksSpec().flatMap(spec -> resolve(context, spec));
    }
}
