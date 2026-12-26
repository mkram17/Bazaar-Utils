package com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens;

import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.BazaarContainerLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.BazaarSignLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.OrderOptionsLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.SignTriggerLayout;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotAddress;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotSpec;
import lombok.Getter;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * 1:1 layouts for Bazaar Order Options menus and the flip-price sign screen.
 */
public final class OrderOptionsLayouts {
    private OrderOptionsLayouts() {}

    public static final class SellOffer implements OrderOptionsLayout {
        public static final SlotSpec CANCEL = BazaarContainerLayout.button(
                "CANCEL",
                SlotAddress.fixed(13),
                query -> query.itemType(Items.DYED_TERRACOTTA.green())
                        .withCustomName("Cancel Order")
                        .withLore("x items."));

        public static final SlotSpec GO_BACK = BazaarContainerLayout.GO_BACK;
        public static final SlotSpec CLOSE = BazaarContainerLayout.CLOSE;

        public static final SellOffer INSTANCE = new SellOffer();

        @Getter
        private final @NotNull List<SlotSpec> slots = List.of(CANCEL, GO_BACK, CLOSE);

        @Getter
        private final @NotNull SlotSpec cancelSpec = CANCEL;

        private SellOffer() {}

        @Override
        public @NotNull BazaarScreenType getScreen() {
            return BazaarScreenType.SELL_OFFER_OPTIONS;
        }
    }

    public static final class PendingBuyOrder implements OrderOptionsLayout {
        public static final SlotSpec CANCEL = BazaarContainerLayout.button(
                "CANCEL",
                SlotAddress.fixed(11),
                query -> query.itemType(Items.DYED_TERRACOTTA.green())
                        .withCustomName("Cancel Order")
                        .withLore("x missing items."));

        public static final SlotSpec FLIP = BazaarContainerLayout.button(
                "FLIP",
                SlotAddress.fixed(15),
                query -> query.itemType(Items.NAME_TAG)
                        .withCustomName("Flip Order")
                        .withLore("This order can't be flipped until it is filled!"));

        public static final SlotSpec GO_BACK = BazaarContainerLayout.GO_BACK;
        public static final SlotSpec CLOSE = BazaarContainerLayout.CLOSE;

        public static final PendingBuyOrder INSTANCE = new PendingBuyOrder();

        @Getter
        private final @NotNull List<SlotSpec> slots = List.of(CANCEL, FLIP, GO_BACK, CLOSE);

        @Getter
        private final @NotNull SlotSpec cancelSpec = CANCEL;

        private PendingBuyOrder() {}

        @Override
        public @NotNull BazaarScreenType getScreen() {
            return BazaarScreenType.PENDING_BUY_ORDER_OPTIONS;
        }
    }

    public static final class CompletedBuyOrder implements OrderOptionsLayout, SignTriggerLayout {
        public static final SlotSpec CANCEL = BazaarContainerLayout.button(
                "CANCEL",
                SlotAddress.fixed(11),
                query -> query.itemType(Items.DYED_TERRACOTTA.red())
                        .withCustomName("Cancel Order")
                        .withLore("Cannot cancel order while there are goods to claim!"));

        public static final SlotSpec FLIP = BazaarContainerLayout.button(
                "FLIP",
                SlotAddress.fixed(15),
                query -> query.itemType(Items.NAME_TAG)
                        .withCustomName("Flip Order")
                        .withLore("Click to pick new price!"));

        public static final SlotSpec GO_BACK = BazaarContainerLayout.GO_BACK;
        public static final SlotSpec CLOSE = BazaarContainerLayout.CLOSE;

        public static final CompletedBuyOrder INSTANCE = new CompletedBuyOrder();

        @Getter
        private final @NotNull List<SlotSpec> slots = List.of(CANCEL, FLIP, GO_BACK, CLOSE);

        @Getter
        private final @NotNull SlotSpec cancelSpec = CANCEL;

        @Getter
        private final @NotNull SlotSpec signTriggerSpec = FLIP;

        @Getter
        private final @NotNull BazaarSignLayout signLayout = FlipPriceSign.INSTANCE;

        private CompletedBuyOrder() {}

        @Override
        public boolean isCancelBlockedByUnclaimedGoods() {
            return true;
        }

        @Override
        public @NotNull BazaarScreenType getScreen() {
            return BazaarScreenType.COMPLETED_BUY_ORDER_OPTIONS;
        }
    }

    public static final class FlipPriceSign implements BazaarSignLayout {
        public static final FlipPriceSign INSTANCE = new FlipPriceSign();

        @Getter
        private final @NotNull List<String> promptLines = List.of("", "^^Flipping^^", "Previous price:");

        private FlipPriceSign() {}

        @Override
        public @NotNull BazaarScreenType getScreen() {
            return BazaarScreenType.COMPLETED_BUY_ORDER_FLIP_PRICE_INPUT;
        }
    }
}
