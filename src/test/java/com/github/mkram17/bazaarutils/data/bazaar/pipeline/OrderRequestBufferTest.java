package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.RequestFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.OrdersPageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderRefund;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderSlotPosition;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.UnitCount;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("OrderRequestBuffer")
class OrderRequestBufferTest {
    private static final ProfileKey PROFILE = RequestFixtures.profile("BufferTest");

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("OMS rejection separation and matchers")
    class OmsRejectionSeparation {
        @ParameterizedTest(name = "{0}")
        @MethodSource("rejectionSeparationCases")
        @DisplayName("separates rejected and valid requests across submit, resolve, and abort")
        void omsRejectionSeparationAcrossAllFourRequestTypes(SeparationCase testCase) {
            var validRequest = testCase.validRequest();
            var rejectedRequest = testCase.rejectedRequest();
            var matcherCheck = testCase.matcherCheck();
            assertFalse(validRequest.expectsRejection());
            assertTrue(rejectedRequest.expectsRejection());
            assertTrue(matcherCheck.test(validRequest));
            assertFalse(matcherCheck.test(rejectedRequest));
            assertFalse(validRequest.sameSubject(rejectedRequest));
            assertFalse(rejectedRequest.sameSubject(validRequest));

            var clock = new AtomicLong(1_000L);
            var buffer = new OrderRequestBuffer(clock::get);

            // Both rejected and valid siblings enqueue without deduplicating against each other
            assertTrue(buffer.submit(PROFILE, rejectedRequest));
            assertTrue(buffer.submit(PROFILE, validRequest));
            assertEquals(2, buffer.pending(PROFILE).size());

            // resolve skips expectsRejection() == true and returns the valid request
            var caller = new BazaarDataOrigin.OrderPlaced(1_050L);
            @SuppressWarnings("unchecked")
            Class<OrderRequest<?>> reqClass = (Class<OrderRequest<?>>) validRequest.getClass();
            var lookup = buffer.resolve(PROFILE, reqClass, matcherCheck, caller, SourceA.class);
            var pending = assertInstanceOf(OrderRequestBuffer.Lookup.Pending.class, lookup);
            assertEquals(validRequest, pending.request());

            // abort prefers expectsRejection() == true even when a valid request was submitted right after it
            var aborted = buffer.abort(PROFILE, "oms rejected").orElseThrow();
            assertEquals(rejectedRequest, aborted);
            assertEquals(List.of(validRequest), buffer.pending(PROFILE));
        }

        @Test
        @DisplayName("positive matchers honor truncation intervals and ClaimDestination equality")
        void positiveRequestMatchersHonorTruncationIntervalsAndDestinationEquality() {
            var truncSell = OrderFixtures.withFill(
                    OrderFixtures.sellOrder("MITHRIL", 10.0, 2_000, 100L),
                    UnitCount.fromItemWire(1_400, "1.4k"),
                    new OrderStatus.Partial(100L, 100L));
            var cancelReq = RequestFixtures.cancelReq(truncSell, 500L);
            assertTrue(cancelReq.matches("MITHRIL", TransactionType.SELL_OFFER, OrderRefund.items(553)));
            assertFalse(cancelReq.matches("MITHRIL", TransactionType.SELL_OFFER, OrderRefund.items(700)));

            var buy = OrderFixtures.buyOrder("MITHRIL", 10.0, 1_500, 100L);
            var buyCancel = RequestFixtures.cancelReq(buy, 500L);
            assertTrue(buyCancel.matches("MITHRIL", TransactionType.BUY_ORDER, OrderRefund.coins(15_000.0)));
            assertFalse(buyCancel.matches("MITHRIL", TransactionType.BUY_ORDER, OrderRefund.coins(14_000.0)));

            var filledBuy = OrderFixtures.withFill(
                    OrderFixtures.buyOrder("MITHRIL", 10.0, 2_000, 100L),
                    UnitCount.fromItemWire(1_400, "1.4k"),
                    new OrderStatus.Partial(100L, 100L));
            var flipReq = RequestFixtures.flip(filledBuy).price(12.0).at(500L).build();
            assertTrue(flipReq.matches("MITHRIL", 1_447));
            assertFalse(flipReq.matches("MITHRIL", 1_600));

            // Claim.sameSubject deduplicates by target order ID regardless of destination
            var invClaim = RequestFixtures.claim(filledBuy).projected(100).destination(OrderRequest.ClaimDestination.INVENTORY).at(500L).build();
            var sacksClaim = RequestFixtures.claim(filledBuy).projected(100).destination(OrderRequest.ClaimDestination.SACKS).at(500L).build();
            var otherBuy = OrderFixtures.buyOrder("MITHRIL", 10.0, 2_000, 100L);
            var otherClaim = RequestFixtures.claim(otherBuy).projected(100).destination(OrderRequest.ClaimDestination.INVENTORY).at(500L).build();
            assertTrue(invClaim.sameSubject(sacksClaim));
            assertFalse(invClaim.sameSubject(otherClaim));
        }

        Stream<SeparationCase> rejectionSeparationCases() {
            var filledBuy = OrderFixtures.buy("MITHRIL").price(10.0).amount(100).placedAt(100L).filledAt(200L).build();
            var openSell = OrderFixtures.sellOrder("MITHRIL", 12.0, 100, 100L);

            var validPlace = RequestFixtures.place("MITHRIL").name("Mithril").buy().price(10.0).volume(100).at(1_000L).build();
            var rejectedPlace = RequestFixtures.placeReq(
                    new TransactionConfirmationParser.ParsedConfirmation.Rejected(
                            new TransactionConfirmationParser.RawOrderDraft("Mithril", "MITHRIL", TransactionType.Side.BUY, -5.0, 100),
                            TransactionConfirmationParser.PlacementRejection.INVALID_PRICE),
                    1_000L);

            var validFlip = RequestFixtures.flip(filledBuy).price(15.0).at(1_000L).build();
            var rejectedFlip = RequestFixtures.flip(filledBuy).price(new TransactionConfirmationParser.ParsedFlipPrice.Malformed("10.15")).at(1_000L).build();

            var validClaim = RequestFixtures.claim(filledBuy).projected(100).at(1_000L).build();
            var rejectedClaim = RequestFixtures.claim(filledBuy).projected(100).destination(OrderRequest.ClaimDestination.INVENTORY).hint(OrderRequest.ClaimHint.NO_INVENTORY_SPACE).at(1_000L).build();

            var validCancel = RequestFixtures.cancelReq(openSell, 1_000L);
            var rejectedCancel = RequestFixtures.cancel(openSell).hint(OrderRequest.CancelHint.UNCLAIMED_GOODS).at(1_000L).build();

            Predicate<OrderRequest<?>> placeMatcher =
                    request -> ((OrderRequest.Place) request).matches("MITHRIL", TransactionType.BUY_ORDER, 100);
            Predicate<OrderRequest<?>> flipMatcher =
                    request -> ((OrderRequest.Flip) request).matches("MITHRIL", 100);
            Predicate<OrderRequest<?>> claimMatcher =
                    request -> ((OrderRequest.Claim) request).matches("MITHRIL", TransactionType.BUY_ORDER, PriceInfo.exact(10.0), 100);
            Predicate<OrderRequest<?>> cancelMatcher =
                    request -> ((OrderRequest.Cancel) request).matches("MITHRIL", TransactionType.SELL_OFFER, OrderRefund.items(100));

            return Stream.of(
                    new SeparationCase("Place(Rejected) with negative price never matches and separates from valid Place",
                            validPlace, rejectedPlace, placeMatcher),
                    new SeparationCase("Flip(Malformed) never matches and separates from valid Flip",
                            validFlip, rejectedFlip, flipMatcher),
                    new SeparationCase("Claim(NO_INVENTORY_SPACE) never matches and separates from valid Claim",
                            validClaim, rejectedClaim, claimMatcher),
                    new SeparationCase("Cancel(UNCLAIMED_GOODS) never matches and separates from valid Cancel",
                            validCancel, rejectedCancel, cancelMatcher)
            );
        }

        record SeparationCase(
                String label,
                OrderRequest<?> validRequest,
                OrderRequest<?> rejectedRequest,
                Predicate<OrderRequest<?>> matcherCheck
        ) {
            @Override public String toString() { return label; }
        }
    }

    @Nested
    @DisplayName("Debounce, TTL, and capacity eviction")
    class DebounceTtlAndEviction {
        @Test
        @DisplayName("deduplicates identical requests inside the 500ms debounce window")
        void placeRequestsDebounceWithin500Ms() {
            var clock = new AtomicLong(1_000L);
            var buffer = new OrderRequestBuffer(clock::get);

            var p1 = RequestFixtures.place("MITHRIL").name("Mithril").buy().price(10.0).volume(100).at(1_000L).build();
            var p2At499 = RequestFixtures.place("MITHRIL").name("Mithril").buy().price(10.0).volume(100).at(1_499L).build();
            var p3At500 = RequestFixtures.place("MITHRIL").name("Mithril").buy().price(10.0).volume(100).at(1_500L).build();
            assertTrue(buffer.submit(PROFILE, p1));
            assertFalse(buffer.submit(PROFILE, p2At499));
            clock.set(1_500L);
            assertTrue(buffer.submit(PROFILE, p3At500));
        }

        @Test
        @DisplayName("expires pending requests after 6,000ms TTL and records Expired outcome")
        void pendingRequestsExpireAfter6000MsTtl() {
            var clock = new AtomicLong(1_000L);
            var buffer = new OrderRequestBuffer(clock::get);

            var p1 = RequestFixtures.place("MITHRIL").name("Mithril").buy().price(10.0).volume(100).at(1_000L).build();
            clock.set(1_500L);
            var p2 = RequestFixtures.place("MITHRIL").name("Mithril").buy().price(10.0).volume(100).at(1_500L).build();
            clock.set(1_000L);
            assertTrue(buffer.submit(PROFILE, p1));
            clock.set(1_500L);
            assertTrue(buffer.submit(PROFILE, p2));

            // 6,000ms pending TTL: alive at +6,000L, expired at +6,001L with finishedAtMs == submittedAt + 6,000L
            clock.set(7_000L);
            assertEquals(2, buffer.pending(PROFILE).size());
            clock.set(7_001L);
            assertEquals(1, buffer.pending(PROFILE).size());
            var expiredOutcome = buffer.outcomes().getFirst();
            assertEquals(p1, expiredOutcome.request());
            assertEquals(1_000L, expiredOutcome.submittedAtMs());
            assertEquals(7_000L, expiredOutcome.finishedAtMs());
            assertEquals(new OrderRequestBuffer.OutcomeKind.Expired(6_000L), expiredOutcome.kind());
        }

        @Test
        @DisplayName("evicts oldest pending entry at 64-entry capacity with Discarded outcome")
        void fifoQueueEvictsOldestAt64EntryCapacity() {
            var clock = new AtomicLong(10_000L);
            var buffer = new OrderRequestBuffer(clock::get);

            List<OrderRequest.Place> batch = new ArrayList<>();
            for (int index = 0; index < 65; index++) {
                var request = RequestFixtures.place("MITHRIL").name("Mithril").buy().price(10.0 + index * 0.1).volume(100).at(10_000L).build();
                batch.add(request);
                assertTrue(buffer.submit(PROFILE, request));
            }
            assertEquals(64, buffer.pending(PROFILE).size());
            assertEquals(batch.get(1), buffer.pending(PROFILE).getFirst());
            var discardOutcome = buffer.outcomes().getFirst();
            assertEquals(batch.getFirst(), discardOutcome.request());
            assertInstanceOf(OrderRequestBuffer.OutcomeKind.Discarded.class, discardOutcome.kind());
        }

        @Test
        @DisplayName("retains tombstones for 3,000ms TTL and prunes at +3,001ms")
        void tombstonesExpireAfter3000MsTtl() {
            var clock = new AtomicLong(20_000L);
            var buffer = new OrderRequestBuffer(clock::get);

            var request = RequestFixtures.place("MITHRIL").name("Mithril").buy().price(10.0).volume(100).at(20_000L).build();
            assertTrue(buffer.submit(PROFILE, request));
            clock.set(20_100L);
            buffer.reconcile(PROFILE, request.id(), new BazaarDataOrigin.OrderPlaced(20_100L), SourceA.class);

            clock.set(23_100L); // age = 3,000ms -> still live
            var tombstones = buffer.tombstones(PROFILE);
            assertEquals(1, tombstones.size());
            assertEquals(
                    new OrderRequestBuffer.Tombstone(request, new BazaarDataOrigin.OrderPlaced(20_100L), SourceA.class, 20_100L),
                    tombstones.getFirst());
            clock.set(23_101L); // age = 3,001ms -> pruned
            assertTrue(buffer.tombstones(PROFILE).isEmpty());
        }
    }

    @Nested
    @DisplayName("Class-based tombstones")
    class ClassBasedTombstones {
        @Test
        @DisplayName("excludes same source, allows single consumption by sibling source, and records latency")
        void tombstoneExcludesSameSourceAndIsConsumedOnceByDifferentSource() {
            var clock = new AtomicLong(5_000L);
            var buffer = new OrderRequestBuffer(clock::get);

            var req = RequestFixtures.place("FIG_LOG").name("Fig Log").buy().price(5.0).volume(200).at(5_000L).build();
            assertTrue(buffer.submit(PROFILE, req));

            var originA = new BazaarDataOrigin.OrderPlaced(5_100L);
            clock.set(5_100L);
            buffer.reconcile(PROFILE, req.id(), originA, SourceA.class);

            // Same source ignores its own tombstone
            assertInstanceOf(
                    OrderRequestBuffer.Lookup.None.class,
                    buffer.resolve(PROFILE, OrderRequest.Place.class, request -> true, originA, SourceA.class));

            // Different source consumes tombstone once and records sibling latency
            clock.set(5_250L);
            var originB = new BazaarDataOrigin.OrdersScreen(5_250L, "scr");
            var hit = buffer.resolve(PROFILE, OrderRequest.Place.class, request -> true, originB, SourceB.class);
            var rec = assertInstanceOf(OrderRequestBuffer.Lookup.Reconciled.class, hit);
            assertEquals(req, rec.request());
            assertEquals(originA, rec.by());
            assertEquals(SourceA.class, rec.source());

            // Single-consumption: second resolve returns None
            assertInstanceOf(
                    OrderRequestBuffer.Lookup.None.class,
                    buffer.resolve(PROFILE, OrderRequest.Place.class, request -> true, originB, SourceB.class));

            var outcomes = buffer.outcomes();
            var recOutcome = assertInstanceOf(OrderRequestBuffer.OutcomeKind.Reconciled.class, outcomes.getFirst().kind());
            assertEquals("SourceA", recOutcome.winnerSource());
            assertEquals("SourceB(scr)", recOutcome.siblingSource());
            assertEquals(150L, recOutcome.siblingDeltaMs());
        }
    }

    @Nested
    @DisplayName("Snapshot clear and abort")
    class SnapshotClearAndAbort {
        @Test
        @DisplayName("clear() returns live pending and tombstone counts and wipes recent outcomes")
        void clearReportsLivePendingAndTombstoneCountsAndClearsOutcomes() {
            var clock = new AtomicLong(5_000L);
            var buffer = new OrderRequestBuffer(clock::get);

            var originA = new BazaarDataOrigin.OrderPlaced(5_100L);
            var req1 = RequestFixtures.place("FIG_LOG").name("Fig Log").buy().price(6.0).volume(100).at(5_000L).build();
            var req2 = RequestFixtures.place("FIG_LOG").name("Fig Log").buy().price(7.0).volume(100).at(5_000L).build();
            buffer.submit(PROFILE, req1);
            buffer.submit(PROFILE, req2);
            clock.set(5_100L);
            buffer.reconcile(PROFILE, req1.id(), originA, SourceA.class);

            var counts = buffer.clear();
            assertEquals(new OrderRequestBuffer.ClearCounts(1, 1), counts);
            assertTrue(buffer.pending(PROFILE).isEmpty());
            assertTrue(buffer.tombstones(PROFILE).isEmpty());
            assertTrue(buffer.outcomes().isEmpty());
        }
    }

    @Nested
    @DisplayName("Delta composition")
    class DeltaComposition {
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
                    placeOrigin, book, List.of(), OrderAttribution.Self.INSTANCE);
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

            assertEquals(30L, OrderRequest.Flip.simulateCrossed(book, PriceInfo.exact(8.0), 50));
            assertEquals(0L, OrderRequest.Flip.simulateCrossed(book, PriceInfo.Unknown.INSTANCE, 50));

            var filledOrder = OrderFixtures.buy("TEST_COMP").price(10.0).amount(100).placedAt(1_000L).filledAt(2_000L).build();
            var flipOrigin = new BazaarDataOrigin.OrderFlipped(5_000L);
            var swap = OrderRequest.Flip.compose(
                    filledOrder, 100, PriceInfo.exact(8.0), flipOrigin, book, List.of(), OrderAttribution.Self.INSTANCE);
            assertTrue(swap.buyAfter().isTerminal());
            assertEquals(30, swap.newSell().filledAmount());
            assertInstanceOf(BookMutation.Compound.class, swap.mutation());

            // Flip.composeOffScreen clamps OnScreen slot to OffScreen(MAX_SIDE_CAPACITY)
            var offScreenSwap = OrderRequest.Flip.composeOffScreen(
                    filledOrder, PriceInfo.exact(12.0), 0L, flipOrigin, List.of(), OrderAttribution.Self.INSTANCE);
            assertEquals(
                    new OrderSlotPosition.OffScreen(OrdersPageLayout.MAX_SIDE_CAPACITY),
                    offScreenSwap.newSell().slotPosition());
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private static final class SourceA {}

    private static final class SourceB {}
}
