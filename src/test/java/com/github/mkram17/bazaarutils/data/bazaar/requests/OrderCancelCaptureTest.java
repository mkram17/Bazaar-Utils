package com.github.mkram17.bazaarutils.data.bazaar.requests;

import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderRejectionEvent;
import com.github.mkram17.bazaarutils.testsupport.assertions.OrderAssertions;
import com.github.mkram17.bazaarutils.testsupport.data.HandledOrderApiFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.requests.ContainerInputCase;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OrderOptionsLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotSpec;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("OrderCancelCapture — cancel slot capture, unclaimed-goods hints, and rejection aborts")
class OrderCancelCaptureTest extends OrderCaptureTestBase {

    @org.junit.jupiter.api.Order(7)
    @RegisterExtension
    final HandledOrderApiFixture handledOrder = HandledOrderApiFixture.extension();

    @BeforeEach
    void setUp() {
        eventBus.register(new OrderCancelCapture());
    }

    @Nested
    @DisplayName("Cancel slot matching and rejection hints")
    class CancelSlotCapture {
        @ParameterizedTest(name = "{0}")
        @MethodSource("com.github.mkram17.bazaarutils.data.bazaar.requests.OrderCancelCaptureTest#cancelSlotCases")
        @DisplayName("Captures cancel slot click with expected rejection hint")
        void capturesCancelSlotWithExpectedHint(CancelSlotCase testCase) {
            Order order = testCase.orderFactory().get();
            orderStore.seed(activeProfile(), order);
            handledOrder.setOrder(order);

            Item buttonItem = testCase.redButton() ? Items.DYED_TERRACOTTA.red() : Items.DYED_TERRACOTTA.green();
            ItemStack cancelStack = cancelButtonStack(buttonItem, "Cancel Order", testCase.loreLine());
            StubContainer container = StubContainer.chest(3);
            int cancelSlot = container.put(testCase.slotSpec(), cancelStack);
            ScreenContext context = openScreen(container, testCase.screenType());

            eventBus.post(container.postClick(context, cancelSlot));

            OrderRequest.Cancel cancel = OrderAssertions.assertSinglePending(
                    outbox.pending(activeProfile()),
                    OrderRequest.Cancel.class);
            OrderAssertions.assertPendingCancel(cancel, order, testCase.expectedHint());
        }
    }

    @Nested
    @DisplayName("Guards and venue rejection aborts")
    class GuardsAndRejectionAborts {
        @ParameterizedTest(name = "{0}")
        @MethodSource("com.github.mkram17.bazaarutils.data.bazaar.requests.OrderCancelCaptureTest#cancelInputs")
        @DisplayName("Honors STANDARD_BUTTON profile and ignores burst clicks on CancelSpec")
        void honorsStandardButtonProfile(ContainerInputCase testCase) {
            Order openBuy = OrderFixtures.buyOrder("MITHRIL", 10.0, 128, 1_000L);
            orderStore.seed(activeProfile(), openBuy);
            handledOrder.setOrder(openBuy);

            ItemStack cancelStack = cancelButtonStack(
                    Items.DYED_TERRACOTTA.green(), "Cancel Order", "Cancels order and refunds 128x missing items.");
            StubContainer container = StubContainer.chest(3);
            int cancelSlot = container.put(OrderOptionsLayouts.PendingBuyOrder.CANCEL, cancelStack);
            ScreenContext context = openScreen(container, BazaarScreenType.PENDING_BUY_ORDER_OPTIONS);

            eventBus.post(container.postClick(context, cancelSlot, testCase.action(), testCase.burst()));
            assertEquals(testCase.expectedSubmitted() ? 1 : 0, outbox.pending(activeProfile()).size());
        }

        @Test
        @DisplayName("Ignores eager ORDER_OPTIONS placeholder context")
        void ignoresEagerOrderOptionsPlaceholder() {
            Order openBuy = OrderFixtures.buyOrder("MITHRIL", 10.0, 128, 1_000L);
            orderStore.seed(activeProfile(), openBuy);
            handledOrder.setOrder(openBuy);

            ItemStack cancelStack = cancelButtonStack(
                    Items.DYED_TERRACOTTA.green(), "Cancel Order", "Cancels order and refunds 128x missing items.");
            StubContainer container = StubContainer.chest(3);
            int cancelSlot = container.put(OrderOptionsLayouts.PendingBuyOrder.CANCEL, cancelStack);
            ScreenContext context = openScreen(container, BazaarScreenType.ORDER_OPTIONS);

            eventBus.post(container.postClick(context, cancelSlot));
            assertTrue(outbox.pending(activeProfile()).isEmpty());
        }

        @Test
        @DisplayName("Ignores cancel click when no order is focused")
        void ignoresClickWhenUnfocused() {
            Order openBuy = OrderFixtures.buyOrder("MITHRIL", 10.0, 128, 1_000L);
            orderStore.seed(activeProfile(), openBuy);

            StubContainer container = StubContainer.chest(3);
            int cancelSlot = container.put(
                    OrderOptionsLayouts.PendingBuyOrder.CANCEL,
                    cancelButtonStack(Items.DYED_TERRACOTTA.green(), "Cancel Order", "Cancels order and refunds 128x missing items."));
            ScreenContext context = openScreen(container, BazaarScreenType.PENDING_BUY_ORDER_OPTIONS);

            eventBus.post(container.postClick(context, cancelSlot));
            assertTrue(outbox.pending(activeProfile()).isEmpty());
        }

        @Test
        @DisplayName("Ignores clicks on non-cancel slots")
        void ignoresNonCancelSlot() {
            Order openBuy = OrderFixtures.buyOrder("MITHRIL", 10.0, 128, 1_000L);
            orderStore.seed(activeProfile(), openBuy);
            handledOrder.setOrder(openBuy);

            StubContainer container = StubContainer.chest(3);
            container.put(
                    OrderOptionsLayouts.PendingBuyOrder.CANCEL,
                    cancelButtonStack(Items.DYED_TERRACOTTA.green(), "Cancel Order", "Cancels order and refunds 128x missing items."));
            ScreenContext context = openScreen(container, BazaarScreenType.PENDING_BUY_ORDER_OPTIONS);

            eventBus.post(container.postClick(context, 15));
            assertTrue(outbox.pending(activeProfile()).isEmpty());
        }

        @Test
        @DisplayName("Ignores cancel click when active profile is missing")
        void ignoresMissingActiveProfile() {
            Order openBuy = OrderFixtures.buyOrder("MITHRIL", 10.0, 128, 1_000L);
            var originalProfile = activeProfile();
            orderStore.seed(originalProfile, openBuy);
            handledOrder.setOrder(openBuy);

            StubContainer container = StubContainer.chest(3);
            int cancelSlot = container.put(
                    OrderOptionsLayouts.PendingBuyOrder.CANCEL,
                    cancelButtonStack(Items.DYED_TERRACOTTA.green(), "Cancel Order", "Cancels order and refunds 128x missing items."));
            ScreenContext context = openScreen(container, BazaarScreenType.PENDING_BUY_ORDER_OPTIONS);

            profileSession.setActiveProfile(null);
            eventBus.post(container.postClick(context, cancelSlot));
            assertTrue(outbox.pending(originalProfile).isEmpty());
        }

        @Test
        @DisplayName("Aborts pending Cancel request on UnclaimedGoodsOnCancel chat error")
        void abortsPendingCancelOnUnclaimedGoodsError() {
            Order openBuy = OrderFixtures.buyOrder("MITHRIL", 10.0, 128, 1_000L);
            orderStore.seed(activeProfile(), openBuy);
            handledOrder.setOrder(openBuy);

            ItemStack greenCancelStack = cancelButtonStack(
                    Items.DYED_TERRACOTTA.green(), "Cancel Order", "Cancels order and refunds 128x missing items.");
            StubContainer container = StubContainer.chest(3);
            int cancelSlot = container.put(OrderOptionsLayouts.PendingBuyOrder.CANCEL, greenCancelStack);
            ScreenContext context = openScreen(container, BazaarScreenType.PENDING_BUY_ORDER_OPTIONS);

            eventBus.post(container.postClick(context, cancelSlot));
            assertEquals(1, outbox.pending(activeProfile()).size());

            eventBus.post(new OrderRejectionEvent.Cancel.UnclaimedGoods(
                    clock.millis(), "[Bazaar] You have goods to claim on this order!"));

            assertTrue(outbox.pending(activeProfile()).isEmpty());
        }
    }

    // ── Method Sources & Helpers ──────────────────────────────────────────

    static Stream<CancelSlotCase> cancelSlotCases() {
        return Stream.of(
                new CancelSlotCase(
                        "Unfilled buy order without hint",
                        () -> OrderFixtures.buyOrder("MITHRIL", 10.0, 128, 1_000L),
                        false,
                        "Cancels order and refunds 128x missing items.",
                        OrderOptionsLayouts.PendingBuyOrder.CANCEL,
                        BazaarScreenType.PENDING_BUY_ORDER_OPTIONS,
                        null),
                new CancelSlotCase(
                        "Sell offer without hint",
                        () -> OrderFixtures.sellOrder("MITHRIL", 15.0, 64, 1_000L),
                        false,
                        "Cancels offer and refunds 64x items.",
                        OrderOptionsLayouts.SellOffer.CANCEL,
                        BazaarScreenType.SELL_OFFER_OPTIONS,
                        null),
                new CancelSlotCase(
                        "Filled buy order red cancel with UNCLAIMED_GOODS",
                        () -> OrderFixtures.buy("MITHRIL").price(10.0).amount(128).placedAt(1_000L).filledAt(2_000L).build(),
                        true,
                        "Cannot cancel order while there are goods to claim!",
                        OrderOptionsLayouts.CompletedBuyOrder.CANCEL,
                        BazaarScreenType.COMPLETED_BUY_ORDER_OPTIONS,
                        OrderRequest.CancelHint.UNCLAIMED_GOODS),
                new CancelSlotCase(
                        "Partially filled buy order green cancel attaches UNCLAIMED_GOODS",
                        () -> OrderFixtures.buy("MITHRIL").price(10.0).amount(128).partiallyFilled(32, 2_000L).placedAt(1_000L).build(),
                        false,
                        "Cancels order and refunds 96x missing items.",
                        OrderOptionsLayouts.PendingBuyOrder.CANCEL,
                        BazaarScreenType.PENDING_BUY_ORDER_OPTIONS,
                        OrderRequest.CancelHint.UNCLAIMED_GOODS));
    }

    static List<ContainerInputCase> cancelInputs() {
        return ContainerInputCase.STANDARD_BUTTON;
    }

    record CancelSlotCase(
            String label,
            Supplier<Order> orderFactory,
            boolean redButton,
            String loreLine,
            SlotSpec slotSpec,
            BazaarScreenType screenType,
            @Nullable OrderRequest.CancelHint expectedHint
    ) {
        @Override
        public String toString() {
            return label;
        }
    }

    private static ItemStack cancelButtonStack(Item itemType, String customName, String loreLine) {
        return ItemInfoFixtures.itemStack(itemType, customName, loreLine);
    }
}
