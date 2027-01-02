package com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens;

import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarInputProfile;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.BazaarContainerLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.BazaarSignLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.SellableLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.SignTriggerLayout;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotAddress;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotRegion;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotSpec;

import lombok.Getter;
import net.minecraft.world.item.Items;
import org.jspecify.annotations.NullMarked;

import java.util.List;
import java.util.Optional;

/**
 * 1:1 layouts for the Bazaar overview flow ({@code MAIN_PAGE}, {@code SEARCH_PAGE}, {@code SEARCH_ITEM_INPUT}).
 */
@NullMarked
public final class OverviewLayouts {
    public static final SlotRegion CATEGORY_TABS = new SlotRegion(
            "CATEGORY_TABS", 0, 0, 0, 4, false, BazaarInputProfile.STANDARD_BUTTON);

    public static final SlotRegion CONTENT_GRID = new SlotRegion(
            "CONTENT_GRID", 2, 7, 1, 4, false, BazaarInputProfile.STANDARD_BUTTON);

    public static final SlotSpec SEARCH = BazaarContainerLayout.button(
            "SEARCH",
            SlotAddress.fixed(45),
            query -> query.itemType(Items.OAK_SIGN).withCustomName("Search"));

    public static final SlotSpec SELL_INVENTORY = BazaarContainerLayout.button(
            "SELL_INVENTORY",
            SlotAddress.fixed(47),
            query -> query.itemType(Items.CHEST).withCustomName("Sell Inventory Now", "Sell Essence Now"));

    public static final SlotSpec SELL_SACKS = BazaarContainerLayout.button(
            "SELL_SACKS",
            SlotAddress.fixed(48),
            query -> query.itemType(Items.CAULDRON).withCustomName("Sell Sacks Now"));

    public static final SlotSpec MANAGE_ORDERS = BazaarContainerLayout.button(
            "MANAGE_ORDERS",
            SlotAddress.fixed(50),
            query -> query.itemType(Items.BOOK).withCustomName("Manage Orders"));

    public static final SlotSpec BAZAAR_HISTORY = BazaarContainerLayout.button(
            "BAZAAR_HISTORY",
            SlotAddress.fixed(51),
            query -> query.itemType(Items.FILLED_MAP).withCustomName("Bazaar History"));

    public static final SlotSpec BAZAAR_SETTINGS = BazaarContainerLayout.button(
            "BAZAAR_SETTINGS",
            SlotAddress.fixed(52),
            query -> query.itemType(Items.REDSTONE_TORCH).withCustomName("Bazaar Settings"));

    private static final List<SlotRegion> REGIONS = List.of(CATEGORY_TABS, CONTENT_GRID);

    private OverviewLayouts() {}

    public static final class Main implements SellableLayout, SignTriggerLayout {
        public static final SlotSpec CLOSE = BazaarContainerLayout.button(
                "CLOSE",
                SlotAddress.fixed(49),
                query -> query.itemType(Items.BARRIER).withCustomName("Close"));

        public static final Main INSTANCE = new Main();

        @Getter
        private final List<SlotSpec> slots = List.of(
                SEARCH, SELL_INVENTORY, SELL_SACKS, CLOSE, MANAGE_ORDERS, BAZAAR_HISTORY, BAZAAR_SETTINGS);

        @Getter
        private final List<SlotRegion> regions = REGIONS;

        @Getter
        private final SlotSpec instantSellSpec = SELL_INVENTORY;

        @Getter
        private final Optional<SlotSpec> sellSacksSpec = Optional.of(SELL_SACKS);

        @Getter
        private final SlotSpec signTriggerSpec = SEARCH;

        @Getter
        private final BazaarSignLayout signLayout = SearchSign.INSTANCE;

        private Main() {}

        @Override
        public BazaarScreenType getScreen() {
            return BazaarScreenType.MAIN_PAGE;
        }

        @Override
        public boolean scansOtherItemsTargets() {
            return true;
        }
    }

    public static final class Search implements SellableLayout, SignTriggerLayout {
        public static final SlotSpec GO_BACK = BazaarContainerLayout.button(
                "GO_BACK",
                SlotAddress.fixed(49),
                query -> query.itemType(Items.ARROW).withCustomName("Go Back").withLore("Cancels the Search"));

        public static final Search INSTANCE = new Search();

        @Getter
        private final List<SlotSpec> slots = List.of(
                SEARCH, SELL_INVENTORY, SELL_SACKS, GO_BACK, MANAGE_ORDERS, BAZAAR_HISTORY, BAZAAR_SETTINGS);

        @Getter
        private final List<SlotRegion> regions = REGIONS;

        @Getter
        private final SlotSpec instantSellSpec = SELL_INVENTORY;

        @Getter
        private final Optional<SlotSpec> sellSacksSpec = Optional.of(SELL_SACKS);

        @Getter
        private final SlotSpec signTriggerSpec = SEARCH;

        @Getter
        private final BazaarSignLayout signLayout = SearchSign.INSTANCE;

        private Search() {}

        @Override
        public BazaarScreenType getScreen() {
            return BazaarScreenType.SEARCH_PAGE;
        }

        @Override
        public boolean scansOtherItemsTargets() {
            return true;
        }
    }

    public static final class SearchSign implements BazaarSignLayout {
        public static final SearchSign INSTANCE = new SearchSign();

        @Getter
        private final List<String> promptLines = List.of("", "", "^^^^^^^^^^^^^^^", "Enter query");

        private SearchSign() {}

        @Override
        public BazaarScreenType getScreen() {
            return BazaarScreenType.SEARCH_ITEM_INPUT;
        }
    }
}
