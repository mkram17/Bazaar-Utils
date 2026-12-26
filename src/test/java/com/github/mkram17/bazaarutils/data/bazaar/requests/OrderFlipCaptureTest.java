package com.github.mkram17.bazaarutils.data.bazaar.requests;

import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.FlipAllowedUnitPriceEvent;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderRejectionEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.mixin.AccessorSignEditScreen;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.assertions.OrderAssertions;
import com.github.mkram17.bazaarutils.testsupport.data.HandledOrderApiFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.pipeline.OrderRequestBufferFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.InMemoryOrderStore;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser.ParsedFlipPrice;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.Mockito;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("OrderFlipCapture — flip sign parsing and flip rejection aborts")
class OrderFlipCaptureTest {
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
    final OrderRequestBufferFixture outbox = OrderRequestBufferFixture.extension(clockMs::get, orderStore);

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
        eventBus.register(new OrderFlipCapture());
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Flip price capture on sign close")
    class FlipPriceCapture {
        @Test
        @DisplayName("Submits OrderRequest.Flip with parsed price for a flippable filled buy order")
        void capturesValidFlipPriceForFlippableBuyOrder() {
            Order flippableBuy = OrderFixtures.buy("MITHRIL").price(10.0).amount(128).placedAt(1_000L).filledAt(2_000L).build();
            orderStore.seed(profileSession.requireActiveProfile(), flippableBuy);
            handledOrder.setOrder(flippableBuy);

            AbstractSignEditScreen signScreen = registerFlipSignScreen("25.5", "", "", "");

            eventBus.post(new ScreenChangeEvent.Pre(signScreen, null));

            OrderRequest.Flip flip = OrderAssertions.assertSinglePending(
                    outbox.pending(profileSession.requireActiveProfile()),
                    OrderRequest.Flip.class);
            assertEquals(flippableBuy.id(), flip.target().id());
            assertFalse(flip.expectsRejection());
            ParsedFlipPrice.Valid validPrice = assertInstanceOf(ParsedFlipPrice.Valid.class, flip.priceInput());
            assertEquals(25.5, validPrice.price());
        }

        @Test
        @DisplayName("Submits expectsRejection Flip request when sign text is malformed")
        void capturesMalformedFlipPriceAsRejectedSubmission() {
            Order flippableBuy = OrderFixtures.buy("MITHRIL").price(10.0).amount(128).placedAt(1_000L).filledAt(2_000L).build();
            orderStore.seed(profileSession.requireActiveProfile(), flippableBuy);
            handledOrder.setOrder(flippableBuy);

            AbstractSignEditScreen signScreen = registerFlipSignScreen("not-a-number", "", "", "");

            eventBus.post(new ScreenChangeEvent.Pre(signScreen, null));

            OrderRequest.Flip flip = OrderAssertions.assertSinglePending(
                    outbox.pending(profileSession.requireActiveProfile()),
                    OrderRequest.Flip.class);
            assertTrue(flip.expectsRejection());
            assertInstanceOf(ParsedFlipPrice.Malformed.class, flip.priceInput());
        }
    }

    @Nested
    @DisplayName("Guards for empty signs, non-flippable orders, and missing profile")
    class GuardsAndIgnores {
        @Test
        @DisplayName("Ignores blank sign input, non-flippable orders, and missing active profile")
        void ignoresEmptySignNonFlippableOrderAndMissingProfile() {
            Order flippableBuy = OrderFixtures.buy("MITHRIL").price(10.0).amount(128).placedAt(1_000L).filledAt(2_000L).build();
            Order unfilledBuy = OrderFixtures.buyOrder("MITHRIL", 10.0, 128, 1_000L);
            Order sellOffer = OrderFixtures.sell("MITHRIL").price(15.0).amount(128).placedAt(1_000L).filledAt(2_000L).build();
            orderStore.seed(profileSession.requireActiveProfile(), flippableBuy, unfilledBuy, sellOffer);

            handledOrder.setOrder(flippableBuy);
            AbstractSignEditScreen emptySign = registerFlipSignScreen("", "", "", "");
            eventBus.post(new ScreenChangeEvent.Pre(emptySign, null));
            assertTrue(outbox.pending(profileSession.requireActiveProfile()).isEmpty());

            AbstractSignEditScreen validSign = registerFlipSignScreen("20.0", "", "", "");
            handledOrder.setOrder(unfilledBuy);
            eventBus.post(new ScreenChangeEvent.Pre(validSign, null));

            handledOrder.setOrder(sellOffer);
            eventBus.post(new ScreenChangeEvent.Pre(validSign, null));
            assertTrue(outbox.pending(profileSession.requireActiveProfile()).isEmpty());

            var originalProfile = profileSession.requireActiveProfile();
            handledOrder.setOrder(flippableBuy);
            profileSession.setActiveProfile(null);
            eventBus.post(new ScreenChangeEvent.Pre(validSign, null));
            assertTrue(outbox.pending(originalProfile).isEmpty());
        }
    }

    @Nested
    @DisplayName("Venue flip rejection aborts and guidance hints")
    class VenueRejectionAborts {
        @Test
        @DisplayName("Aborts pending Flip request on FlipPriceTooLow error")
        void abortsPendingFlipRequestOnFlipError() {
            Order flippableBuy = OrderFixtures.buy("MITHRIL").price(10.0).amount(128).placedAt(1_000L).filledAt(2_000L).build();
            orderStore.seed(profileSession.requireActiveProfile(), flippableBuy);
            handledOrder.setOrder(flippableBuy);

            AbstractSignEditScreen signScreen = registerFlipSignScreen("9.5", "", "", "");
            eventBus.post(new ScreenChangeEvent.Pre(signScreen, null));
            assertEquals(1, outbox.pending(profileSession.requireActiveProfile()).size());

            eventBus.post(new OrderRejectionEvent.Flip.PriceTooLow(
                    clockMs.get(), "[Bazaar] Price too low", 9.5, 10.0));

            assertTrue(outbox.pending(profileSession.requireActiveProfile()).isEmpty());
        }

        @Test
        @DisplayName("FlipAllowedUnitPrice hint is informational and does not abort a pending Flip")
        void allowedUnitPriceHintDoesNotAbortPendingFlip() {
            Order flippableBuy = OrderFixtures.buy("MITHRIL").price(10.0).amount(128).placedAt(1_000L).filledAt(2_000L).build();
            orderStore.seed(profileSession.requireActiveProfile(), flippableBuy);
            handledOrder.setOrder(flippableBuy);

            AbstractSignEditScreen signScreen = registerFlipSignScreen("25.0", "", "", "");
            eventBus.post(new ScreenChangeEvent.Pre(signScreen, null));
            assertEquals(1, outbox.pending(profileSession.requireActiveProfile()).size());

            eventBus.post(new FlipAllowedUnitPriceEvent(
                    clockMs.get(), "[Bazaar] Allowed unit price: 15.0 coins", 15.0));

            assertEquals(1, outbox.pending(profileSession.requireActiveProfile()).size());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private AbstractSignEditScreen registerFlipSignScreen(String... lines) {
        AbstractSignEditScreen signScreen = mock(
                AbstractSignEditScreen.class,
                Mockito.withSettings().extraInterfaces(AccessorSignEditScreen.class));
        when(((AccessorSignEditScreen) signScreen).getMessages()).thenReturn(lines);
        screenFixture.registerScreen(signScreen, BazaarScreenType.COMPLETED_BUY_ORDER_FLIP_PRICE_INPUT);
        return signScreen;
    }
}
