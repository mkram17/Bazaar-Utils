package com.github.mkram17.bazaarutils.utils.bazaar.components;

import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import org.jetbrains.annotations.NotNull;

/**
 * @see com.github.mkram17.bazaarutils.data.SellableAPI
 */
public final class SellSacksParser {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(SellSacksParser.class);

    private SellSacksParser() {}

    /**
     * Parses the sell-sacks button present on catalog/overview pages
     * for data of what's currently sellable under the current screen context.
     *
     * <p>Targets</p>
     * <ul>
     *  <li>{@code MAIN_PAGE}: {@code OverviewLayouts.Main.SELL_SACKS},</li>
     *  <li>{@code SEARCH_PAGE}: {@code OverviewLayouts.Search.SELL_SACKS},</li>
     *  <li>{@code PRODUCTS_CATALOG_PAGE}: {@code ProductLayouts.Catalog.SELL_SACKS},</li>
     *  <li>{@code PRODUCT_PAGE}: {@code ProductLayouts.Page.SELL_SACKS}</li>
     * </ul>
     */
    public static @NotNull SellableItemList parseSackOrders(@NotNull ItemInfo sellSacksItem) {
        var parsed = SellableItemList.parse(sellSacksItem, "parseSackOrders");

        LOG.debug("SellSacks parsed: {} known items | {} folded to \"Other Items\"",
                parsed.items().size(), parsed.otherItems().map(SellableItemList.OtherItems::volume).orElse(0));

        return parsed;
    }
}
