package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.features.debug.DebugDumps;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.assertions.DebugDumpAssertions;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.conversions.BazaarConversionsFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.InMemoryOrderStore;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderProgress;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.debug.DebugDocument;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import tech.thatgravyboat.skyblockapi.api.events.location.ServerDisconnectEvent;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("HandledOrderAPI — focused order lifecycle")
class HandledOrderApiTest {
    @org.junit.jupiter.api.Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @org.junit.jupiter.api.Order(2)
    @RegisterExtension
    final ProfileSessionFixture profileSession = ProfileSessionFixture.extension();

    @org.junit.jupiter.api.Order(3)
    @RegisterExtension
    final BazaarScreenFixture screenFixture = BazaarScreenFixture.extension();

    @org.junit.jupiter.api.Order(4)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    @org.junit.jupiter.api.Order(5)
    @RegisterExtension
    final BazaarConversionsFixture conversions = BazaarConversionsFixture.extension();

    @org.junit.jupiter.api.Order(6)
    @RegisterExtension
    final InMemoryOrderStore orderStore = InMemoryOrderStore.extension();

    private Order openBuy;
    private Order filledBuy;
    private StubContainer ordersContainer;
    private ContainerScreen ordersScreen;
    private ScreenContext ordersCtx;

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void setUp() {
        conversions.seedDefaults(Map.of("FIG_LOG", "Fig Log", "MITHRIL", "Mithril"));
        eventBus.register(new HandledOrderAPI());

        openBuy = OrderFixtures.buyOrder("MITHRIL", 10.0, 64, 1_000L);
        filledBuy = OrderFixtures.buy("MITHRIL").price(10.0).amount(64).placedAt(1_000L).filledAt(2_000L).build();

        ordersContainer = StubContainer.chest(4)
                .put(10, ItemInfoFixtures.itemStack("BUY Mithril"))
                .put(11, ItemInfoFixtures.itemStack("BUY Mithril", "Shift Left-click to claim into Sacks!"))
                .put(12, ItemInfoFixtures.itemStack("BUY Diamond"));
        ordersScreen = ordersContainer.asContainerScreen();
        ordersCtx = screenFixture.setCurrentScreen(ordersScreen, BazaarScreenType.ORDERS_PAGE);
        screenFixture.bindRenderedOrders(Map.of(10, openBuy, 11, filledBuy));
    }

    @AfterEach
    void resetSingleton() {
        eventBus.post(new ProfileChangeEvent("cleanup"));
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Test
    @DisplayName("focuses open order on OPTIONS click, preserves across options/flip sign, and clears when leaving flow")
    void focusesOrderAndPreservesAcrossManagementFlow() {
        eventBus.post(ordersContainer.postClick(ordersCtx, 10));
        assertEquals(openBuy.id(), HandledOrderAPI.get().orElseThrow().id());
        assertEquals("MITHRIL", HandledOrderAPI.getAsInfo().orElseThrow().getProductId());

        Screen optionsScreen = mock(Screen.class);
        screenFixture.setCurrentScreen(optionsScreen, BazaarScreenType.PENDING_BUY_ORDER_OPTIONS);
        eventBus.post(new ScreenChangeEvent.Post(ordersScreen, optionsScreen));
        assertEquals(openBuy.id(), HandledOrderAPI.get().orElseThrow().id());

        Screen flipSign = mock(Screen.class);
        screenFixture.setCurrentScreen(flipSign, BazaarScreenType.COMPLETED_BUY_ORDER_FLIP_PRICE_INPUT);
        eventBus.post(new ScreenChangeEvent.Post(optionsScreen, flipSign));
        assertEquals(openBuy.id(), HandledOrderAPI.get().orElseThrow().id());

        screenFixture.setCurrentScreen(ordersScreen, BazaarScreenType.ORDERS_PAGE);
        eventBus.post(new ScreenChangeEvent.Post(flipSign, ordersScreen));
        assertTrue(HandledOrderAPI.get().isEmpty());
    }

    @Test
    @DisplayName("focuses filled order on SHIFT_RIGHT while ignoring non-accepted CLONE and burst clicks")
    void ignoresNonAcceptedAndBurstClicksWithoutOverwritingFocus() {
        eventBus.post(ordersContainer.postClick(ordersCtx, 11, ContainerAction.SHIFT_RIGHT, false));
        assertEquals(filledBuy.id(), HandledOrderAPI.get().orElseThrow().id());

        eventBus.post(ordersContainer.postClick(ordersCtx, 10, ContainerAction.CLONE, false));
        assertEquals(filledBuy.id(), HandledOrderAPI.get().orElseThrow().id());

        eventBus.post(ordersContainer.postClick(ordersCtx, 11, ContainerAction.LEFT, true));
        assertEquals(filledBuy.id(), HandledOrderAPI.get().orElseThrow().id());
    }

    @Test
    @DisplayName("clears focus on claim click, unrendered slot, profile switch, and disconnect while ignoring empty cells")
    void clearsFocusOnClaimUnrenderedSlotProfileSwitchAndDisconnect() {
        // Non-OPTIONS claim click clears focus.
        eventBus.post(ordersContainer.postClick(ordersCtx, 11, ContainerAction.SHIFT_RIGHT, false));
        eventBus.post(ordersContainer.postClick(ordersCtx, 11, ContainerAction.LEFT, false));
        assertTrue(HandledOrderAPI.get().isEmpty());

        // Empty cell is ignored by SlotRegion; non-empty unrendered slot clears focus.
        eventBus.post(ordersContainer.postClick(ordersCtx, 11, ContainerAction.RIGHT, false));
        assertTrue(HandledOrderAPI.get().isPresent());
        eventBus.post(ordersContainer.postClick(ordersCtx, 13, ContainerAction.LEFT, false));
        assertTrue(HandledOrderAPI.get().isPresent());
        eventBus.post(ordersContainer.postClick(ordersCtx, 12, ContainerAction.LEFT, false));
        assertTrue(HandledOrderAPI.get().isEmpty());

        eventBus.post(ordersContainer.postClick(ordersCtx, 10));
        eventBus.post(new ProfileChangeEvent("switch"));
        assertTrue(HandledOrderAPI.get().isEmpty());

        eventBus.post(ordersContainer.postClick(ordersCtx, 10));
        eventBus.post(ServerDisconnectEvent.INSTANCE);
        assertTrue(HandledOrderAPI.get().isEmpty());
    }

    @Test
    @DisplayName("resolves live order from UserOrdersStorage after background fill and falls back to snapshot when absent")
    void resolvesLiveOrderAndFallsBackToCaptureSnapshot() {
        var activeProfile = profileSession.requireActiveProfile();
        eventBus.post(ordersContainer.postClick(ordersCtx, 10));
        assertEquals(openBuy, HandledOrderAPI.get().orElseThrow());

        Order updatedInStorage = OrderFixtures.withFill(
                openBuy,
                OrderProgress.exact(32, 0).filled(),
                new OrderStatus.Partial(1_000L, 3_000L));
        orderStore.seed(activeProfile, updatedInStorage);

        Order resolved = HandledOrderAPI.get().orElseThrow();
        assertEquals(32, resolved.filledAmount());
        assertEquals(updatedInStorage, resolved);

        orderStore.seed(activeProfile, List.of());
        assertEquals(openBuy, HandledOrderAPI.get().orElseThrow());
    }

    @Test
    @DisplayName("renders HandledOrderAPI.DUMP with focused order description or none")
    void rendersDumpWithFocusedAndClearedState() {
        DebugDumps dumps = new DebugDumps(List.of(HandledOrderAPI.DUMP));

        DebugDocument emptyDoc = dumps.build(HandledOrderAPI.DUMP);
        DebugDumpAssertions.assertLabeledDumpContains("staged", emptyDoc.toPlainBody(), "focused: none");

        eventBus.post(ordersContainer.postClick(ordersCtx, 10));
        DebugDocument focusedDoc = dumps.build(HandledOrderAPI.DUMP);
        DebugDumpAssertions.assertLabeledDumpContains("staged", focusedDoc.toPlainBody(), "MITHRIL", "Buy");
    }

    @Test
    @DisplayName("advances HandledOrderAPI.generation() on focus and clear while staying current on no-op actions")
    void advancesGenerationOnFocusAndClear() {
        Generation gen = HandledOrderAPI.generation();
        Object initial = gen.capture();

        eventBus.post(ordersContainer.postClick(ordersCtx, 10));
        assertFalse(gen.isCurrent(initial));
        Object focusedStamp = gen.capture();

        // Non-accepted click leaves generation unchanged.
        eventBus.post(ordersContainer.postClick(ordersCtx, 11, ContainerAction.CLONE, false));
        assertTrue(gen.isCurrent(focusedStamp));

        eventBus.post(new ProfileChangeEvent("switch"));
        assertFalse(gen.isCurrent(focusedStamp));
        Object clearedStamp = gen.capture();

        // Clearing an already-empty focus does not advance generation.
        eventBus.post(ServerDisconnectEvent.INSTANCE);
        assertTrue(gen.isCurrent(clearedStamp));
    }
}
