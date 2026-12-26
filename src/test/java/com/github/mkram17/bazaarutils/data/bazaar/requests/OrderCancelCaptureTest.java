package com.github.mkram17.bazaarutils.data.bazaar.requests;

import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderRejectionEvent;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.assertions.OrderAssertions;
import com.github.mkram17.bazaarutils.testsupport.data.HandledOrderApiFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.pipeline.OrderRequestBufferFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.InMemoryOrderStore;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OrderOptionsLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("OrderCancelCapture — cancel slot capture, unclaimed-goods hints, and rejection aborts")
class OrderCancelCaptureTest {
    @org.junit.jupiter.api.Order(1)
    private final AtomicLong clockMs = new AtomicLong(1_000_000_000L);

    @org.junit.jupiter.api.Order(2)
    @RegisterExtension
    final ProfileSessionFixture profileSession = ProfileSessionFixture.extension();

    @org.junit.jupiter.api.Order(3)
    @RegisterExtension
    final InMemoryOrderStore orderStore = InMemoryOrderStore.extension();

    @org.junit.jupiter.api.Order(4)
    @RegisterExtension
    final OrderRequestBufferFixture buffer = OrderRequestBufferFixture.extension(clockMs::get, orderStore);

    @org.junit.jupiter.api.Order(5)
    @RegisterExtension
    final BazaarScreenFixture screenFixture = BazaarScreenFixture.extension();

    @org.junit.jupiter.api.Order(6)
    @RegisterExtension
    final HandledOrderApiFixture handledOrder = HandledOrderApiFixture.extension();

    @org.junit.jupiter.api.Order(7)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void setUp() {
        eventBus.register(new OrderCancelCapture());
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Cancel slot matching and rejection hints")
    class CancelSlotCapture {
        @Test
        @DisplayName("Captures unfilled buy-order cancel click without rejection hint")
        void capturesUnfilledBuyCancelWithoutHint() {
            Order openBuy = OrderFixtures.buyOrder("MITHRIL", 10.0, 128, 1_000L);
            orderStore.seed(profileSession.requireActiveProfile(), openBuy);
            handledOrder.setOrder(openBuy);

            ItemStack cancelStack = cancelButtonStack(
                    Items.DYED_TERRACOTTA.green(), "Cancel Order", "Cancels order and refunds 128x missing items.");
            StubContainer container = StubContainer.chest(3);
            int cancelSlot = container.put(OrderOptionsLayouts.PendingBuyOrder.CANCEL, cancelStack);
            ScreenContext context = openOptionsScreen(container, BazaarScreenType.PENDING_BUY_ORDER_OPTIONS);

            eventBus.post(container.postClick(context, cancelSlot));

            OrderRequest.Cancel cancel = OrderAssertions.assertSinglePending(
                    buffer.pending(profileSession.requireActiveProfile()),
                    OrderRequest.Cancel.class);
            OrderAssertions.assertPendingCancel(cancel, openBuy, null);
        }

        @Test
        @DisplayName("Captures sell-offer cancel click without rejection hint")
        void capturesSellOfferCancelWithoutHint() {
            Order openSell = OrderFixtures.sellOrder("MITHRIL", 15.0, 64, 1_000L);
            orderStore.seed(profileSession.requireActiveProfile(), openSell);
            handledOrder.setOrder(openSell);

            ItemStack cancelStack = cancelButtonStack(
                    Items.DYED_TERRACOTTA.green(), "Cancel Order", "Cancels offer and refunds 64x items.");
            StubContainer container = StubContainer.chest(3);
            int cancelSlot = container.put(OrderOptionsLayouts.SellOffer.CANCEL, cancelStack);
            ScreenContext context = openOptionsScreen(container, BazaarScreenType.SELL_OFFER_OPTIONS);

            eventBus.post(container.postClick(context, cancelSlot));

            OrderRequest.Cancel cancel = OrderAssertions.assertSinglePending(
                    buffer.pending(profileSession.requireActiveProfile()),
                    OrderRequest.Cancel.class);
            OrderAssertions.assertPendingCancel(cancel, openSell, null);
        }

        @Test
        @DisplayName("Captures filled buy-order red cancel button with CancelHint.UNCLAIMED_GOODS")
        void capturesFilledBuyCancelWithUnclaimedGoodsHint() {
            Order filledBuy = OrderFixtures.buy("MITHRIL").price(10.0).amount(128).placedAt(1_000L).filledAt(2_000L).build();
            orderStore.seed(profileSession.requireActiveProfile(), filledBuy);
            handledOrder.setOrder(filledBuy);

            ItemStack redCancelStack = cancelButtonStack(
                    Items.DYED_TERRACOTTA.red(),
                    "Cancel Order",
                    "Cannot cancel order while there are goods to claim!");
            StubContainer container = StubContainer.chest(3);
            int cancelSlot = container.put(OrderOptionsLayouts.CompletedBuyOrder.CANCEL, redCancelStack);
            ScreenContext context = openOptionsScreen(container, BazaarScreenType.COMPLETED_BUY_ORDER_OPTIONS);

            eventBus.post(container.postClick(context, cancelSlot));

            OrderRequest.Cancel cancel = OrderAssertions.assertSinglePending(
                    buffer.pending(profileSession.requireActiveProfile()),
                    OrderRequest.Cancel.class);
            OrderAssertions.assertPendingCancel(cancel, filledBuy, OrderRequest.CancelHint.UNCLAIMED_GOODS);
        }

        @Test
        @DisplayName("Attaches CancelHint.UNCLAIMED_GOODS when focused order is not cancellable despite green cancel slot")
        void attachesUnclaimedGoodsHintWhenFocusedOrderIsNotCancellable() {
            Order partiallyFilledBuy = OrderFixtures.buy("MITHRIL").price(10.0).amount(128).partiallyFilled(32, 2_000L).placedAt(1_000L).build();
            orderStore.seed(profileSession.requireActiveProfile(), partiallyFilledBuy);
            handledOrder.setOrder(partiallyFilledBuy);

            ItemStack greenCancelStack = cancelButtonStack(
                    Items.DYED_TERRACOTTA.green(), "Cancel Order", "Cancels order and refunds 96x missing items.");
            StubContainer container = StubContainer.chest(3);
            int cancelSlot = container.put(OrderOptionsLayouts.PendingBuyOrder.CANCEL, greenCancelStack);
            ScreenContext context = openOptionsScreen(container, BazaarScreenType.PENDING_BUY_ORDER_OPTIONS);

            eventBus.post(container.postClick(context, cancelSlot));

            OrderRequest.Cancel cancel = OrderAssertions.assertSinglePending(
                    buffer.pending(profileSession.requireActiveProfile()),
                    OrderRequest.Cancel.class);
            OrderAssertions.assertPendingCancel(cancel, partiallyFilledBuy, OrderRequest.CancelHint.UNCLAIMED_GOODS);
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Guards and venue rejection aborts")
    class GuardsAndRejectionAborts {
        @ParameterizedTest(name = "{0}")
        @MethodSource("cancelInputs")
        @DisplayName("honors STANDARD_BUTTON profile and ignores burst clicks on CancelSpec")
        void honorsStandardButtonProfile(CancelInputCase testCase) {
            Order openBuy = OrderFixtures.buyOrder("MITHRIL", 10.0, 128, 1_000L);
            orderStore.seed(profileSession.requireActiveProfile(), openBuy);
            handledOrder.setOrder(openBuy);

            ItemStack cancelStack = cancelButtonStack(
                    Items.DYED_TERRACOTTA.green(), "Cancel Order", "Cancels order and refunds 128x missing items.");
            StubContainer container = StubContainer.chest(3);
            int cancelSlot = container.put(OrderOptionsLayouts.PendingBuyOrder.CANCEL, cancelStack);
            ScreenContext context = openOptionsScreen(container, BazaarScreenType.PENDING_BUY_ORDER_OPTIONS);

            eventBus.post(container.postClick(context, cancelSlot, testCase.action(), testCase.burst()));
            assertEquals(testCase.expectedSubmitted() ? 1 : 0, buffer.pending(profileSession.requireActiveProfile()).size());
        }

        @Test
        @DisplayName("ignores eager ORDER_OPTIONS placeholder context")
        void ignoresEagerOrderOptionsPlaceholder() {
            Order openBuy = OrderFixtures.buyOrder("MITHRIL", 10.0, 128, 1_000L);
            orderStore.seed(profileSession.requireActiveProfile(), openBuy);
            handledOrder.setOrder(openBuy);

            ItemStack cancelStack = cancelButtonStack(
                    Items.DYED_TERRACOTTA.green(), "Cancel Order", "Cancels order and refunds 128x missing items.");
            StubContainer container = StubContainer.chest(3);
            int cancelSlot = container.put(OrderOptionsLayouts.PendingBuyOrder.CANCEL, cancelStack);
            ScreenContext context = openOptionsScreen(container, BazaarScreenType.ORDER_OPTIONS);

            eventBus.post(container.postClick(context, cancelSlot));
            assertTrue(buffer.pending(profileSession.requireActiveProfile()).isEmpty());
        }

        @Test
        @DisplayName("Ignores non-cancel slots, unfocused state, and missing active profile")
        void ignoresNonCancelSlotsUnfocusedOrderAndMissingProfile() {
            Order openBuy = OrderFixtures.buyOrder("MITHRIL", 10.0, 128, 1_000L);
            orderStore.seed(profileSession.requireActiveProfile(), openBuy);

            ItemStack greenCancelStack = cancelButtonStack(
                    Items.DYED_TERRACOTTA.green(), "Cancel Order", "Cancels order and refunds 128x missing items.");
            StubContainer container = StubContainer.chest(3);
            int cancelSlot = container.put(OrderOptionsLayouts.PendingBuyOrder.CANCEL, greenCancelStack);
            ScreenContext context = openOptionsScreen(container, BazaarScreenType.PENDING_BUY_ORDER_OPTIONS);

            eventBus.post(container.postClick(context, cancelSlot));
            assertTrue(buffer.pending(profileSession.requireActiveProfile()).isEmpty());

            handledOrder.setOrder(openBuy);
            eventBus.post(container.postClick(context, 15));
            assertTrue(buffer.pending(profileSession.requireActiveProfile()).isEmpty());

            var originalProfile = profileSession.requireActiveProfile();
            profileSession.setActiveProfile(null);
            eventBus.post(container.postClick(context, cancelSlot));
            assertTrue(buffer.pending(originalProfile).isEmpty());
        }

        @Test
        @DisplayName("Aborts pending Cancel request on UnclaimedGoodsOnCancel chat error")
        void abortsPendingCancelOnUnclaimedGoodsError() {
            Order openBuy = OrderFixtures.buyOrder("MITHRIL", 10.0, 128, 1_000L);
            orderStore.seed(profileSession.requireActiveProfile(), openBuy);
            handledOrder.setOrder(openBuy);

            ItemStack greenCancelStack = cancelButtonStack(
                    Items.DYED_TERRACOTTA.green(), "Cancel Order", "Cancels order and refunds 128x missing items.");
            StubContainer container = StubContainer.chest(3);
            int cancelSlot = container.put(OrderOptionsLayouts.PendingBuyOrder.CANCEL, greenCancelStack);
            ScreenContext context = openOptionsScreen(container, BazaarScreenType.PENDING_BUY_ORDER_OPTIONS);

            eventBus.post(container.postClick(context, cancelSlot));
            assertEquals(1, buffer.pending(profileSession.requireActiveProfile()).size());

            eventBus.post(new OrderRejectionEvent.Cancel.UnclaimedGoods(
                    clockMs.get(), "[Bazaar] You have goods to claim on this order!"));

            assertTrue(buffer.pending(profileSession.requireActiveProfile()).isEmpty());
        }

        Stream<CancelInputCase> cancelInputs() {
            return Stream.of(
                    new CancelInputCase("RIGHT accepted", ContainerAction.RIGHT, false, true),
                    new CancelInputCase("hotbar swap accepted", new ContainerAction.Swap(new ContainerAction.SwapTarget.Hotbar(0)), false, true),
                    new CancelInputCase("DROP_ONE accepted", ContainerAction.DROP_ONE, false, true),
                    new CancelInputCase("SHIFT_LEFT rejected", ContainerAction.SHIFT_LEFT, false, false),
                    new CancelInputCase("SWAP_OFFHAND rejected", ContainerAction.SWAP_OFFHAND, false, false),
                    new CancelInputCase("DROP_STACK rejected", ContainerAction.DROP_STACK, false, false),
                    new CancelInputCase("CLONE rejected", ContainerAction.CLONE, false, false),
                    new CancelInputCase("doubleClickBurst rejected", ContainerAction.LEFT, true, false));
        }

        record CancelInputCase(String label, ContainerAction action, boolean burst, boolean expectedSubmitted) {
            @Override public String toString() { return label; }
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private ScreenContext openOptionsScreen(StubContainer container, BazaarScreenType screenType) {
        AbstractContainerScreen<ChestMenu> screen = container.asContainerScreen();
        return screenFixture.setCurrentScreen(screen, screenType);
    }

    private static ItemStack cancelButtonStack(Item itemType, String customName, String loreLine) {
        return ItemInfoFixtures.itemStack(itemType, customName, loreLine);
    }
}
