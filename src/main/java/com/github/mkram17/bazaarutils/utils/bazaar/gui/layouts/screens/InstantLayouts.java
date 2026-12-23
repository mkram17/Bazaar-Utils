package com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens;

import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.BazaarContainerLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.BazaarSignLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.ConfirmableLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.SignTriggerLayout;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotAddress;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotSpec;
import lombok.Getter;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * 1:1 layouts for instant-transaction screens and their confirmations.
 */
public final class InstantLayouts {
    private InstantLayouts() {}

    public static final class Buy implements SignTriggerLayout {
        public static final SlotSpec SMALL_PRESET = BazaarContainerLayout.button(
                "SMALL_PRESET",
                SlotAddress.fixed(10),
                query -> query.withCustomName("Buy only one!", "Buy 50!"));

        public static final SlotSpec MEDIUM_PRESET = BazaarContainerLayout.button(
                "MEDIUM_PRESET",
                SlotAddress.fixed(12),
                query -> query.withCustomName("Buy a stack!", "Buy 4!", "Buy 100!"));

        public static final SlotSpec LARGE_PRESET = BazaarContainerLayout.button(
                "LARGE_PRESET",
                SlotAddress.fixed(14),
                query -> query.withCustomName("Fill my inventory!", "Buy 500!"));

        public static final SlotSpec FILL_INVENTORY_SIGN = BazaarContainerLayout.button(
                "FILL_INVENTORY_SIGN",
                SlotAddress.fixed(14),
                query -> query.itemType(Items.OAK_SIGN).withCustomName("Fill my inventory!"));

        public static final SlotSpec CUSTOM_AMOUNT = BazaarContainerLayout.customAmount("CUSTOM_AMOUNT", SlotAddress.fixed(16));
        public static final SlotSpec GO_BACK = BazaarContainerLayout.GO_BACK;
        public static final SlotSpec CLOSE = BazaarContainerLayout.CLOSE;

        public static final Buy INSTANCE = new Buy();

        @Getter
        private final @NotNull List<SlotSpec> slots = List.of(
                SMALL_PRESET, MEDIUM_PRESET, LARGE_PRESET, FILL_INVENTORY_SIGN, CUSTOM_AMOUNT, GO_BACK, CLOSE);

        @Getter
        private final @NotNull SlotSpec signTriggerSpec = CUSTOM_AMOUNT;

        @Getter
        private final @NotNull BazaarSignLayout signLayout = BuyCustomAmountSign.INSTANCE;

        private Buy() {}

        @Override
        public @NotNull BazaarScreenType getScreen() {
            return BazaarScreenType.INSTANT_BUY;
        }
    }

    public static final class BuyCustomAmountSign implements BazaarSignLayout {
        public static final BuyCustomAmountSign INSTANCE = new BuyCustomAmountSign();

        @Getter
        private final @NotNull List<String> promptLines = List.of("", "^^^^^^^^^^^^^^^", "Enter amount", "to order");

        private BuyCustomAmountSign() {}

        @Override
        public @NotNull BazaarScreenType getScreen() {
            return BazaarScreenType.INSTANT_BUY_CUSTOM_AMOUNT_INPUT;
        }
    }

    public static final class Sell implements BazaarContainerLayout {
        public static final SlotSpec SELL_STACK = BazaarContainerLayout.button(
                "SELL_STACK",
                SlotAddress.fixed(11),
                query -> query.withCustomName("Sell a stack!"));

        public static final SlotSpec SELL_HALF_INVENTORY = BazaarContainerLayout.button(
                "SELL_HALF_INVENTORY",
                SlotAddress.fixed(13),
                query -> query.itemType(Items.CHEST).withCustomName("Sell half your inventory!"));

        public static final SlotSpec SELL_WHOLE_INVENTORY = BazaarContainerLayout.button(
                "SELL_WHOLE_INVENTORY",
                SlotAddress.fixed(15),
                query -> query.itemType(Items.CHEST).withCustomName("Sell whole inventory!"));

        public static final SlotSpec GO_BACK = BazaarContainerLayout.GO_BACK;
        public static final SlotSpec CLOSE = BazaarContainerLayout.CLOSE;

        public static final Sell INSTANCE = new Sell();

        @Getter
        private final @NotNull List<SlotSpec> slots = List.of(
                SELL_STACK, SELL_HALF_INVENTORY, SELL_WHOLE_INVENTORY, GO_BACK, CLOSE);

        private Sell() {}

        @Override
        public @NotNull BazaarScreenType getScreen() {
            return BazaarScreenType.INSTANT_SELL;
        }
    }

    public static final class SellProductConfirm implements ConfirmableLayout {
        public static final SlotSpec CONFIRM = BazaarContainerLayout.button(
                "CONFIRM",
                SlotAddress.fixed(13),
                query -> query.itemType(Items.BARRIER).withCustomName("WARNING"));

        public static final SlotSpec GO_BACK = BazaarContainerLayout.GO_BACK;
        public static final SlotSpec CLOSE = BazaarContainerLayout.CLOSE;

        public static final SellProductConfirm INSTANCE = new SellProductConfirm();

        @Getter
        private final @NotNull List<SlotSpec> slots = List.of(CONFIRM, GO_BACK, CLOSE);

        @Getter
        private final @NotNull SlotSpec confirmSpec = CONFIRM;

        private SellProductConfirm() {}

        @Override
        public @NotNull BazaarScreenType getScreen() {
            return BazaarScreenType.INSTANT_SELL_PRODUCT_CONFIRMATION;
        }
    }

    public static final class SellCatalogConfirm implements ConfirmableLayout {
        public static final SlotSpec CONFIRM = BazaarContainerLayout.button(
                "CONFIRM",
                SlotAddress.fixed(11),
                query -> query.itemType(Items.HOPPER).withCustomName("Selling whole inventory"));

        public static final SlotSpec CANCEL = BazaarContainerLayout.button(
                "CANCEL",
                SlotAddress.fixed(15),
                query -> query.itemType(Items.DYED_TERRACOTTA.red()).withCustomName("Cancel"));

        public static final SellCatalogConfirm INSTANCE = new SellCatalogConfirm();

        @Getter
        private final @NotNull List<SlotSpec> slots = List.of(CONFIRM, CANCEL);

        @Getter
        private final @NotNull SlotSpec confirmSpec = CONFIRM;

        private SellCatalogConfirm() {}

        @Override
        public @NotNull BazaarScreenType getScreen() {
            return BazaarScreenType.INSTANT_SELL_CATALOG_CONFIRMATION;
        }
    }
}
