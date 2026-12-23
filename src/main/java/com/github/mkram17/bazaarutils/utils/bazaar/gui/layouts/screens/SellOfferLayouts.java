package com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens;

import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.BazaarContainerLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.BazaarSignLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.OrderConfirmLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.SignTriggerLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotAddress;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotSpec;
import lombok.Getter;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * 1:1 layouts for the Sell Offer creation carriage:
 * Amount → Custom Amount Sign → Price → Custom Price Sign → Confirmation.
 */
public final class SellOfferLayouts {
    public static final SlotSpec CANCEL = BazaarContainerLayout.button(
            "CANCEL",
            SlotAddress.fromEnd(4),
            query -> query.itemType(Items.BARRIER).withCustomName("Cancel Sell Offer"));

    private SellOfferLayouts() {}

    public static final class Amount implements SignTriggerLayout {
        public static final SlotSpec SELL_STACK = BazaarContainerLayout.button(
                "SELL_STACK",
                SlotAddress.fixed(10),
                query -> query.withCustomName("Sell a stack!"));

        public static final SlotSpec SELL_HALF_INVENTORY = BazaarContainerLayout.button(
                "SELL_HALF_INVENTORY",
                SlotAddress.fixed(12),
                query -> query.itemType(Items.CHEST).withCustomName("Sell half your inventory!"));

        public static final SlotSpec SELL_WHOLE_INVENTORY = BazaarContainerLayout.button(
                "SELL_WHOLE_INVENTORY",
                SlotAddress.fixed(14),
                query -> query.itemType(Items.CHEST).withCustomName("Sell whole inventory!"));

        public static final SlotSpec CUSTOM_AMOUNT = BazaarContainerLayout.customAmount("CUSTOM_AMOUNT", SlotAddress.fixed(16));
        public static final SlotSpec GO_BACK = BazaarContainerLayout.GO_BACK;
        public static final SlotSpec CLOSE = BazaarContainerLayout.CLOSE;

        public static final Amount INSTANCE = new Amount();

        @Getter
        private final @NotNull List<SlotSpec> slots = List.of(
                SELL_STACK, SELL_HALF_INVENTORY, SELL_WHOLE_INVENTORY, CUSTOM_AMOUNT, GO_BACK, CLOSE);

        @Getter
        private final @NotNull SlotSpec signTriggerSpec = CUSTOM_AMOUNT;

        @Getter
        private final @NotNull BazaarSignLayout signLayout = CustomAmountSign.INSTANCE;

        private Amount() {}

        @Override
        public @NotNull BazaarScreenType getScreen() {
            return BazaarScreenType.SELL_OFFER_AMOUNT;
        }
    }

    public static final class CustomAmountSign implements BazaarSignLayout {
        public static final CustomAmountSign INSTANCE = new CustomAmountSign();

        @Getter
        private final @NotNull List<String> promptLines = List.of("", "^^^^^^^^^^^^^^^", "Enter amount", "to sell");

        private CustomAmountSign() {}

        @Override
        public @NotNull BazaarScreenType getScreen() {
            return BazaarScreenType.SELL_OFFER_CUSTOM_AMOUNT_INPUT;
        }
    }

    public static final class Price implements SignTriggerLayout {
        public static final SlotSpec SAME_AS_BEST_OFFER = BazaarContainerLayout.button(
                "SAME_AS_BEST_OFFER",
                SlotAddress.fixed(10),
                query -> query.withCustomName("Same as Best Offer"));

        public static final SlotSpec BEST_OFFER_MINUS_POINT_ONE = BazaarContainerLayout.button(
                "BEST_OFFER_MINUS_POINT_ONE",
                SlotAddress.fixed(12),
                query -> query.itemType(Items.GOLD_NUGGET).withCustomName("Best Offer -0.1"));

        public static final SlotSpec SPREAD_PERCENT = BazaarContainerLayout.button(
                "SPREAD_PERCENT",
                SlotAddress.fixed(14),
                query -> query.itemType(Items.GOLDEN_HORSE_ARMOR).withCustomName("of Spread"));

        public static final SlotSpec CUSTOM_PRICE = BazaarContainerLayout.customPrice(
                "CUSTOM_PRICE", SlotAddress.range(15, 16), "Sell Offer Setup");

        public static final SlotSpec GO_BACK = BazaarContainerLayout.GO_BACK;
        public static final SlotSpec CANCEL = SellOfferLayouts.CANCEL;

        public static final Price INSTANCE = new Price();

        @Getter
        private final @NotNull List<SlotSpec> slots = List.of(
                SAME_AS_BEST_OFFER, BEST_OFFER_MINUS_POINT_ONE, SPREAD_PERCENT, CUSTOM_PRICE, GO_BACK, CANCEL);

        @Getter
        private final @NotNull SlotSpec signTriggerSpec = CUSTOM_PRICE;

        @Getter
        private final @NotNull BazaarSignLayout signLayout = CustomPriceSign.INSTANCE;

        private Price() {}

        @Override
        public @NotNull BazaarScreenType getScreen() {
            return BazaarScreenType.SELL_OFFER_PRICE;
        }
    }

    public static final class CustomPriceSign implements BazaarSignLayout {
        public static final CustomPriceSign INSTANCE = new CustomPriceSign();

        @Getter
        private final @NotNull List<String> promptLines = List.of("", "^^^^^^^^^^^^^^^", "Enter price", "per unit");

        private CustomPriceSign() {}

        @Override
        public @NotNull BazaarScreenType getScreen() {
            return BazaarScreenType.SELL_OFFER_CUSTOM_PRICE_INPUT;
        }
    }

    public static final class Confirm implements OrderConfirmLayout {
        public static final SlotSpec CONFIRM = BazaarContainerLayout.button(
                "CONFIRM",
                SlotAddress.fixed(13),
                query -> query.withCustomName("Sell Offer"));

        public static final SlotSpec GO_BACK = BazaarContainerLayout.GO_BACK;
        public static final SlotSpec CANCEL = SellOfferLayouts.CANCEL;

        public static final Confirm INSTANCE = new Confirm();

        @Getter
        private final @NotNull List<SlotSpec> slots = List.of(CONFIRM, GO_BACK, CANCEL);

        @Getter
        private final @NotNull SlotSpec confirmSpec = CONFIRM;

        @Getter
        private final @NotNull TransactionType.Side side = TransactionType.Side.SELL;

        private Confirm() {}

        @Override
        public @NotNull BazaarScreenType getScreen() {
            return BazaarScreenType.SELL_OFFER_CONFIRMATION;
        }
    }
}
