package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderRefund;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderSlotPosition;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.UnitCount;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("OrderMatcher")
class OrderMatcherTest {
    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Fill matching")
    class FillMatching {
        @ParameterizedTest(name = "{0}")
        @MethodSource("fillCases")
        @DisplayName("applies priority, FIFO tiebreak, and attribution rules")
        void matchFillAppliesPriorityAndAttributionRules(FillCase testCase) {
            var result = OrderMatcher.matchFill(
                    testCase.storage(), testCase.productId(), testCase.tx(), testCase.volume(), testCase.attribution());
            if (testCase.expectedOrderId() == null) {
                assertTrue(result.isEmpty());
            } else {
                var match = result.orElseThrow();
                assertEquals(testCase.expectedOrderId(), match.order().id());
                assertEquals(testCase.expectedCount(), match.candidateCount());
                assertEquals(testCase.expectedCount() > 1, match.isAmbiguous());
            }
        }

        Stream<FillCase> fillCases() {
            var unknownPriceBuy = OrderFixtures.buy("MITHRIL")
                    .unknownPrice()
                    .amount(100)
                    .slot(OrderSlotPosition.Unknown.INSTANCE)
                    .placedAt(100L)
                    .build();
            var lowBuy = OrderFixtures.buyOrder("MITHRIL", 10.0, 100, 100L);
            var highFreshBuy = OrderFixtures.buyOrder("MITHRIL", 12.0, 100, 300L);
            var highOlderBuy = OrderFixtures.buyOrder("MITHRIL", 12.0, 100, 200L);
            var highPartialBuy = OrderFixtures.buy("MITHRIL").price(12.0).amount(100).partiallyFilled(40, 500L).placedAt(500L).build();
            var expiredSameSize = OrderFixtures.buy("MITHRIL").price(15.0).amount(100).placedAt(50L).expiredAt(90L).build();
            var selfInCoop = OrderFixtures.withAttribution(
                    OrderFixtures.buyOrder("MITHRIL", 12.0, 100, 150L),
                    OrderAttribution.SelfInCoop.INSTANCE);
            var coopUnknown = OrderFixtures.buy("MITHRIL").price(12.0).amount(100).placedAt(100L).unknownCoopPeer().build();
            var coopAlice = OrderFixtures.buy("MITHRIL").price(12.0).amount(100).placedAt(200L).coopPeer("Alice").build();
            var coopBob = OrderFixtures.buy("MITHRIL").price(12.0).amount(100).placedAt(100L).coopPeer("Bob").build();

            var lowAsk = OrderFixtures.sellOrder("MITHRIL", 20.0, 100, 300L);
            var highAsk = OrderFixtures.sellOrder("MITHRIL", 25.0, 100, 100L);

            return Stream.of(
                    FillCase.matched(
                            "BUY priority picks known price over unknown, highest bid, partial progress before FIFO",
                            List.of(unknownPriceBuy, lowBuy, highFreshBuy, highOlderBuy, highPartialBuy, expiredSameSize),
                            "MITHRIL", TransactionType.BUY_ORDER, 100, OrderAttribution.Self.INSTANCE,
                            highPartialBuy.id(), 5),
                    FillCase.matched(
                            "BUY FIFO tiebreaks identical price and fill progress by oldest placedAt",
                            List.of(highFreshBuy, highOlderBuy),
                            "MITHRIL", TransactionType.BUY_ORDER, 100, OrderAttribution.Self.INSTANCE,
                            highOlderBuy.id(), 2),
                    FillCase.matched(
                            "SELL priority picks lowest ask",
                            List.of(highAsk, lowAsk),
                            "MITHRIL", TransactionType.SELL_OFFER, 100, OrderAttribution.Self.INSTANCE,
                            lowAsk.id(), 2),
                    FillCase.matched(
                            "Self fill never matches CoopPeer and matches SelfInCoop",
                            List.of(coopUnknown, coopAlice, selfInCoop),
                            "MITHRIL", TransactionType.BUY_ORDER, 100, OrderAttribution.Self.INSTANCE,
                            selfInCoop.id(), 1),
                    FillCase.matched(
                            "CoopPeer.UNKNOWN never matches Self or SelfInCoop and matches CoopPeer",
                            List.of(lowBuy, selfInCoop, coopAlice),
                            "MITHRIL", TransactionType.BUY_ORDER, 100, OrderAttribution.CoopPeer.UNKNOWN,
                            coopAlice.id(), 1),
                    FillCase.matched(
                            "Named CoopPeer matches case-insensitively and excludes other named peers",
                            List.of(coopBob, coopAlice),
                            "MITHRIL", TransactionType.BUY_ORDER, 100, OrderAttribution.CoopPeer.of("alice"),
                            coopAlice.id(), 1),
                    FillCase.matched(
                            "Unknown-price open order matches when it is the sole candidate",
                            List.of(unknownPriceBuy),
                            "MITHRIL", TransactionType.BUY_ORDER, 100, OrderAttribution.Self.INSTANCE,
                            unknownPriceBuy.id(), 1),
                    FillCase.noMatch(
                            "Wrong volume returns empty",
                            List.of(lowBuy),
                            "MITHRIL", TransactionType.BUY_ORDER, 200, OrderAttribution.Self.INSTANCE)
            );
        }

        record FillCase(
                String label,
                List<Order> storage,
                String productId,
                TransactionType tx,
                int volume,
                OrderAttribution attribution,
                @Nullable UUID expectedOrderId,
                int expectedCount
        ) {
            @Override public String toString() { return label; }

            static FillCase matched(
                    String label, List<Order> storage, String productId, TransactionType tx,
                    int volume, OrderAttribution attribution, UUID expectedOrderId, int expectedCount
            ) {
                return new FillCase(label, storage, productId, tx, volume, attribution, expectedOrderId, expectedCount);
            }

            static FillCase noMatch(
                    String label, List<Order> storage, String productId, TransactionType tx,
                    int volume, OrderAttribution attribution
            ) {
                return new FillCase(label, storage, productId, tx, volume, attribution, null, 0);
            }
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Claim matching")
    class ClaimMatching {
        @Test
        @DisplayName("filters by actionable price and capacity, picking closest unclaimed and oldest placedAt")
        void matchClaimFiltersActionablePriceCapacityAndPicksClosestUnclaimed() {
            var terminal = OrderFixtures.buy("FIG_LOG").price(10.0).amount(100).placedAt(100L).filledAt(200L).build()
                    .withClaim(100, new BazaarDataOrigin.OrderClaimed(300L));
            var wrongPrice = OrderFixtures.buy("FIG_LOG").price(15.0).amount(100).placedAt(100L).filledAt(200L).build();
            var tooSmall = OrderFixtures.buy("FIG_LOG").price(10.0).amount(100).partiallyFilled(80, 200L).claimed(70).placedAt(100L).build();
            var looseMatch = OrderFixtures.buy("FIG_LOG").price(10.0).amount(200).placedAt(100L).filledAt(200L).build();
            var exactMatch = OrderFixtures.buy("FIG_LOG").price(10.0).amount(100).placedAt(300L).filledAt(400L).build();
            var expiredMatch = OrderFixtures.buy("FIG_LOG").price(10.0).amount(100).fill(100).placedAt(50L).expiredAt(100L).build();

            // Prefers exact unclaimed capacity (100) and breaks tie by oldest placedAt (expiredMatch at 50L)
            var match = OrderMatcher.matchClaim(
                            List.of(terminal, wrongPrice, tooSmall, looseMatch, exactMatch, expiredMatch),
                            "FIG_LOG", TransactionType.BUY_ORDER, PriceInfo.exact(10.0), 100)
                    .orElseThrow();
            assertEquals(expiredMatch.id(), match.order().id());
            assertEquals(3, match.candidateCount());
            assertTrue(match.isAmbiguous());
        }

        @Test
        @DisplayName("picks closest pricePerItem when matching against an implied price band")
        void matchClaimWithImpliedPricePicksClosestPricePerItem() {
            var impliedRef = PriceInfo.implied(10.1, 10_000);
            var impliedBand = new PriceInfo.Implied(10.0, 10, 9.8, 10.2);
            var near = OrderFixtures.buy("FIG_LOG").price(10.0).amount(50).placedAt(200L).filledAt(200L).build();
            var edge = OrderFixtures.buy("FIG_LOG").price(10.2).amount(50).placedAt(100L).filledAt(200L).build();
            var impliedMatch = OrderMatcher.matchClaim(
                            List.of(edge, near), "FIG_LOG", TransactionType.BUY_ORDER, impliedBand, 50)
                    .orElseThrow();
            assertEquals(near.id(), impliedMatch.order().id());
            assertNotNull(impliedRef);
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Cancel matching")
    class CancelMatching {
        @Test
        @DisplayName("throws IllegalArgumentException when side and refund type disagree")
        void matchCancelThrowsOnWrongSideForRefundType() {
            var sell = OrderFixtures.sellOrder("ENCHANTED_COAL", 10.0, 100, 100L);
            assertThrows(IllegalArgumentException.class, () ->
                    OrderMatcher.matchCancel(List.of(sell), "ENCHANTED_COAL", TransactionType.SELL_OFFER, OrderRefund.coins(100.0)));
            assertThrows(IllegalArgumentException.class, () ->
                    OrderMatcher.matchCancel(List.of(sell), "ENCHANTED_COAL", TransactionType.BUY_ORDER, OrderRefund.items(100)));
        }

        @Test
        @DisplayName("sell cancel ignores orders with unclaimed fills and matches exact unfilled")
        void matchCancelIgnoresUnclaimedFillAndMatchesExactUnfilled() {
            var sell1 = OrderFixtures.sellOrder("ENCHANTED_COAL", 10.0, 100, 100L);
            var sell2 = OrderFixtures.sell("ENCHANTED_COAL").price(10.0).amount(100).partiallyFilled(30, 250L).claimed(30).placedAt(200L).build();
            var sellWithUnclaimed = OrderFixtures.sell("ENCHANTED_COAL").price(10.0).amount(100).partiallyFilled(30, 60L).placedAt(50L).build();

            var sellMatch = OrderMatcher.matchCancel(
                            List.of(sell1, sell2, sellWithUnclaimed),
                            null,
                            TransactionType.SELL_OFFER,
                            OrderRefund.items(70))
                    .orElseThrow();
            assertEquals(sell2.id(), sellMatch.order().id());
            assertEquals(1, sellMatch.candidateCount());
        }

        @Test
        @DisplayName("matches truncated fill sell orders within their unfilled interval")
        void matchCancelSupportsTruncatedFillIntervals() {
            var truncSell = OrderFixtures.withClaimed(
                    OrderFixtures.withFill(
                            OrderFixtures.sellOrder("ENCHANTED_COAL", 10.0, 2_000, 100L),
                            UnitCount.fromItemWire(1_400, "1.4k"),
                            new OrderStatus.Partial(100L, 100L)),
                    UnitCount.fromItemWire(1_400, "1.4k"));
            // 1.4k has bounds [1350, 1449] -> unfilled in [551, 650]
            assertTrue(OrderMatcher.matchCancel(
                    List.of(truncSell), "ENCHANTED_COAL", TransactionType.SELL_OFFER, OrderRefund.items(553)).isPresent());
            assertTrue(OrderMatcher.matchCancel(
                    List.of(truncSell), "ENCHANTED_COAL", TransactionType.SELL_OFFER, OrderRefund.items(700)).isEmpty());
        }

        @Test
        @DisplayName("buy cancel validates coin refund interval and skips unknown-price orders")
        void matchCancelChecksBuyCoinIntervalAndSkipsUnknownPrice() {
            var buy = OrderFixtures.buyOrder("ENCHANTED_COAL", 10.0, 1_500, 100L);
            var unknownBuy = OrderFixtures.withPrice(buy, PriceInfo.Unknown.INSTANCE);
            var buyMatch = OrderMatcher.matchCancel(
                            List.of(unknownBuy, buy), "ENCHANTED_COAL", TransactionType.BUY_ORDER, OrderRefund.coins(15_000.0))
                    .orElseThrow();
            assertEquals(buy.id(), buyMatch.order().id());
            assertEquals(1, buyMatch.candidateCount());
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Flip matching")
    class FlipMatching {
        @Test
        @DisplayName("filters flippable orders covering volume and picks closest unclaimed volume")
        void matchFlipFiltersFlippableCoversUnclaimedFillAndPicksClosestVolume() {
            var sell = OrderFixtures.sell("BOOSTER_COOKIE").price(100.0).amount(10).placedAt(100L).filledAt(200L).build();
            var partialBuy = OrderFixtures.buy("BOOSTER_COOKIE").price(100.0).amount(10).partiallyFilled(5, 200L).placedAt(100L).build();
            var claimedBuy = OrderFixtures.buy("BOOSTER_COOKIE").price(100.0).amount(10).claimed(10).placedAt(100L).filledAt(200L).build();
            var largerBuy = OrderFixtures.buy("BOOSTER_COOKIE").price(100.0).amount(20).placedAt(100L).filledAt(200L).build();
            var exactBuy = OrderFixtures.buy("BOOSTER_COOKIE").price(100.0).amount(10).placedAt(300L).filledAt(400L).build();

            var match = OrderMatcher.matchFlip(
                            List.of(sell, partialBuy, claimedBuy, largerBuy, exactBuy),
                            "BOOSTER_COOKIE",
                            10)
                    .orElseThrow();
            assertEquals(exactBuy.id(), match.order().id());
            assertEquals(2, match.candidateCount());
            assertTrue(match.isAmbiguous());
        }
    }
}
