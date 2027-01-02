package com.github.mkram17.bazaarutils.data.bazaar.requests;

import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.FlipAllowedUnitPriceEvent;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderRejectionEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.mixins.accessors.AbstractSignEditScreenAccessor;
import com.github.mkram17.bazaarutils.testsupport.assertions.OrderAssertions;
import com.github.mkram17.bazaarutils.testsupport.data.HandledOrderApiFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;

import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("OrderFlipCapture — flip sign parsing and flip rejection aborts")
class OrderFlipCaptureTest extends OrderCaptureTestBase {

    @org.junit.jupiter.api.Order(7)
    @RegisterExtension
    final HandledOrderApiFixture handledOrder = HandledOrderApiFixture.extension();

    @BeforeEach
    void setUp() {
        eventBus.register(new OrderFlipCapture());
    }

    @Nested
    @DisplayName("Flip price capture on sign close")
    class FlipPriceCapture {
        @Test
        @DisplayName("Submits OrderRequest.Flip with parsed price for a flippable filled buy order")
        void capturesValidFlipPriceForFlippableBuyOrder() {
            Order flippableBuy = OrderFixtures.buy("MITHRIL").price(10.0).amount(128).placedAt(1_000L).filledAt(2_000L).build();
            orderStore.seed(activeProfile(), flippableBuy);
            handledOrder.setOrder(flippableBuy);

            AbstractSignEditScreen signScreen = registerFlipSignScreen("25.5", "", "", "");

            eventBus.post(new ScreenChangeEvent.Pre(signScreen, null));

            OrderRequest.Flip flip = OrderAssertions.assertSinglePending(
                    outbox.pending(activeProfile()),
                    OrderRequest.Flip.class);
            assertEquals(flippableBuy.id(), flip.target().id());
            assertFalse(flip.expectsRejection());
            TransactionConfirmationParser.ParsedFlipPrice.Valid validPrice = assertInstanceOf(TransactionConfirmationParser.ParsedFlipPrice.Valid.class, flip.priceInput());
            assertEquals(25.5, validPrice.price());
        }

        @Test
        @DisplayName("Submits expectsRejection Flip request when sign text is malformed")
        void capturesMalformedFlipPriceAsRejectedSubmission() {
            Order flippableBuy = OrderFixtures.buy("MITHRIL").price(10.0).amount(128).placedAt(1_000L).filledAt(2_000L).build();
            orderStore.seed(activeProfile(), flippableBuy);
            handledOrder.setOrder(flippableBuy);

            AbstractSignEditScreen signScreen = registerFlipSignScreen("not-a-number", "", "", "");

            eventBus.post(new ScreenChangeEvent.Pre(signScreen, null));

            OrderRequest.Flip flip = OrderAssertions.assertSinglePending(
                    outbox.pending(activeProfile()),
                    OrderRequest.Flip.class);
            assertTrue(flip.expectsRejection());
            assertInstanceOf(TransactionConfirmationParser.ParsedFlipPrice.Malformed.class, flip.priceInput());
        }
    }

    @Nested
    @DisplayName("Guards for empty signs, non-flippable orders, and missing profile")
    class GuardsAndIgnores {
        @Test
        @DisplayName("Ignores blank sign input")
        void ignoresBlankSignInput() {
            Order flippableBuy = OrderFixtures.buy("MITHRIL").price(10.0).amount(128).placedAt(1_000L).filledAt(2_000L).build();
            orderStore.seed(activeProfile(), flippableBuy);
            handledOrder.setOrder(flippableBuy);

            AbstractSignEditScreen emptySign = registerFlipSignScreen("", "", "", "");
            eventBus.post(new ScreenChangeEvent.Pre(emptySign, null));

            assertTrue(outbox.pending(activeProfile()).isEmpty());
        }

        @Test
        @DisplayName("Ignores non-flippable orders (unfilled buy and sell offer)")
        void ignoresNonFlippableOrders() {
            Order unfilledBuy = OrderFixtures.buyOrder("MITHRIL", 10.0, 128, 1_000L);
            Order sellOffer = OrderFixtures.sell("MITHRIL").price(15.0).amount(128).placedAt(1_000L).filledAt(2_000L).build();
            orderStore.seed(activeProfile(), unfilledBuy, sellOffer);

            AbstractSignEditScreen validSign = registerFlipSignScreen("20.0", "", "", "");
            handledOrder.setOrder(unfilledBuy);
            eventBus.post(new ScreenChangeEvent.Pre(validSign, null));

            handledOrder.setOrder(sellOffer);
            eventBus.post(new ScreenChangeEvent.Pre(validSign, null));

            assertTrue(outbox.pending(activeProfile()).isEmpty());
        }

        @Test
        @DisplayName("Ignores flip sign close when active profile is missing")
        void ignoresMissingActiveProfile() {
            Order flippableBuy = OrderFixtures.buy("MITHRIL").price(10.0).amount(128).placedAt(1_000L).filledAt(2_000L).build();
            var originalProfile = activeProfile();
            orderStore.seed(originalProfile, flippableBuy);
            handledOrder.setOrder(flippableBuy);

            AbstractSignEditScreen validSign = registerFlipSignScreen("20.0", "", "", "");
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
            orderStore.seed(activeProfile(), flippableBuy);
            handledOrder.setOrder(flippableBuy);

            AbstractSignEditScreen signScreen = registerFlipSignScreen("9.5", "", "", "");
            eventBus.post(new ScreenChangeEvent.Pre(signScreen, null));
            assertEquals(1, outbox.pending(activeProfile()).size());

            eventBus.post(new OrderRejectionEvent.Flip.PriceTooLow(
                    clock.millis(), "[Bazaar] Price too low", 9.5, 10.0));

            assertTrue(outbox.pending(activeProfile()).isEmpty());
        }

        @Test
        @DisplayName("FlipAllowedUnitPrice hint is informational and does not abort a pending Flip")
        void allowedUnitPriceHintDoesNotAbortPendingFlip() {
            Order flippableBuy = OrderFixtures.buy("MITHRIL").price(10.0).amount(128).placedAt(1_000L).filledAt(2_000L).build();
            orderStore.seed(activeProfile(), flippableBuy);
            handledOrder.setOrder(flippableBuy);

            AbstractSignEditScreen signScreen = registerFlipSignScreen("25.0", "", "", "");
            eventBus.post(new ScreenChangeEvent.Pre(signScreen, null));
            assertEquals(1, outbox.pending(activeProfile()).size());

            eventBus.post(new FlipAllowedUnitPriceEvent(
                    clock.millis(), "[Bazaar] Allowed unit price: 15.0 coins", 15.0));

            assertEquals(1, outbox.pending(activeProfile()).size());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private AbstractSignEditScreen registerFlipSignScreen(String... lines) {
        AbstractSignEditScreen signScreen = mock(
                AbstractSignEditScreen.class,
                Mockito.withSettings().extraInterfaces(AbstractSignEditScreenAccessor.class));
        when(((AbstractSignEditScreenAccessor) signScreen).bazaarutils$getMessages()).thenReturn(lines);
        screenFixture.registerScreen(signScreen, BazaarScreenType.COMPLETED_BUY_ORDER_FLIP_PRICE_INPUT);

        return signScreen;
    }
}
