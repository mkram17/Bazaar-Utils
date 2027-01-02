package com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities;

import com.github.mkram17.bazaarutils.utils.bazaar.components.InstantSellParser;
import com.github.mkram17.bazaarutils.utils.bazaar.components.SellSacksParser;
import com.github.mkram17.bazaarutils.utils.bazaar.components.SellableItemList;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.BazaarContainerLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRate;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotSpec;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Optional;

/**
 * Capability interface for Bazaar container screens exposing instant-sell and optional sell-sacks controls.
 */
@NullMarked
public interface SellableLayout extends BazaarContainerLayout {
    SlotSpec getInstantSellSpec();

    Optional<SlotSpec> getSellSacksSpec();

    /**
     * Whether {@link SellableItemList.OtherItems} overflow on this screen should scan the player's
     * inventory for additional instant-sell targets (overview & search screens).
     */
    default boolean scansOtherItemsTargets() {
        return false;
    }

    default Optional<ItemInfo> resolveInstantSell(ScreenContext context) {
        return resolve(context, getInstantSellSpec());
    }

    default Optional<ItemInfo> resolveSellSacks(ScreenContext context) {
        return getSellSacksSpec().flatMap(spec -> resolve(context, spec));
    }

    default InstantSellResult parseInstantSell(ItemInfo item) {
        return new InstantSellResult(InstantSellParser.parseInstantSellOrders(item), null);
    }

    default SellableItemList parseSellSacks(ItemInfo item) {
        return SellSacksParser.parseSackOrders(item);
    }

    record InstantSellResult(SellableItemList items, @Nullable TaxRate observedTax) {}
}
