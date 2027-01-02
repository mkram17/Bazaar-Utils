package com.github.mkram17.bazaarutils.utils.bazaar.market.order;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;

import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.OptionalInt;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("Order lifecycle, matching priority, refunds, occupancy, and attribution")
class OrderLifecycleTest {
    private static final long SEVEN_DAYS_MS = 7L * 24L * 3_600_000L;

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Status transitions and expiry")
    class StatusTransitionsAndExpiry {
        @Test
        @DisplayName("preserves partial first-filled timestamp and freezes confirmed filled timestamp")
        void preservesPartialFirstFilledAtAndFreezesConfirmedFilledTimestamp() {
            Order order = OrderFixtures.buyOrder("MITHRIL", 10.0, 100, 1_000L);
            assertEquals(1_000L + SEVEN_DAYS_MS, order.effectiveExpiresAt());
            assertEquals(5_000L, order.withExpiresAt(5_000L).effectiveExpiresAt());

            Order firstPartial = order.withConfirmedFill(30, new BazaarDataOrigin.OrderFilled(2_000L));
            assertEquals(new OrderStatus.Partial(2_000L, 2_000L), firstPartial.status());

            Order secondPartial = firstPartial.withConfirmedFill(40, new BazaarDataOrigin.OrderFilled(3_000L));
            assertEquals(new OrderStatus.Partial(2_000L, 3_000L), secondPartial.status());

            Order completed = secondPartial.withConfirmedFill(30, new BazaarDataOrigin.OrderFilled(4_000L));
            assertEquals(new OrderStatus.Filled(4_000L), completed.status());
            assertTrue(completed.isFilled() && completed.progress().isConfirmed());

            OrderStatus frozen = completed.status().reconciledWith(
                    completed.progress(), OrderProgress.exact(100, 0), 100, false, 9_000L);
            assertEquals(new OrderStatus.Filled(4_000L), frozen);
        }

        @Test
        @DisplayName("downgrades over-estimated filled status back to partial on lower reconciliation")
        void downgradesOverEstimatedFilledBackToPartialOnLowerReconciliation() {
            Order order = OrderFixtures.buy("MITHRIL").price(10.0).amount(100).partiallyFilled(50, 2_000L).placedAt(1_000L).build();
            Order overEstimated = order.withEstimatedFill(50, new BazaarDataOrigin.ApiSnapshot(3_000L));
            assertEquals(new OrderStatus.Filled(3_000L), overEstimated.status());
            assertFalse(overEstimated.isFilled() && overEstimated.progress().isConfirmed());

            OrderStatus reconciled = overEstimated.status().reconciledWith(
                    overEstimated.progress(), OrderProgress.exact(60, 0), 100, false, 4_000L);
            assertEquals(new OrderStatus.Partial(3_000L, 3_000L), reconciled);
        }

        @Test
        @DisplayName("applies pre-expiry fills on expired order without un-expiring")
        void appliesPreExpiryFillsOnExpiredOrderWithoutUnExpiring() {
            Order partialExpired = OrderFixtures.buy("MITHRIL").price(10.0).amount(100).fill(40).placedAt(1_000L).expiredAt(5_000L).build();
            assertTrue(partialExpired.hasExpired());
            assertFalse(partialExpired.isOpen());
            assertFalse(partialExpired.isCancellable());

            Order updatedPartial = partialExpired.withConfirmedFill(20, new BazaarDataOrigin.OrderFilled(6_000L));
            var expiredAfterPartial = assertInstanceOf(OrderStatus.Expired.class, updatedPartial.status());
            assertEquals(5_000L, expiredAfterPartial.expiredAt());
            assertEquals(new OrderStatus.Partial(5_000L, 6_000L), expiredAfterPartial.interrupted());

            Order claimedPartial = updatedPartial.withClaim(60, new BazaarDataOrigin.OrderClaimed(6_500L));
            assertTrue(claimedPartial.isCancellable());
            assertTrue(claimedPartial.isActionable());

            Order filledWhileExpired = updatedPartial.withConfirmedFill(40, new BazaarDataOrigin.OrderFilled(7_000L));
            assertEquals(new OrderStatus.Expired(5_000L, new OrderStatus.Filled(7_000L)), filledWhileExpired.status());
            assertTrue(filledWhileExpired.isFilled());
        }

        @Test
        @DisplayName("transitions to terminal on full claim and rejects further fills or cancellations")
        void transitionsToTerminalOnFullClaimAndRejectsFurtherMutations() {
            Order filledExpired = OrderFixtures.buy("MITHRIL").price(10.0).amount(100).fill(100).placedAt(1_000L).expiredAt(5_000L).build();
            Order terminal = filledExpired.withClaim(100, new BazaarDataOrigin.OrderClaimed(8_000L));

            assertTrue(terminal.isTerminal());
            assertEquals(OrderSlotPosition.Terminal.INSTANCE, terminal.slotPosition());
            assertThrows(IllegalStateException.class,
                    () -> terminal.withConfirmedFill(1, new BazaarDataOrigin.OrderFilled(9_000L)));
            assertThrows(IllegalStateException.class,
                    () -> terminal.cancelled(new BazaarDataOrigin.OrderCancelled(9_000L)));
        }
    }

    @Nested
    @DisplayName("Matching engine fill priority")
    class MatchingEngineFillPriority {
        @Test
        @DisplayName("prioritizes buy fill order by known price, best bid, filled desc, then FIFO")
        void prioritizesBuyFillOrderByKnownPriceThenBestBidThenFilledThenFifo() {
            Order bestPrice = OrderFixtures.buyOrder("MITHRIL", 12.0, 100, 2L);
            Order tiedHighFill = OrderFixtures.buy("MITHRIL").price(10.0).amount(100).partiallyFilled(80, 5L).placedAt(1L).build();
            Order tiedOlder = OrderFixtures.buy("MITHRIL").price(10.0).amount(100).partiallyFilled(20, 5L).placedAt(0L).build();
            Order tiedNewer = OrderFixtures.buy("MITHRIL").price(10.0).amount(100).partiallyFilled(20, 5L).placedAt(1L).build();
            Order unknownHigherFill = OrderFixtures.withFill(
                    OrderFixtures.buy("MITHRIL").unknownPrice().unknownSlot().amount(100).placedAt(10L).filledAt(10L).build(),
                    UnitCount.exact(50),
                    new OrderStatus.Partial(10L, 10L));
            Order unknownLowerFill = OrderFixtures.withFill(
                    OrderFixtures.buy("MITHRIL").unknownPrice().unknownSlot().amount(100).placedAt(5L).filledAt(5L).build(),
                    UnitCount.exact(10),
                    new OrderStatus.Partial(5L, 5L));

            List<Order> sorted = Stream.of(
                            unknownLowerFill, tiedNewer, bestPrice, tiedOlder, unknownHigherFill, tiedHighFill)
                    .sorted(Order.byFillPriority(PriceType.INSTASELL))
                    .toList();

            assertEquals(
                    List.of(bestPrice.id(), tiedHighFill.id(), tiedOlder.id(), tiedNewer.id(),
                            unknownHigherFill.id(), unknownLowerFill.id()),
                    sorted.stream().map(Order::id).toList());
        }

        @Test
        @DisplayName("sorts sell fill priority by lowest ask, filled desc, FIFO in contrast with display order")
        void sortsSellMatchingPriorityContrastedWithDisplayOrder() {
            Order bestAskHighFill = OrderFixtures.sell("MITHRIL").price(10.0).amount(100).partiallyFilled(80, 5L).placedAt(1L).build();
            Order bestAskOlder = OrderFixtures.sell("MITHRIL").price(10.0).amount(100).partiallyFilled(20, 5L).placedAt(0L).build();
            Order bestAskNewer = OrderFixtures.sell("MITHRIL").price(10.0).amount(100).partiallyFilled(20, 5L).placedAt(1L).build();
            Order higherAsk = OrderFixtures.sellOrder("MITHRIL", 12.0, 100, 0L);

            List<Order> fillSorted = Stream.of(higherAsk, bestAskNewer, bestAskOlder, bestAskHighFill)
                    .sorted(Order.byFillPriority(PriceType.INSTABUY))
                    .toList();

            assertEquals(
                    List.of(bestAskHighFill.id(), bestAskOlder.id(), bestAskNewer.id(), higherAsk.id()),
                    fillSorted.stream().map(Order::id).toList());

            Order expensiveEarlierSell = OrderFixtures.sellOrder("MITHRIL", 12.0, 100, 0L);
            Order cheaperLaterSell = OrderFixtures.sellOrder("MITHRIL", 10.0, 100, 1L);
            assertTrue(Order.byFillPriority(PriceType.INSTABUY).compare(cheaperLaterSell, expensiveEarlierSell) < 0);
            assertTrue(OrdersPageGrid.BY_DISPLAY_ORDER.compare(expensiveEarlierSell, cheaperLaterSell) < 0);
        }
    }

    @Nested
    @DisplayName("Order refund unit solving")
    class OrderRefundSolving {
        @ParameterizedTest(name = "{0} refundItems={1} -> expected={2}")
        @CsvSource(delimiter = '|', nullValues = {"<empty>"}, value = {
                "SELL | 24 | 24",
                "SELL | 0  | <empty>",
                "SELL | 65 | <empty>",
                "BUY  | 24 | <empty>"
        })
        @DisplayName("resolves item refunds within original amount for sell orders only")
        void resolvesItemRefundsWithinOriginalAmountForSellOrdersOnly(
                TransactionType.Side side, int refundItems, @Nullable Integer expectedUnits
        ) {
            Order order = side == TransactionType.Side.SELL
                    ? OrderFixtures.sellOrder("MITHRIL", 10.0, 64, 1L)
                    : OrderFixtures.buyOrder("MITHRIL", 10.0, 64, 1L);
            OptionalInt expected = expectedUnits == null ? OptionalInt.empty() : OptionalInt.of(expectedUnits);
            assertEquals(expected, OrderRefund.items(refundItems).unitsFor(order));
        }

        @Test
        @DisplayName("resolves coin refunds uniquely for exact and folded buy-order prices")
        void resolvesCoinRefundsForExactAndFoldedBuyOrders() {
            Order exactBuy = OrderFixtures.buyOrder("MITHRIL", 12.5, 100, 1L);
            Order foldedBuy = OrderFixtures.buyOrder("MITHRIL", 1_000.0, 100, 1L);

            assertEquals(OptionalInt.of(40), OrderRefund.coins(500.0).unitsFor(exactBuy));
            assertEquals(OptionalInt.of(50), OrderRefund.coins(50_000.0).unitsFor(foldedBuy));
        }

        @Test
        @DisplayName("rejects coin refunds for sell orders, zero coins, unknown prices, or ambiguous bands")
        void rejectsCoinRefundsForWrongSideUnknownOrAmbiguousBands() {
            Order exactBuy = OrderFixtures.buyOrder("MITHRIL", 12.5, 100, 1L);
            Order sell = OrderFixtures.sellOrder("MITHRIL", 12.5, 100, 1L);
            Order ambiguousBuy = OrderFixtures.withPrice(exactBuy, new PriceInfo.Implied(10.0, 1, 9.5, 10.5));
            Order unknownPrice = OrderFixtures.buy("MITHRIL").unknownPrice().unknownSlot().amount(100).placedAt(1L).filledAt(1L).build();
            Order zeroPrice = OrderFixtures.buyOrder("MITHRIL", 0.0, 100, 1L);

            assertEquals(OptionalInt.empty(), OrderRefund.coins(500.0).unitsFor(sell));
            assertEquals(OptionalInt.empty(), OrderRefund.coins(0.0).unitsFor(exactBuy));
            assertEquals(OptionalInt.empty(), OrderRefund.coins(200.0).unitsFor(ambiguousBuy));
            assertEquals(OptionalInt.empty(), OrderRefund.coins(500.0).unitsFor(unknownPrice));
            assertEquals(OptionalInt.empty(), OrderRefund.coins(500.0).unitsFor(zeroPrice));
        }
    }

    @Nested
    @DisplayName("Quantities, open occupancy, and actionability")
    class OccupancyAndActionability {
        @Test
        @DisplayName("computes unfilled and unclaimed bounds on truncated partial orders")
        void computesUnfilledAndUnclaimedIntervalsOnTruncatedPartialOrder() {
            Order openPartial = OrderFixtures.withFill(
                    OrderFixtures.buyOrder("MITHRIL", 10.0, 2_000, 1L),
                    UnitCount.fromItemWire(1_400, "1.4k"),
                    new OrderStatus.Partial(1L, 2L));
            assertEquals(600, openPartial.unfilled().amount());
            assertEquals(501, openPartial.unfilled().min());
            assertEquals(650, openPartial.unfilled().max());

            Order withClaimed = OrderFixtures.withClaimed(openPartial, UnitCount.exact(400));
            assertEquals(1_000, withClaimed.progress().confirmedUnclaimed().amount());
            assertEquals(950, withClaimed.progress().confirmedUnclaimed().min());
            assertEquals(1_099, withClaimed.progress().confirmedUnclaimed().max());
        }

        @Test
        @DisplayName("aggregates open occupancy only for matching product, side, and exact price")
        void aggregatesOpenOccupancyAtExactPrice() {
            Order openTruncated = OrderFixtures.withFill(
                    OrderFixtures.buyOrder("MITHRIL", 10.0, 2_000, 1L),
                    UnitCount.fromItemWire(1_400, "1.4k"),
                    new OrderStatus.Partial(1L, 2L));
            Order otherOpenSamePrice = OrderFixtures.buyOrder("MITHRIL", 10.0, 200, 3L);
            Order filledSamePrice = OrderFixtures.buy("MITHRIL").price(10.0).amount(500).placedAt(4L).filledAt(5L).build();
            Order expiredSamePrice = OrderFixtures.buy("MITHRIL").price(10.0).amount(500).fill(100).placedAt(6L).expiredAt(7L).build();
            Order otherPrice = OrderFixtures.buyOrder("MITHRIL", 10.1, 300, 8L);
            Order otherSide = OrderFixtures.sellOrder("MITHRIL", 10.0, 400, 9L);

            PriceLevel.Occupancy occ = Order.openOccupancyAt(
                    List.of(openTruncated, otherOpenSamePrice, filledSamePrice, expiredSamePrice, otherPrice, otherSide),
                    "MITHRIL",
                    TransactionType.Side.BUY,
                    10.0);
            assertEquals(701L, occ.minVolume());
            assertEquals(800L, occ.totalVolume());
            assertEquals(850L, occ.maxVolume());
            assertEquals(2, occ.orderCount());
        }

        @Test
        @DisplayName("keeps off-screen filled buy flippable and actionable while not claimable")
        void keepsOffScreenFilledBuyFlippableAndActionableWhileNotClaimable() {
            Order offScreenFilledBuy = OrderFixtures.withSlot(
                    OrderFixtures.buy("MITHRIL").price(10.0).amount(64).placedAt(1L).filledAt(2L).build(),
                    new OrderSlotPosition.OffScreen(21));

            assertFalse(offScreenFilledBuy.isVisible());
            assertTrue(offScreenFilledBuy.isFlippable());
            assertFalse(offScreenFilledBuy.isClaimable());
            assertTrue(offScreenFilledBuy.canOpenOptions());
            assertTrue(offScreenFilledBuy.isActionable());
        }
    }

    @Nested
    @DisplayName("Co-op attribution model")
    class CoopAttributionModel {
        @Test
        @DisplayName("models Self, SelfInCoop, and CoopPeer without an unknown-context variant")
        void modelsSelfSelfInCoopAndCoopPeerWithoutUnknownVariant() {
            assertSame(OrderAttribution.Self.INSTANCE, OrderAttribution.self(false));
            assertSame(OrderAttribution.SelfInCoop.INSTANCE, OrderAttribution.self(true));

            assertFalse(OrderAttribution.Self.INSTANCE.isCoopContext());
            assertFalse(OrderAttribution.Self.INSTANCE.isConfirmedPeer());
            assertTrue(OrderAttribution.SelfInCoop.INSTANCE.isCoopContext());
            assertFalse(OrderAttribution.SelfInCoop.INSTANCE.isConfirmedPeer());

            assertTrue(OrderAttribution.CoopPeer.UNKNOWN.username().isEmpty());
            assertTrue(OrderAttribution.CoopPeer.UNKNOWN.isCoopContext());
            assertTrue(OrderAttribution.CoopPeer.UNKNOWN.isConfirmedPeer());
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("byLineCases")
        @DisplayName("resolves Placed-by lore lines into Self, SelfInCoop, or CoopPeer")
        void resolvesByLines(ByLineCase testCase) {
            assertEquals(testCase.expected(), OrderAttribution.fromByLine(testCase.byLine(), testCase.selfName(), testCase.isCoop()));
        }

        @Test
        @DisplayName("rejects blank peer usernames and preserves non-blank usernames")
        void rejectsBlankCoopPeerNames() {
            assertEquals("Alice", OrderAttribution.CoopPeer.of("Alice").username().orElseThrow());
            assertThrows(IllegalArgumentException.class, () -> OrderAttribution.CoopPeer.of("  "));
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("compatibilityCases")
        @DisplayName("checks attribution compatibility symmetrically")
        void checksAttributionCompatibility(CompatibilityCase testCase) {
            assertEquals(testCase.expectedCompatible(), testCase.left().compatibleWith(testCase.right()));
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("reconciliationCases")
        @DisplayName("reconciles compatible attributions monotonically toward more specific context")
        void reconcilesAttributionMonotonically(ReconciliationCase testCase) {
            assertEquals(testCase.expected(), testCase.left().reconciledWith(testCase.right()));
        }

        static Stream<ByLineCase> byLineCases() {
            return Stream.of(
                    new ByLineCase("case-insensitive self match -> SelfInCoop", "bob", "Bob", false, OrderAttribution.SelfInCoop.INSTANCE),
                    new ByLineCase("distinct username -> CoopPeer", "Alice", "Bob", false, OrderAttribution.CoopPeer.of("Alice")),
                    new ByLineCase("null line outside co-op -> Self", null, "Bob", false, OrderAttribution.Self.INSTANCE),
                    new ByLineCase("blank line in co-op -> SelfInCoop", "  ", "Bob", true, OrderAttribution.SelfInCoop.INSTANCE));
        }

        static Stream<CompatibilityCase> compatibilityCases() {
            OrderAttribution self = OrderAttribution.Self.INSTANCE;
            OrderAttribution selfInCoop = OrderAttribution.SelfInCoop.INSTANCE;
            OrderAttribution unknownPeer = OrderAttribution.CoopPeer.UNKNOWN;
            OrderAttribution alice = OrderAttribution.CoopPeer.of("Alice");
            OrderAttribution aliceLower = OrderAttribution.CoopPeer.of("alice");
            OrderAttribution charlie = OrderAttribution.CoopPeer.of("Charlie");

            return Stream.of(
                    new CompatibilityCase("Self <-> SelfInCoop", self, selfInCoop, true),
                    new CompatibilityCase("SelfInCoop <-> Self", selfInCoop, self, true),
                    new CompatibilityCase("UnknownPeer <-> Alice", unknownPeer, alice, true),
                    new CompatibilityCase("Alice <-> UnknownPeer", alice, unknownPeer, true),
                    new CompatibilityCase("Alice <-> alice", alice, aliceLower, true),
                    new CompatibilityCase("Alice <-> Charlie", alice, charlie, false),
                    new CompatibilityCase("Self <-> UnknownPeer", self, unknownPeer, false),
                    new CompatibilityCase("SelfInCoop <-> Alice", selfInCoop, alice, false));
        }

        static Stream<ReconciliationCase> reconciliationCases() {
            OrderAttribution self = OrderAttribution.Self.INSTANCE;
            OrderAttribution selfInCoop = OrderAttribution.SelfInCoop.INSTANCE;
            OrderAttribution unknownPeer = OrderAttribution.CoopPeer.UNKNOWN;
            OrderAttribution alice = OrderAttribution.CoopPeer.of("Alice");

            return Stream.of(
                    new ReconciliationCase("Self + SelfInCoop -> SelfInCoop", self, selfInCoop, selfInCoop),
                    new ReconciliationCase("SelfInCoop + Self -> SelfInCoop", selfInCoop, self, selfInCoop),
                    new ReconciliationCase("UnknownPeer + Alice -> Alice", unknownPeer, alice, alice),
                    new ReconciliationCase("Alice + UnknownPeer -> Alice", alice, unknownPeer, alice));
        }

        record ByLineCase(String label, @Nullable String byLine, String selfName, boolean isCoop, OrderAttribution expected) {
            @Override public String toString() { return label; }
        }

        record CompatibilityCase(String label, OrderAttribution left, OrderAttribution right, boolean expectedCompatible) {
            @Override public String toString() { return label; }
        }

        record ReconciliationCase(String label, OrderAttribution left, OrderAttribution right, OrderAttribution expected) {
            @Override public String toString() { return label; }
        }
    }
}
