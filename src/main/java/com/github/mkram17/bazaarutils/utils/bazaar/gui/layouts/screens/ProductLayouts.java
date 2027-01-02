package com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens;

import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.bazaar.components.InstantSellParser;
import com.github.mkram17.bazaarutils.utils.bazaar.components.SellableItemList;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarInputProfile;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.BazaarContainerLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.SellableLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotAddress;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotRegion;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotSpec;

import lombok.Getter;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jspecify.annotations.NullMarked;

import java.util.List;
import java.util.Optional;

/**
 * 1:1 layouts for Bazaar product browsing screens
 * ({@code PRODUCTS_CATALOG_PAGE}, {@code PRODUCT_PAGE}, {@code PRODUCT_GRAPHS_PAGE}).
 */
@NullMarked
public final class ProductLayouts {
    private ProductLayouts() {}

    /** 1:1 layout for Bazaar category/products catalog pages ({@code PRODUCTS_CATALOG_PAGE}). */
    public static final class Catalog implements SellableLayout {
        public static final SlotRegion CONTENT_GRID = new SlotRegion(
                "CONTENT_GRID", 1, 7, 1, 1, true, BazaarInputProfile.STANDARD_BUTTON);

        public static final SlotSpec SELL_INVENTORY = BazaarContainerLayout.button(
                "SELL_INVENTORY",
                SlotAddress.fromEnd(6),
                query -> query.itemType(Items.CHEST).withCustomName("Sell Inventory Now", "Sell Essence Now"));

        public static final SlotSpec GO_BACK = BazaarContainerLayout.GO_BACK;
        public static final SlotSpec CLOSE = BazaarContainerLayout.CLOSE;
        public static final SlotSpec MANAGE_ORDERS = BazaarContainerLayout.MANAGE_ORDERS;

        public static final SlotSpec SELL_SACKS = BazaarContainerLayout.button(
                "SELL_SACKS",
                SlotAddress.fromEnd(2),
                query -> query.itemType(Items.CAULDRON).withCustomName("Sell Sacks Now"));

        public static final SlotSpec SWITCH_VIEW_MODE = BazaarContainerLayout.button(
                "SWITCH_VIEW_MODE",
                SlotAddress.fromEnd(1),
                query -> query.itemType(Items.IRON_ORE, Items.GOLD_ORE)
                        .withCustomName("Advanced Mode", "Direct Mode")
                        .withLore("Click to toggle view!"));

        public static final SlotSpec PREVIOUS_PAGE = BazaarContainerLayout.button(
                "PREVIOUS_PAGE",
                SlotAddress.fromEnd(8),
                query -> query.itemType(Items.ARROW).withCustomName("Previous Page"));

        public static final SlotSpec NEXT_PAGE = BazaarContainerLayout.button(
                "NEXT_PAGE",
                SlotAddress.fromEnd(0),
                query -> query.itemType(Items.ARROW).withCustomName("Next Page"));

        public static final Catalog INSTANCE = new Catalog();

        @Getter
        private final List<SlotSpec> slots = List.of(
                SELL_INVENTORY,
                GO_BACK,
                CLOSE,
                MANAGE_ORDERS,
                SELL_SACKS,
                SWITCH_VIEW_MODE,
                PREVIOUS_PAGE,
                NEXT_PAGE);

        @Getter
        private final List<SlotRegion> regions = List.of(CONTENT_GRID);

        @Getter
        private final SlotSpec instantSellSpec = SELL_INVENTORY;

        @Getter
        private final Optional<SlotSpec> sellSacksSpec = Optional.of(SELL_SACKS);

        private Catalog() {}

        @Override
        public BazaarScreenType getScreen() {
            return BazaarScreenType.PRODUCTS_CATALOG_PAGE;
        }
    }

    /** 1:1 layout for the Bazaar product page ({@code PRODUCT_PAGE}). */
    public static final class Page implements SellableLayout {
        public static final SlotSpec BUY_INSTANTLY = BazaarContainerLayout.button(
                "BUY_INSTANTLY",
                SlotAddress.fixed(10),
                query -> query.itemType(Items.GOLDEN_HORSE_ARMOR).withCustomName("Buy Instantly"));

        public static final SlotSpec SELL_INSTANTLY = BazaarContainerLayout.button(
                "SELL_INSTANTLY",
                SlotAddress.fixed(11),
                query -> query.itemType(Items.HOPPER).withCustomName("Sell Instantly"));

        public static final SlotSpec ITEM_DISPLAY = SlotSpec.of(
                "ITEM_DISPLAY",
                SlotAddress.fixed(13),
                query -> query,
                BazaarInputProfile.NONE);

        public static final SlotSpec CREATE_BUY_ORDER = BazaarContainerLayout.button(
                "CREATE_BUY_ORDER",
                SlotAddress.fixed(15),
                query -> query.itemType(Items.FILLED_MAP).withCustomName("Create Buy Order"));

        public static final SlotSpec CREATE_SELL_OFFER = BazaarContainerLayout.button(
                "CREATE_SELL_OFFER",
                SlotAddress.fixed(16),
                query -> query.itemType(Items.MAP).withCustomName("Create Sell Offer"));

        public static final SlotSpec SELL_SACKS = BazaarContainerLayout.button(
                "SELL_SACKS",
                SlotAddress.fixed(29),
                query -> query.itemType(Items.CAULDRON).withCustomName("Sell Sacks Now"));

        public static final SlotSpec GO_BACK = BazaarContainerLayout.GO_BACK;

        public static final SlotSpec GO_BACK_TO_BAZAAR = BazaarContainerLayout.button(
                "GO_BACK_TO_BAZAAR",
                SlotAddress.fixed(31),
                query -> query.itemType(Items.PLAYER_HEAD).withCustomName("Go Back"));

        public static final SlotSpec MANAGE_ORDERS = BazaarContainerLayout.MANAGE_ORDERS;

        public static final SlotSpec VIEW_GRAPHS = BazaarContainerLayout.button(
                "VIEW_GRAPHS",
                SlotAddress.fixed(33),
                query -> query.itemType(Items.PAPER).withCustomName("View Graphs"));

        public static final SlotSpec INSTASELL_IGNORE = BazaarContainerLayout.button(
                "INSTASELL_IGNORE",
                SlotAddress.fixed(34),
                query -> query.itemType(Items.DROPPER).withCustomName("Instasell Ignore"));

        public static final Page INSTANCE = new Page();

        @Getter
        private final List<SlotSpec> slots = List.of(
                BUY_INSTANTLY,
                SELL_INSTANTLY,
                ITEM_DISPLAY,
                CREATE_BUY_ORDER,
                CREATE_SELL_OFFER,
                SELL_SACKS,
                GO_BACK,
                GO_BACK_TO_BAZAAR,
                MANAGE_ORDERS,
                VIEW_GRAPHS,
                INSTASELL_IGNORE);

        @Getter
        private final SlotSpec instantSellSpec = SELL_INSTANTLY;

        @Getter
        private final Optional<SlotSpec> sellSacksSpec = Optional.of(SELL_SACKS);

        private Page() {}

        @Override
        public BazaarScreenType getScreen() {
            return BazaarScreenType.PRODUCT_PAGE;
        }

        @Override
        public InstantSellResult parseInstantSell(ItemInfo item) {
            return InstantSellParser.parseProductPageOrder(item)
                    .map(parsed -> new InstantSellResult(parsed.toSellableList(), parsed.observedTax().orElse(null)))
                    .orElseGet(() -> new InstantSellResult(SellableItemList.EMPTY, null));
        }

        public static Optional<ProductInfo> displayProduct(ScreenContext context) {
            return INSTANCE.resolve(context, ITEM_DISPLAY)
                    .map(ItemInfo::itemStack)
                    .map(ItemStack::getCustomName)
                    .map(Component::getString)
                    .map(Util::stripFormatCodes)
                    .flatMap(ProductInfo::fromDisplayName);
        }
    }

    /** 1:1 layout for Bazaar product graph pages ({@code PRODUCT_GRAPHS_PAGE}). */
    public static final class Graphs implements BazaarContainerLayout {
        public static final SlotSpec BUY_PRICE = BazaarContainerLayout.button(
                "BUY_PRICE",
                SlotAddress.fixed(10),
                query -> query.itemType(Items.PAPER).withCustomName("Buy Price"));

        public static final SlotSpec BUY_ORDERS_VOLUME = BazaarContainerLayout.button(
                "BUY_ORDERS_VOLUME",
                SlotAddress.fixed(12),
                query -> query.itemType(Items.PAPER).withCustomName("Buy Orders Volume"));

        public static final SlotSpec INSTANT_SELL_VOLUME = BazaarContainerLayout.button(
                "INSTANT_SELL_VOLUME",
                SlotAddress.fixed(14),
                query -> query.itemType(Items.PAPER).withCustomName("Instant Sell Volume"));

        public static final SlotSpec INSTANT_SELL_MOVING_COINS = BazaarContainerLayout.button(
                "INSTANT_SELL_MOVING_COINS",
                SlotAddress.fixed(16),
                query -> query.itemType(Items.PAPER).withCustomName("Instant Sell Moving Coins"));

        public static final SlotSpec SELL_PRICE = BazaarContainerLayout.button(
                "SELL_PRICE",
                SlotAddress.fixed(19),
                query -> query.itemType(Items.PAPER).withCustomName("Sell Price"));

        public static final SlotSpec SELL_OFFERS_VOLUME = BazaarContainerLayout.button(
                "SELL_OFFERS_VOLUME",
                SlotAddress.fixed(21),
                query -> query.itemType(Items.PAPER).withCustomName("Sell Offers Volume"));

        public static final SlotSpec INSTANT_BUY_VOLUME = BazaarContainerLayout.button(
                "INSTANT_BUY_VOLUME",
                SlotAddress.fixed(23),
                query -> query.itemType(Items.PAPER).withCustomName("Instant Buy Volume"));

        public static final SlotSpec INSTANT_BUY_MOVING_COINS = BazaarContainerLayout.button(
                "INSTANT_BUY_MOVING_COINS",
                SlotAddress.fixed(25),
                query -> query.itemType(Items.PAPER).withCustomName("Instant Buy Moving Coins"));

        public static final SlotSpec GO_BACK = BazaarContainerLayout.GO_BACK;
        public static final SlotSpec CLOSE = BazaarContainerLayout.CLOSE;

        public static final Graphs INSTANCE = new Graphs();

        @Getter
        private final List<SlotSpec> slots = List.of(
                BUY_PRICE,
                BUY_ORDERS_VOLUME,
                INSTANT_SELL_VOLUME,
                INSTANT_SELL_MOVING_COINS,
                SELL_PRICE,
                SELL_OFFERS_VOLUME,
                INSTANT_BUY_VOLUME,
                INSTANT_BUY_MOVING_COINS,
                GO_BACK,
                CLOSE);

        private Graphs() {}

        @Override
        public BazaarScreenType getScreen() {
            return BazaarScreenType.PRODUCT_GRAPHS_PAGE;
        }
    }
}
