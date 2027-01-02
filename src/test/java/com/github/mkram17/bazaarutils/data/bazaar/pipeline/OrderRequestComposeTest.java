package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderRefund;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderSlotPosition;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrdersPageGrid;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("OrderRequest — delta composition")
class OrderRequestComposeTest {

    @Test
    @DisplayName("Place.compose handles crossing orders, known-price resting orders, and unknown-price orders")
    void placeComposeHandlesCrossingAndUnknownPriceOrders() {
        var book = BookFixtures.productWithSides(
                "TEST_COMP",
                List.of(BookFixtures.apiLevel(10.0, 40L, 1, 1_000L)),
                List.of(BookFixtures.apiLevel(8.0, 30L, 1, 1_000L)),
                new BazaarDataOrigin.ApiSnapshot(1_000L));

        // Place.compose with crossing buy order (40 crossed on asks @ 10.0, 60 resting @ 10.0)
        var placeOrigin = new BazaarDataOrigin.OrderPlaced(2_000L);
        var placeDelta = OrderRequest.Place.compose(
                "TEST_COMP", TransactionType.BUY_ORDER, PriceInfo.exact(10.0), 100,
                placeOrigin, book.getBookView(), List.of(), OrderAttribution.Self.INSTANCE);
        assertEquals(40, placeDelta.order().filledAmount());
        assertEquals(60, placeDelta.order().unfilledAmount());
        assertInstanceOf(BookMutation.Compound.class, placeDelta.mutation());

        // Place.compose(Order) returns BookMutation.none() when !hasKnownPrice()
        var unknownOrder = OrderFixtures.buy("TEST_COMP").unknownPrice().unknownSlot().amount(50).placedAt(2_000L).filledAt(2_000L).build();
        var unknownDelta = OrderRequest.Place.compose(unknownOrder);
        assertInstanceOf(BookMutation.None.class, unknownDelta.mutation());

        // Place.compose(Order) with known price creates place + walkUpTo
        var knownPartial = OrderFixtures.buy("TEST_COMP").price(9.0).amount(100).partiallyFilled(25, 2_000L).placedAt(1_000L).build();
        var knownDelta = OrderRequest.Place.compose(knownPartial);
        assertInstanceOf(BookMutation.Compound.class, knownDelta.mutation());
    }

    @Test
    @DisplayName("Claim.compose produces None on zero fillGap and Decrement on positive fillGap")
    void claimComposeHandlesZeroAndPositiveFillGap() {
        var claimOrigin = new BazaarDataOrigin.OrderClaimed(3_000L);
        var filledOrder = OrderFixtures.buy("TEST_COMP").price(10.0).amount(100).placedAt(1_000L).filledAt(2_000L).build();
        var noGapClaim = OrderRequest.Claim.compose(filledOrder, 100, claimOrigin);
        assertInstanceOf(BookMutation.None.class, noGapClaim.mutation());
        assertTrue(noGapClaim.after().isTerminal());

        var lagOrder = OrderFixtures.buy("TEST_COMP").price(10.0).amount(100).partiallyFilled(40, 2_000L).placedAt(1_000L).build();
        var gapClaim = OrderRequest.Claim.compose(lagOrder, 70, claimOrigin);
        assertEquals(70, gapClaim.after().filledAmount());
        assertEquals(70, gapClaim.after().claimedAmount());
        var fillDec = assertInstanceOf(BookMutation.Decrement.class, gapClaim.mutation());
        assertEquals(30, fillDec.amount());
    }

    @Test
    @DisplayName("Cancel.compose produces expected Decrement in both 2-arg and 3-arg forms")
    void cancelComposeHandlesTwoAndThreeArgRefunds() {
        var cancelOrigin = new BazaarDataOrigin.OrderCancelled(4_000L);
        var openBuy = OrderFixtures.buyOrder("TEST_COMP", 10.0, 100, 1_000L);
        var cancel2 = OrderRequest.Cancel.compose(openBuy, cancelOrigin);
        assertEquals(100, assertInstanceOf(BookMutation.Decrement.class, cancel2.mutation()).amount());

        var cancel3 = OrderRequest.Cancel.compose(openBuy, cancelOrigin, OrderRefund.coins(1_000.0));
        assertEquals(100, assertInstanceOf(BookMutation.Decrement.class, cancel3.mutation()).amount());
    }

    @Test
    @DisplayName("Flip.compose handles crossing fills and composeOffScreen clamps slot to MAX_SIDE_CAPACITY")
    void flipComposeHandlesCrossingAndOffScreenSlotClamping() {
        var book = BookFixtures.productWithSides(
                "TEST_COMP",
                List.of(BookFixtures.apiLevel(10.0, 40L, 1, 1_000L)),
                List.of(BookFixtures.apiLevel(8.0, 30L, 1, 1_000L)),
                new BazaarDataOrigin.ApiSnapshot(1_000L));

        assertEquals(30L, OrderRequest.Flip.simulateCrossed(book.getBookView(), PriceInfo.exact(8.0), 50));
        assertEquals(0L, OrderRequest.Flip.simulateCrossed(book.getBookView(), PriceInfo.Unknown.INSTANCE, 50));

        var filledOrder = OrderFixtures.buy("TEST_COMP").price(10.0).amount(100).placedAt(1_000L).filledAt(2_000L).build();
        var flipOrigin = new BazaarDataOrigin.OrderFlipped(5_000L);
        var swap = OrderRequest.Flip.compose(
                filledOrder, 100, PriceInfo.exact(8.0), flipOrigin, book.getBookView(), List.of(), OrderAttribution.Self.INSTANCE);
        assertTrue(swap.buyAfter().isTerminal());
        assertEquals(30, swap.newSell().filledAmount());
        assertInstanceOf(BookMutation.Compound.class, swap.mutation());

        // Flip.composeOffScreen clamps OnScreen slot to OffScreen(MAX_SIDE_CAPACITY)
        var offScreenSwap = OrderRequest.Flip.composeOffScreen(
                filledOrder, PriceInfo.exact(12.0), 0L, flipOrigin, List.of(), OrderAttribution.Self.INSTANCE);
        assertEquals(
                new OrderSlotPosition.OffScreen(OrdersPageGrid.MAX_SIDE_CAPACITY),
                offScreenSwap.newSell().slotPosition());
    }
}
