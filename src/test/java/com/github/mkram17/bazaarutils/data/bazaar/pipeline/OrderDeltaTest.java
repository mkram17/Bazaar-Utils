package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.RequestFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderSlotPosition;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("OrderDelta")
class OrderDeltaTest {
    private static final ProfileKey PROFILE = RequestFixtures.profile("DeltaTest");

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Delta variant contracts and storage operations")
    class DeltaVariantContracts {
        @ParameterizedTest(name = "{0}")
        @MethodSource("variantCases")
        @DisplayName("exposes productId, result order, and mutation presence")
        void variantContractsExposeProductResultAndMutation(VariantCase testCase) {
            assertEquals(testCase.expectedProductId(), testCase.delta().productId());
            assertEquals(testCase.expectedResult(), testCase.delta().result());
            assertEquals(testCase.expectsNoOpMutation(), testCase.delta().mutation() instanceof BookMutation.None);
        }

        @Test
        @DisplayName("toStorageOp persists Place, Update, Evict, and Swap with slot reindexing")
        void storageOpsPersistPlaceUpdateEvictAndSwapWithReindexing() {
            var origin = new BazaarDataOrigin.OrderFlipped(2_000L);
            var existingSell = OrderFixtures.sellOrder("TEST_B", 15.0, 50, 1_000L);
            var newBuy = OrderFixtures.buyOrder("TEST_A", 10.0, 100, 1_500L);

            // Place reindexes buy after sell row (slot 19)
            var placedList = new OrderDelta.Place<>(newBuy, BookMutation.none()).toStorageOp().apply(List.of(existingSell));
            assertEquals(2, placedList.size());
            var reindexedBuy = Order.findById(placedList, newBuy.id()).orElseThrow();
            assertEquals(new OrderSlotPosition.OnScreen(19), reindexedBuy.slotPosition());

            // Update keeps order in list and preserves slot when non-layout fields change
            var partialBuy = reindexedBuy.withConfirmedFill(50, new BazaarDataOrigin.OrderFilled(1_600L));
            var updatedList = OrderDelta.Update.fill(reindexedBuy, partialBuy, BookMutation.none())
                    .toStorageOp()
                    .apply(placedList);
            assertEquals(50, Order.findById(updatedList, newBuy.id()).orElseThrow().filledAmount());

            // Swap claims buy and inserts newSell, reindexing sell into row 1
            var filledBuy = OrderFixtures.buy("TEST_A").price(10.0).amount(100).placedAt(1_000L).filledAt(1_800L).build();
            var claimedBuy = filledBuy.withClaim(100, origin);
            var newSell = OrderFixtures.sellOrder("TEST_A", 12.0, 100, 2_000L);
            var swappedList = new OrderDelta.Swap<>(filledBuy, claimedBuy, newSell, BookMutation.none())
                    .toStorageOp()
                    .apply(List.of(filledBuy));
            assertTrue(Order.findById(swappedList, filledBuy.id()).orElseThrow().isTerminal());
            assertEquals(new OrderSlotPosition.OnScreen(10), Order.findById(swappedList, newSell.id()).orElseThrow().slotPosition());

            // Evict replaces with cancelled terminal order
            var cancelledSell = existingSell.cancelled(new BazaarDataOrigin.OrderCancelled(2_500L));
            var evictedList = new OrderDelta.Evict<>(existingSell, cancelledSell, BookMutation.none())
                    .toStorageOp()
                    .apply(List.of(existingSell));
            assertTrue(Order.findById(evictedList, existingSell.id()).orElseThrow().isTerminal());
        }

        Stream<VariantCase> variantCases() {
            var placed = OrderFixtures.buyOrder("TEST_A", 10.0, 100, 1_000L);
            var placeMut = BookMutation.<BazaarDataOrigin.UserPositionEvent>place(PriceType.INSTASELL, 10.0, 100);
            var placeDelta = new OrderDelta.Place<>(placed, placeMut);

            var partialAfter = placed.withConfirmedFill(40, new BazaarDataOrigin.OrderFilled(2_000L));
            var updateClaimMut = BookMutation.<BazaarDataOrigin.UserPositionEvent>filled(placed.id(), PriceType.INSTASELL, 10.0, 40, false);
            var updateClaimDelta = OrderDelta.Update.claim(placed, partialAfter, updateClaimMut);

            var cancelled = placed.cancelled(new BazaarDataOrigin.OrderCancelled(3_000L));
            var evictDelta = new OrderDelta.Evict<>(placed, cancelled, BookMutation.<BazaarDataOrigin.UserPositionEvent>none());

            var buyFilled = OrderFixtures.buy("TEST_A").price(10.0).amount(100).placedAt(1_000L).filledAt(2_000L).build();
            var buyClaimed = buyFilled.withClaim(100, new BazaarDataOrigin.OrderFlipped(3_000L));
            var newSell = OrderFixtures.sellOrder("TEST_A", 12.0, 100, 3_000L);
            var swapDelta = new OrderDelta.Swap<>(buyFilled, buyClaimed, newSell, BookMutation.<BazaarDataOrigin.UserPositionEvent>none());

            return Stream.of(
                    new VariantCase("Place exposes product, placed order, and mutation", placeDelta, "TEST_A", placed, false),
                    new VariantCase("Update.claim 3-arg carries mutation", updateClaimDelta, "TEST_A", partialAfter, false),
                    new VariantCase("Evict exposes cancelled result and none mutation", evictDelta, "TEST_A", cancelled, true),
                    new VariantCase("Swap exposes newSell result", swapDelta, "TEST_A", newSell, true)
            );
        }

        record VariantCase(
                String label,
                OrderDelta<BazaarDataOrigin.UserPositionEvent> delta,
                String expectedProductId,
                Order expectedResult,
                boolean expectsNoOpMutation
        ) {
            @Override public String toString() { return label; }
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Event emission and post-reindex resolution")
    class EventEmission {
        @Test
        @DisplayName("initialFillEvent covers Set, Partial, and Filled states")
        void initialFillEventCoversSetPartialAndFilledStates() {
            var setOrder = OrderFixtures.buyOrder("TEST_A", 10.0, 100, 1_000L);
            var partialOrder = OrderFixtures.buy("TEST_A").price(10.0).amount(100).partiallyFilled(30, 1_100L).placedAt(1_000L).build();
            var filledOrder = OrderFixtures.buy("TEST_A").price(10.0).amount(100).placedAt(1_000L).filledAt(1_200L).build();

            assertNull(OrderDelta.initialFillEvent(setOrder, PROFILE));

            var partialEvent = assertInstanceOf(UserOrderEvent.PartiallyFilled.class, OrderDelta.initialFillEvent(partialOrder, PROFILE));
            assertEquals(30, partialEvent.getFilledDelta());
            assertEquals(PROFILE, partialEvent.getProfileKey());

            var filledEvent = assertInstanceOf(UserOrderEvent.Filled.class, OrderDelta.initialFillEvent(filledOrder, PROFILE));
            assertEquals(filledOrder, filledEvent.getOrder());
        }

        @Test
        @DisplayName("events() resolves post-reindex state from committedById across Place, Update, Evict, and Swap")
        void deltaEventsResolvePostReindexStateFromCommittedById() {
            var placed = OrderFixtures.buy("TEST_R").price(10.0).amount(100).partiallyFilled(20, 1_000L).placedAt(1_000L).build();
            var reindexedPlaced = placed.reanchored(new OrderSlotPosition.OnScreen(20));
            var placeEvents = new OrderDelta.Place<>(placed, BookMutation.none())
                    .events(Map.of(placed.id(), reindexedPlaced), PROFILE);
            assertEquals(2, placeEvents.size());
            assertEquals(reindexedPlaced, placeEvents.get(0).getOrder());
            assertEquals(reindexedPlaced, placeEvents.get(1).getOrder());

            // Update resolves committed order
            var before = OrderFixtures.buyOrder("TEST_R", 10.0, 100, 1_000L);
            var after = before.withConfirmedFill(50, new BazaarDataOrigin.OrderFilled(1_100L));
            var reindexedAfter = after.reanchored(new OrderSlotPosition.OnScreen(21));
            var updateEvents = OrderDelta.Update.fill(before, after, BookMutation.none())
                    .events(Map.of(after.id(), reindexedAfter), PROFILE);
            assertEquals(1, updateEvents.size());
            assertEquals(reindexedAfter, updateEvents.getFirst().getOrder());

            // Evict with unclaimed fill claimed during cancel emits Claimed + Cancelled
            var filledBefore = OrderFixtures.buy("TEST_R").price(10.0).amount(100).partiallyFilled(40, 1_100L).claimed(10).placedAt(1_000L).build();
            var cancelledAfter = filledBefore.withClaim(30, new BazaarDataOrigin.OrderCancelled(1_200L))
                    .cancelled(new BazaarDataOrigin.OrderCancelled(1_200L));
            var evictEvents = new OrderDelta.Evict<>(filledBefore, cancelledAfter, BookMutation.none())
                    .events(Map.of(), PROFILE);
            assertEquals(2, evictEvents.size());
            assertEquals(30, assertInstanceOf(UserOrderEvent.Claimed.class, evictEvents.get(0)).getClaimedDelta());
            assertInstanceOf(UserOrderEvent.Cancelled.class, evictEvents.get(1));

            // Evict without claim advance emits only Cancelled
            var cleanCancelled = OrderFixtures.buyOrder("TEST_R", 10.0, 100, 1_000L)
                    .cancelled(new BazaarDataOrigin.OrderCancelled(1_200L));
            var cleanEvictEvents = new OrderDelta.Evict<>(OrderFixtures.buyOrder("TEST_R", 10.0, 100, 1_000L), cleanCancelled, BookMutation.none())
                    .events(Map.of(), PROFILE);
            assertEquals(1, cleanEvictEvents.size());
            assertInstanceOf(UserOrderEvent.Cancelled.class, cleanEvictEvents.getFirst());

            // Swap resolves newSell from committedById and includes crossing fill event
            var buyBefore = OrderFixtures.buy("TEST_R").price(10.0).amount(100).placedAt(1_000L).filledAt(1_100L).build();
            var buyAfter = buyBefore.withClaim(100, new BazaarDataOrigin.OrderFlipped(1_200L));
            var newSell = OrderFixtures.sell("TEST_R")
                    .price(12.0)
                    .amount(100)
                    .predictedFill(30)
                    .slot(10)
                    .status(new OrderStatus.Partial(1_200L, 1_200L))
                    .placedAt(1_200L)
                    .build();
            var reindexedSell = newSell.reanchored(new OrderSlotPosition.OnScreen(11));
            var swapEvents = new OrderDelta.Swap<>(buyBefore, buyAfter, newSell, BookMutation.none())
                    .events(Map.of(newSell.id(), reindexedSell), PROFILE);
            assertEquals(2, swapEvents.size());
            var flipped = assertInstanceOf(UserOrderEvent.Flipped.class, swapEvents.get(0));
            assertEquals(reindexedSell, flipped.getNewOrder());
            assertInstanceOf(UserOrderEvent.PartiallyFilled.class, swapEvents.get(1));
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Simultaneous expiry and claim-completing fills")
    class ClaimCompletingFill {
        @Test
        @DisplayName("eventsFor emits Expired, PartiallyFilled, and Claimed on simultaneous transition")
        void eventsForHandlesSimultaneousExpiryFillAndClaim() {
            var base = OrderFixtures.buyOrder("TEST_EXP", 10.0, 100, 1_000L);
            var afterMulti = base
                    .expired(new BazaarDataOrigin.OrderExpired(2_000L))
                    .withConfirmedFill(40, new BazaarDataOrigin.OrderFilled(2_000L))
                    .withClaim(25, new BazaarDataOrigin.OrderClaimed(2_000L));

            var multiEvents = OrderDelta.eventsFor(base, afterMulti, PROFILE);
            assertEquals(3, multiEvents.size());
            assertInstanceOf(UserOrderEvent.Expired.class, multiEvents.get(0));
            var partialEv = assertInstanceOf(UserOrderEvent.PartiallyFilled.class, multiEvents.get(1));
            assertEquals(40, partialEv.getFilledDelta());
            var claimEv = assertInstanceOf(UserOrderEvent.Claimed.class, multiEvents.get(2));
            assertEquals(25, claimEv.getClaimedDelta());
        }

        @Test
        @DisplayName("claim completing a partial fill emits Filled snapshot before Claimed")
        void claimCompletingPartialFillEmitsFilledBeforeClaimed() {
            var preClaim = OrderFixtures.buy("TEST_CLAIM_COMPLETE").price(10.0).amount(100).partiallyFilled(80, 1_500L).claimed(50).placedAt(1_000L).build();
            var postClaim = preClaim
                    .withConfirmedFill(20, new BazaarDataOrigin.OrderClaimed(2_000L))
                    .withClaim(50, new BazaarDataOrigin.OrderClaimed(2_000L));
            assertInstanceOf(OrderStatus.Claimed.class, postClaim.status());

            var newlyCompletedEvents = OrderDelta.eventsFor(preClaim, postClaim, PROFILE);
            assertEquals(2, newlyCompletedEvents.size());
            var filledSnapEv = assertInstanceOf(UserOrderEvent.Filled.class, newlyCompletedEvents.get(0));
            assertInstanceOf(OrderStatus.Filled.class, filledSnapEv.getOrder().status());
            assertEquals(100, filledSnapEv.getOrder().filledAmount());
            assertEquals(50, filledSnapEv.getOrder().claimedAmount());
            assertEquals(preClaim.slotPosition(), filledSnapEv.getOrder().slotPosition());
            var finalClaimEv = assertInstanceOf(UserOrderEvent.Claimed.class, newlyCompletedEvents.get(1));
            assertEquals(50, finalClaimEv.getClaimedDelta());
        }

        @Test
        @DisplayName("claim completing an expired partial order emits Expired(Filled) before Claimed")
        void claimCompletingExpiredPartialEmitsInterruptedFilledBeforeClaimed() {
            var expiredPartial = OrderFixtures.buy("TEST_EXP_COMPLETE").price(10.0).amount(100).fill(80).claimed(50).placedAt(1_000L).expiredAt(1_500L).build();
            var expiredClaimed = expiredPartial
                    .withConfirmedFill(20, new BazaarDataOrigin.OrderClaimed(2_000L))
                    .withClaim(50, new BazaarDataOrigin.OrderClaimed(2_000L));
            var expiredCompletedEvents = OrderDelta.eventsFor(expiredPartial, expiredClaimed, PROFILE);
            assertEquals(2, expiredCompletedEvents.size());
            var expiredFilled = assertInstanceOf(UserOrderEvent.Filled.class, expiredCompletedEvents.get(0));
            var expStatus = assertInstanceOf(OrderStatus.Expired.class, expiredFilled.getOrder().status());
            assertInstanceOf(OrderStatus.Filled.class, expStatus.interrupted());
        }
    }
}
