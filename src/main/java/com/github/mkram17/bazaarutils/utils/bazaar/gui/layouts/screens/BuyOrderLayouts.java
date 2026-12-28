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
 * 1:1 layouts for the Buy Order creation carriage:
 * Amount → Custom Amount Sign → Price → Custom Price Sign → Confirmation.
 */
public final class BuyOrderLayouts {
    public static final SlotSpec CANCEL = BazaarContainerLayout.button(
            "CANCEL",
            SlotAddress.fromEnd(4),
            query -> query.itemType(Items.BARRIER).withCustomName("Cancel Buy Order"));

    private BuyOrderLayouts() {}

    public static final class Amount implements SignTriggerLayout {
        /**
         * Smallest preset slot (tier-dependent: 64-stackable {@code Buy a stack!},
         * 16-stackable {@code Buy a stack!}, unstackable/books {@code Buy only one!},
         * Essence {@code Buy 50!}).
         */
        public static final SlotSpec SMALL_PRESET = BazaarContainerLayout.button(
                "SMALL_PRESET", SlotAddress.fixed(10), q -> q);

        /**
         * Middle preset slot (tier-dependent: 64-stackable {@code Buy a big stack!},
         * 16-stackable {@code Buy a big stack!}, unstackable {@code Buy a half-dozen!},
         * books {@code Buy 4!}, Essence {@code Buy 100!}).
         */
        public static final SlotSpec MEDIUM_PRESET = BazaarContainerLayout.button(
                "MEDIUM_PRESET", SlotAddress.fixed(12), q -> q);

        /**
         * Largest preset slot (tier-dependent: 64-stackable {@code Buy a thousand!},
         * 16-stackable {@code Buy a very big stack!}, unstackable {@code Buy a dozen!},
         * books {@code Buy 32!}, Essence {@code Buy 500!}).
         */
        public static final SlotSpec LARGE_PRESET = BazaarContainerLayout.button(
                "LARGE_PRESET", SlotAddress.fixed(14), q -> q);

        public static final SlotSpec CUSTOM_AMOUNT = BazaarContainerLayout.customAmount("CUSTOM_AMOUNT", SlotAddress.fixed(16));
        public static final SlotSpec GO_BACK = BazaarContainerLayout.GO_BACK;
        public static final SlotSpec CLOSE = BazaarContainerLayout.CLOSE;

        public static final Amount INSTANCE = new Amount();

        @Getter
        private final @NotNull List<SlotSpec> slots = List.of(
                SMALL_PRESET, MEDIUM_PRESET, LARGE_PRESET, CUSTOM_AMOUNT, GO_BACK, CLOSE);

        @Getter
        private final @NotNull SlotSpec signTriggerSpec = CUSTOM_AMOUNT;

        @Getter
        private final @NotNull BazaarSignLayout signLayout = CustomAmountSign.INSTANCE;

        private Amount() {}

        @Override
        public @NotNull BazaarScreenType getScreen() {
            return BazaarScreenType.BUY_ORDER_AMOUNT;
        }
    }

    public static final class CustomAmountSign implements BazaarSignLayout {
        public static final CustomAmountSign INSTANCE = new CustomAmountSign();

        @Getter
        private final @NotNull List<String> promptLines = List.of("", "^^^^^^^^^^^^^^^", "Enter amount", "to order");

        private CustomAmountSign() {}

        @Override
        public @NotNull BazaarScreenType getScreen() {
            return BazaarScreenType.BUY_ORDER_CUSTOM_AMOUNT_INPUT;
        }
    }

    public static final class Price implements SignTriggerLayout {
        public static final SlotSpec SAME_AS_TOP_ORDER = BazaarContainerLayout.button(
                "SAME_AS_TOP_ORDER",
                SlotAddress.fixed(10),
                query -> query.withCustomName("Same as Top Order"));

        public static final SlotSpec TOP_ORDER_PLUS_POINT_ONE = BazaarContainerLayout.button(
                "TOP_ORDER_PLUS_POINT_ONE",
                SlotAddress.fixed(12),
                query -> query.itemType(Items.GOLD_NUGGET).withCustomName("Top Order +0.1"));

        public static final SlotSpec SPREAD_PERCENT = BazaarContainerLayout.button(
                "SPREAD_PERCENT",
                SlotAddress.fixed(14),
                query -> query.itemType(Items.GOLDEN_HORSE_ARMOR).withCustomName("of Spread"));

        /** Shown when no competing buy orders exist on the book (paired with {@link #CUSTOM_PRICE} at slot 15). */
        public static final SlotSpec BELOW_LOWEST_OFFER = BazaarContainerLayout.button(
                "BELOW_LOWEST_OFFER",
                SlotAddress.fixed(11),
                query -> query.withCustomName("50% below lowest offer"));

        public static final SlotSpec CUSTOM_PRICE = BazaarContainerLayout.customPrice(
                "CUSTOM_PRICE", SlotAddress.range(15, 16), "Buy Order Setup");

        public static final SlotSpec GO_BACK = BazaarContainerLayout.GO_BACK;
        public static final SlotSpec CANCEL = BuyOrderLayouts.CANCEL;

        public static final Price INSTANCE = new Price();

        @Getter
        private final @NotNull List<SlotSpec> slots = List.of(
                SAME_AS_TOP_ORDER,
                TOP_ORDER_PLUS_POINT_ONE,
                SPREAD_PERCENT,
                BELOW_LOWEST_OFFER,
                CUSTOM_PRICE,
                GO_BACK,
                CANCEL);

        @Getter
        private final @NotNull SlotSpec signTriggerSpec = CUSTOM_PRICE;

        @Getter
        private final @NotNull BazaarSignLayout signLayout = CustomPriceSign.INSTANCE;

        private Price() {}

        @Override
        public @NotNull BazaarScreenType getScreen() {
            return BazaarScreenType.BUY_ORDER_PRICE;
        }
    }

    public static final class CustomPriceSign implements BazaarSignLayout {
        public static final CustomPriceSign INSTANCE = new CustomPriceSign();

        @Getter
        private final @NotNull List<String> promptLines = List.of("", "^^^^^^^^^^^^^^^", "Enter price", "big nerd");

        private CustomPriceSign() {}

        @Override
        public @NotNull BazaarScreenType getScreen() {
            return BazaarScreenType.BUY_ORDER_CUSTOM_PRICE_INPUT;
        }
    }

    public static final class Confirm implements OrderConfirmLayout {
        public static final SlotSpec CONFIRM = BazaarContainerLayout.button(
                "CONFIRM",
                SlotAddress.fixed(13),
                query -> query.withCustomName("Buy Order"));

        public static final SlotSpec GO_BACK = BazaarContainerLayout.GO_BACK;
        public static final SlotSpec CANCEL = BuyOrderLayouts.CANCEL;

        public static final Confirm INSTANCE = new Confirm();

        @Getter
        private final @NotNull List<SlotSpec> slots = List.of(CONFIRM, GO_BACK, CANCEL);

        @Getter
        private final @NotNull SlotSpec confirmSpec = CONFIRM;

        @Getter
        private final @NotNull TransactionType.Side side = TransactionType.Side.BUY;

        private Confirm() {}

        @Override
        public @NotNull BazaarScreenType getScreen() {
            return BazaarScreenType.BUY_ORDER_CONFIRMATION;
        }
    }
}
