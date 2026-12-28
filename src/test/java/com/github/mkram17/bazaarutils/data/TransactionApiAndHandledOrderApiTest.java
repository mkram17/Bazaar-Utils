package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversionsTestBridge;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import tech.thatgravyboat.skyblockapi.api.events.location.ServerDisconnectEvent;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("TransactionAPI & HandledOrderAPI")
class TransactionApiAndHandledOrderApiTest {
    @org.junit.jupiter.api.Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @org.junit.jupiter.api.Order(2)
    @RegisterExtension
    final ProfileSessionFixture profileSession =
            ProfileSessionFixture.extension();

    @org.junit.jupiter.api.Order(3)
    @RegisterExtension
    final BazaarScreenFixture screenFixture = BazaarScreenFixture.extension();

    @org.junit.jupiter.api.Order(4)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void setUp() {
        BazaarConversionsTestBridge.seedDefaults(Map.of("FIG_LOG", "Fig Log", "MITHRIL", "Mithril"));
    }

    @AfterEach
    void resetSingletons() {
        eventBus.post(new ProfileChangeEvent("cleanup"));
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("TransactionAPI pre-submit staging lifecycle")
    class TransactionApiLifecycle {
        @BeforeEach
        void register() {
            eventBus.register(new TransactionAPI());
        }

        @Test
        @DisplayName("captures BUY_ORDER and SELL_OFFER confirmations and clears on carried cursor, malformed lore, exit, profile, and disconnect")
        void managesStagedConfirmations() {
            StubContainer buyContainer = StubContainer.chest(3).put(13, ItemInfoFixtures.itemStack(
                    "Confirm Buy Order",
                    "§7Price per unit: §63.8 coins",
                    "§7Order: §a1,000x §fFig Log"));
            ContainerScreen buyScreen = buyContainer.asContainerScreen();
            screenFixture.setCurrentScreen(buyScreen, BazaarScreenType.BUY_ORDER_CONFIRMATION);
            eventBus.post(buyContainer.loadedEvent(buyScreen, BazaarScreenType.BUY_ORDER_CONFIRMATION, "Confirm Buy Order"));

            var stagedBuy = TransactionAPI.get().orElseThrow();
            assertEquals("FIG_LOG", stagedBuy.productId());
            assertEquals(TransactionType.Side.BUY, stagedBuy.side());

            // Non-empty carried cursor item clears pending ticket.
            ContainerScreen carriedScreen = buyContainer.screen().playerInventory(null).containerId(2).carried(new ItemStack(Items.STONE)).build();
            screenFixture.setCurrentScreen(carriedScreen, BazaarScreenType.BUY_ORDER_CONFIRMATION);
            eventBus.post(buyContainer.loadedEvent(carriedScreen, BazaarScreenType.BUY_ORDER_CONFIRMATION, "Confirm Buy Order"));
            assertTrue(TransactionAPI.get().isEmpty());

            // Sell offer confirmation stages properly and stays across confirmation-to-confirmation screen change.
            StubContainer sellContainer = StubContainer.chest(3).put(13, ItemInfoFixtures.itemStack(
                    "Confirm Sell Offer",
                    "§7Price per unit: §612.5 coins",
                    "§7Selling: §a250x §fFig Log"));
            ContainerScreen sellScreen = sellContainer.asContainerScreen();
            screenFixture.setCurrentScreen(sellScreen, BazaarScreenType.SELL_OFFER_CONFIRMATION);
            eventBus.post(sellContainer.loadedEvent(sellScreen, BazaarScreenType.SELL_OFFER_CONFIRMATION, "Confirm Sell Offer"));
            assertEquals(TransactionType.Side.SELL, TransactionAPI.get().orElseThrow().side());

            eventBus.post(new ScreenChangeEvent.Post(buyScreen, sellScreen));
            assertTrue(TransactionAPI.get().isPresent());

            // Malformed confirm slot clears pending.
            StubContainer malformed = StubContainer.chest(3).put(13, ItemInfoFixtures.itemStack("Confirm Sell Offer", "Broken lore"));
            ContainerScreen malformedScreen = malformed.asContainerScreen();
            screenFixture.setCurrentScreen(malformedScreen, BazaarScreenType.SELL_OFFER_CONFIRMATION);
            eventBus.post(malformed.loadedEvent(malformedScreen, BazaarScreenType.SELL_OFFER_CONFIRMATION, "Confirm Sell Offer"));
            assertTrue(TransactionAPI.get().isEmpty());

            // Re-stage then verify exit, profile change, and disconnect all clear.
            screenFixture.setCurrentScreen(sellScreen, BazaarScreenType.SELL_OFFER_CONFIRMATION);
            eventBus.post(sellContainer.loadedEvent(sellScreen, BazaarScreenType.SELL_OFFER_CONFIRMATION, "Confirm Sell Offer"));
            Screen main = mock(Screen.class);
            screenFixture.setCurrentScreen(main, BazaarScreenType.MAIN_PAGE);
            eventBus.post(new ScreenChangeEvent.Post(sellScreen, main));
            assertTrue(TransactionAPI.get().isEmpty());

            screenFixture.setCurrentScreen(sellScreen, BazaarScreenType.SELL_OFFER_CONFIRMATION);
            eventBus.post(sellContainer.loadedEvent(sellScreen, BazaarScreenType.SELL_OFFER_CONFIRMATION, "Confirm Sell Offer"));
            eventBus.post(new ProfileChangeEvent("switch"));
            assertTrue(TransactionAPI.get().isEmpty());

            screenFixture.setCurrentScreen(sellScreen, BazaarScreenType.SELL_OFFER_CONFIRMATION);
            eventBus.post(sellContainer.loadedEvent(sellScreen, BazaarScreenType.SELL_OFFER_CONFIRMATION, "Confirm Sell Offer"));
            eventBus.post(ServerDisconnectEvent.INSTANCE);
            assertTrue(TransactionAPI.get().isEmpty());
        }
    }

    @Nested
    @DisplayName("HandledOrderAPI focus lifecycle")
    class HandledOrderApiLifecycle {
        @BeforeEach
        void register() {
            eventBus.register(new HandledOrderAPI());
        }

        @Test
        @DisplayName("tracks OPTIONS clicks, ignores non-accepted actions, preserves across options/flip sign, and clears on claim or exit")
        void managesFocusedOrderLifecycle() {
            Order openBuy = OrderFixtures.buyOrder("MITHRIL", 10.0, 64, 1_000L);
            Order filledBuy = OrderFixtures.buy("MITHRIL").price(10.0).amount(64).placedAt(1_000L).filledAt(2_000L).build();

            StubContainer ordersContainer = StubContainer.chest(4)
                    .put(10, ItemInfoFixtures.itemStack("BUY Mithril"))
                    .put(11, ItemInfoFixtures.itemStack("BUY Mithril", "Shift Left-click to claim into Sacks!"))
                    .put(12, ItemInfoFixtures.itemStack("BUY Diamond"));
            ContainerScreen ordersScreen = ordersContainer.asContainerScreen();
            ScreenContext ordersCtx = screenFixture.setCurrentScreen(ordersScreen, BazaarScreenType.ORDERS_PAGE);
            screenFixture.bindRenderedOrders(Map.of(10, openBuy, 11, filledBuy));

            // Left-click open buy -> OPTIONS -> focuses openBuy.
            eventBus.post(ordersContainer.postClick(ordersCtx, 10));
            assertEquals(openBuy.id(), HandledOrderAPI.get().orElseThrow().id());
            assertEquals("MITHRIL", HandledOrderAPI.getAsInfo().orElseThrow().getProductId());

            // Preserved across concrete ORDER_OPTIONS and flip sign screens.
            Screen optionsScreen = mock(Screen.class);
            screenFixture.setCurrentScreen(optionsScreen, BazaarScreenType.PENDING_BUY_ORDER_OPTIONS);
            eventBus.post(new ScreenChangeEvent.Post(ordersScreen, optionsScreen));
            assertEquals(openBuy.id(), HandledOrderAPI.get().orElseThrow().id());

            Screen flipSign = mock(Screen.class);
            screenFixture.setCurrentScreen(flipSign, BazaarScreenType.COMPLETED_BUY_ORDER_FLIP_PRICE_INPUT);
            eventBus.post(new ScreenChangeEvent.Post(optionsScreen, flipSign));
            assertEquals(openBuy.id(), HandledOrderAPI.get().orElseThrow().id());

            // Leaving management flow clears focus.
            screenFixture.setCurrentScreen(ordersScreen, BazaarScreenType.ORDERS_PAGE);
            eventBus.post(new ScreenChangeEvent.Post(flipSign, ordersScreen));
            assertTrue(HandledOrderAPI.get().isEmpty());

            // SHIFT_RIGHT on filled buy focuses filledBuy; non-accepted CLONE & burst do NOT overwrite/clear focus.
            eventBus.post(ordersContainer.postClick(ordersCtx, 11, ContainerAction.SHIFT_RIGHT, false));
            assertEquals(filledBuy.id(), HandledOrderAPI.get().orElseThrow().id());
            eventBus.post(ordersContainer.postClick(ordersCtx, 10, ContainerAction.CLONE, false));
            assertEquals(filledBuy.id(), HandledOrderAPI.get().orElseThrow().id());
            eventBus.post(ordersContainer.postClick(ordersCtx, 11, ContainerAction.LEFT, true));
            assertEquals(filledBuy.id(), HandledOrderAPI.get().orElseThrow().id());

            // Non-OPTIONS claim click clears focus.
            eventBus.post(ordersContainer.postClick(ordersCtx, 11, ContainerAction.LEFT, false));
            assertTrue(HandledOrderAPI.get().isEmpty());

            // Re-focus: empty cell is ignored by SlotRegion, non-empty unrendered slot clears, plus profile change and disconnect.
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
    }
}
