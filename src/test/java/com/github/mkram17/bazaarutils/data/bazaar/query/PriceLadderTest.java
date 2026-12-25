package com.github.mkram17.bazaarutils.data.bazaar.query;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.book.BookCoverage;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import com.github.mkram17.bazaarutils.data.bazaar.query.analytics.BookDepth;
import com.github.mkram17.bazaarutils.data.bazaar.query.analytics.ExecutionQuote;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRate;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("PriceLadder")
class PriceLadderTest {
    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Execution simulation")
    class ExecutionSimulation {
        private PriceLadder asks;
        private PriceLadder bids;

        @BeforeAll
        void seedBook() {
            var data = new ProductData("TEST_SIMULATE");
            var api = new BazaarDataOrigin.ApiSnapshot(1_000L);
            data.apply(PriceType.INSTABUY, List.of(
                    BookFixtures.level(10.0, 50L, 1, api),
                    BookFixtures.level(11.0, 50L, 2, api),
                    BookFixtures.level(15.0, 100L, 1, api)), api, BookCoverage.FULL);
            data.updateOverlay(PriceType.INSTABUY, 10.0, ProductData.OverlayOp.decrement(50L, true),
                    new BazaarDataOrigin.OrderFilled(1_100L));

            data.apply(PriceType.INSTASELL, List.of(
                    BookFixtures.level(10.0, 30L, 1, api),
                    BookFixtures.level(8.0, 50L, 1, api)), api, BookCoverage.FULL);

            asks = data.asBook().asks();
            bids = data.asBook().bids();
        }

        @Test
        @DisplayName("zero volume simulation completes with empty price and tax metrics")
        void zeroVolumeCompletesWithEmptyPriceMetrics() {
            var zero = asks.simulate(0L);

            assertEquals(ExecutionQuote.FillCompleteness.COMPLETE, zero.completeness());
            assertFalse(zero.isFullyFilled());
            assertEquals(1.0, zero.fillRatio(), 1e-9);
            assertTrue(zero.vwap().isEmpty());
            assertTrue(zero.slippage().isEmpty());
            assertTrue(zero.worstImpact().isEmpty());
            assertEquals(0.0, zero.coinLossVsTop(), 1e-9);
            assertTrue(zero.netVwap(TaxRate.ofPercent(1.25)).isEmpty());
        }

        @Test
        @DisplayName("complete fill skips leading tombstone and computes VWAP, slippage, impact, and tax")
        void completeFillAcrossLevelsComputesVwapSlippageAndTax() {
            var complete = asks.simulate(100L);

            assertEquals(ExecutionQuote.FillCompleteness.COMPLETE, complete.completeness());
            assertTrue(complete.isFullyFilled());
            assertEquals(100L, complete.filledVolume());
            assertEquals(0L, complete.unfilledVolume());
            assertEquals(2, complete.levelsConsumed());
            assertEquals(11.0, complete.bestPrice(), 1e-9);
            assertEquals(15.0, complete.worstPrice(), 1e-9);
            assertEquals(1_300.0, complete.totalCoins(), 1e-9);
            assertEquals(13.0, complete.vwap().orElseThrow(), 1e-9);
            assertEquals(2.0 / 11.0, complete.slippage().orElseThrow(), 1e-9);
            assertEquals(4.0 / 11.0, complete.worstImpact().orElseThrow(), 1e-9);
            assertEquals(200.0, complete.coinLossVsTop(), 1e-9);

            var tax = TaxRate.ofPercent(1.25);
            assertEquals(1_300.0 * 0.9875, complete.netProceeds(tax), 1e-9);
            assertEquals(13.0 * 0.9875, complete.netVwap(tax).orElseThrow(), 1e-9);
        }

        @ParameterizedTest(name = "{0} vol={1} limit={2} -> filled={3}, unfilled={4}")
        @CsvSource(delimiter = '|', value = {
                "INSTABUY  | 100 | 12.0 | 50 | 50 | 0.5",
                "INSTASELL | 60  | 9.0  | 30 | 30 | 0.5"
        })
        @DisplayName("price limits stop at LIMIT_REACHED on both ask and bid ladders")
        void priceLimitsStopAtLimitReached(
                PriceType side, long volume, double limit,
                long expectedFilled, long expectedUnfilled, double expectedFillRatio
        ) {
            PriceLadder ladder = side == PriceType.INSTABUY ? asks : bids;
            var quote = ladder.simulate(volume, limit);
            assertEquals(ExecutionQuote.FillCompleteness.LIMIT_REACHED, quote.completeness());
            assertFalse(quote.isFullyFilled());
            assertEquals(expectedFilled, quote.filledVolume());
            assertEquals(expectedUnfilled, quote.unfilledVolume());
            assertEquals(expectedFillRatio, quote.fillRatio(), 1e-9);
        }

        @Test
        @DisplayName("exceeding total book depth or simulating on an empty ladder returns EXHAUSTED")
        void exceedingDepthAndEmptyLadderReturnExhausted() {
            var exhausted = asks.simulate(500L);
            assertEquals(ExecutionQuote.FillCompleteness.EXHAUSTED, exhausted.completeness());
            assertEquals(150L, exhausted.filledVolume());
            assertEquals(350L, exhausted.unfilledVolume());

            var empty = new ProductData("TEST_EMPTY").asBook().asks().simulate(10L);
            assertEquals(ExecutionQuote.FillCompleteness.EXHAUSTED, empty.completeness());
            assertEquals(0L, empty.filledVolume());
            assertTrue(empty.vwap().isEmpty());
        }

        @ParameterizedTest(name = "volume={0}, limit={1} throws")
        @CsvSource(delimiter = '|', value = {
                "-1 | Infinity",
                "10 | NaN"
        })
        @DisplayName("rejects negative volume and NaN price limit")
        void rejectsNegativeVolumeAndNaNPriceLimit(long volume, double limit) {
            assertThrows(IllegalArgumentException.class, () -> {
                if (Double.isInfinite(limit)) {
                    asks.simulate(volume);
                } else {
                    asks.simulate(volume, limit);
                }
            });
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Depth windows")
    class DepthWindows {
        private PriceLadder asks;
        private PriceLadder bids;

        @BeforeAll
        void seedBook() {
            var data = new ProductData("TEST_DEPTH");
            var api1000 = new BazaarDataOrigin.ApiSnapshot(1_000L);
            var api1050 = new BazaarDataOrigin.ApiSnapshot(1_050L);

            data.apply(PriceType.INSTABUY, List.of(
                    BookFixtures.level(95.0, 10L, 1, api1000),
                    BookFixtures.level(100.0, 100L, 2, api1000),
                    BookFixtures.level(103.0, 50L, 1, api1050),
                    BookFixtures.level(110.0, 200L, 3, api1000)), api1050, BookCoverage.FULL);
            data.updateOverlay(PriceType.INSTABUY, 95.0, ProductData.OverlayOp.decrement(10L, true),
                    new BazaarDataOrigin.OrderFilled(1_100L));

            data.apply(PriceType.INSTASELL, List.of(
                    BookFixtures.level(90.0, 20L, 1, api1000),
                    BookFixtures.level(85.0, 40L, 1, api1000),
                    BookFixtures.level(80.0, 60L, 1, api1000)), api1000, BookCoverage.FULL);

            asks = data.asBook().asks();
            bids = data.asBook().bids();
        }

        @Test
        @DisplayName("empty ladder returns empty depth")
        void emptyLadderReturnsEmptyDepth() {
            assertTrue(new ProductData("TEST_EMPTY_DEPTH").asBook().asks().depth(BookDepth.Window.full()).isEmpty());
        }

        @Test
        @DisplayName("WithinPercent anchors on first liquid level and excludes tombstones")
        void withinPercentAnchorsOnFirstLiquidLevelAndExcludesTombstones() {
            BookDepth within5Pct = asks.depth(BookDepth.Window.withinPercent(0.05)).orElseThrow();

            assertEquals(2, within5Pct.levelCount());
            assertEquals(150L, within5Pct.totalVolume());
            assertEquals(100.0 * 100 + 103.0 * 50, within5Pct.totalCoins(), 1e-9);
            assertEquals(3, within5Pct.totalOrders());
            assertEquals(100.0, within5Pct.bestPrice(), 1e-9);
            assertEquals(103.0, within5Pct.worstPrice(), 1e-9);
            assertEquals(100L, within5Pct.topLevelVolume());
            assertEquals(2, within5Pct.topLevelOrders());
            assertEquals(103.0, within5Pct.secondLevelPrice());
            assertEquals(1_050L, within5Pct.freshestOriginTs());
            assertEquals((10_000.0 + 5_150.0) / 150.0, within5Pct.averagePrice(), 1e-9);
            assertEquals(100.0 / 150.0, within5Pct.topLevelShare(), 1e-9);
            assertEquals(0.03, within5Pct.topGap().orElseThrow(), 1e-9);
        }

        @Test
        @DisplayName("TopLevels, UpToPrice, and Full windows slice ask depth cleanly")
        void topLevelsUpToPriceAndFullWindowsSliceAskDepth() {
            BookDepth top1 = asks.depth(BookDepth.Window.topLevels(1)).orElseThrow();
            assertEquals(1, top1.levelCount());
            assertTrue(top1.topGap().isEmpty());

            BookDepth upTo105 = asks.depth(BookDepth.Window.upToPrice(105.0)).orElseThrow();
            assertEquals(2, upTo105.levelCount());

            assertTrue(asks.depth(BookDepth.Window.upToPrice(99.0)).isEmpty());

            BookDepth full = asks.depth(BookDepth.Window.full()).orElseThrow();
            assertEquals(3, full.levelCount());
            assertEquals(350L, full.totalVolume());
        }

        @Test
        @DisplayName("bid-side UpToPrice admits prices at or above limit")
        void bidUpToPriceAdmitsPricesAtOrAboveLimit() {
            BookDepth bidUpTo85 = bids.depth(BookDepth.Window.upToPrice(85.0)).orElseThrow();
            assertEquals(2, bidUpTo85.levelCount());
            assertEquals(60L, bidUpTo85.totalVolume());
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Standing and relative metrics")
    class StandingAndRelativeMetrics {
        private PriceLadder asks;
        private PriceLadder bids;

        @BeforeAll
        void seedBook() {
            var data = new ProductData("TEST_METRICS");
            var api1000 = new BazaarDataOrigin.ApiSnapshot(1_000L);
            var askSummary = BookFixtures.summary(api1000).weightedPrice(120.0).totalVolume(1_000L).movingWeek(10_000L).totalOrders(20L).build();

            data.apply(PriceType.INSTABUY, List.of(
                    BookFixtures.level(90.0, 10L, 1, api1000),
                    BookFixtures.level(100.0, 100L, 2, api1000),
                    BookFixtures.level(125.0, 200L, 3, api1000)), api1000, BookCoverage.FULL, askSummary);
            data.updateOverlay(PriceType.INSTABUY, 90.0, ProductData.OverlayOp.decrement(10L, true),
                    new BazaarDataOrigin.OrderFilled(1_100L));

            var bidSummary = BookFixtures.summary(api1000).weightedPrice(80.0).totalVolume(100L).movingWeek(1_000L).totalOrders(5L).build();
            data.apply(PriceType.INSTASELL, List.of(
                    BookFixtures.level(100.0, 250L, 1, api1000)), api1000, BookCoverage.FULL, bidSummary);

            asks = data.asBook().asks();
            bids = data.asBook().bids();
        }

        @Test
        @DisplayName("standingOf skips vacated tombstones and reports absent prices")
        void standingOfSkipsVacatedLevelsAndReportsAbsentPrices() {
            var topStanding = asks.standingOf(100.0);
            assertTrue(topStanding.isTop());
            assertEquals(0, topStanding.levelsAhead());
            assertEquals(2, topStanding.orderCount().orElseThrow());
            assertEquals(100L, topStanding.totalVolume().orElseThrow());

            var secondStanding = asks.standingOf(125.0);
            assertFalse(secondStanding.isTop());
            assertEquals(1, secondStanding.levelsAhead());

            var absentStanding = asks.standingOf(110.0);
            assertEquals(1, absentStanding.levelsAhead());
            assertTrue(absentStanding.level().isEmpty());
            assertTrue(absentStanding.orderCount().isEmpty());
            assertTrue(absentStanding.totalVolume().isEmpty());
        }

        @Test
        @DisplayName("topGap, topVsWeightedPremium, and clamped visibleBookShare reflect summary depth")
        void topGapAndSummaryMetricsReflectBookDepth() {
            assertEquals(0.25, asks.topGap().orElseThrow(), 1e-9);
            assertEquals(20.0 / 120.0, asks.topVsWeightedPremium().orElseThrow(), 1e-9);
            assertEquals(0.3, asks.visibleBookShare().orElseThrow(), 1e-9);

            assertEquals(0.2, bids.topVsWeightedPremium().orElseThrow(), 1e-9);
            assertEquals(1.0, bids.visibleBookShare().orElseThrow(), 1e-9);
        }

        @Test
        @DisplayName("reconciled().range includes vacated tombstones and validates rank bounds")
        void reconciledRangeIncludesTombstonesAndValidatesBounds() {
            var slice = asks.reconciled().range(1, 2);
            assertEquals(2, slice.size());
            assertTrue(slice.get(0).isVacated());
            assertEquals(100.0, slice.get(1).pricePerUnit(), 1e-9);
            assertTrue(asks.reconciled().range(10, 12).isEmpty());
            assertThrows(IllegalArgumentException.class, () -> asks.reconciled().range(0, 1));
            assertThrows(IllegalArgumentException.class, () -> asks.reconciled().range(3, 2));
        }
    }

    @Nested
    @DisplayName("Staleness checks")
    class StalenessChecks {
        @Test
        @DisplayName("isStale checks lastSnapshotAt rather than overlay-driven lastUpdatedAt")
        void isStaleChecksLastSnapshotAtRatherThanLastUpdatedAt() {
            var data = new ProductData("TEST_STALE");
            PriceLadder asks = data.asBook().asks();

            assertTrue(asks.lastSnapshotAt().isEmpty());
            assertTrue(asks.lastUpdatedAt().isEmpty());
            assertTrue(asks.isStale(5_000L, 10_000L));

            data.updateOverlay(PriceType.INSTABUY, 10.0, ProductData.OverlayOp.place(50L),
                    new BazaarDataOrigin.OrderPlaced(9_900L));
            assertEquals(9_900L, asks.lastUpdatedAt().orElseThrow());
            assertTrue(asks.lastSnapshotAt().isEmpty());
            assertTrue(asks.isStale(5_000L, 10_000L));

            var api1000 = new BazaarDataOrigin.ApiSnapshot(1_000L);
            data.apply(PriceType.INSTABUY, List.of(BookFixtures.level(10.0, 50L, 1, api1000)),
                    api1000, BookCoverage.FULL);
            assertEquals(1_000L, asks.lastSnapshotAt().orElseThrow());
            assertEquals(9_900L, asks.lastUpdatedAt().orElseThrow());

            assertFalse(asks.isStale(500L, 1_500L));
            assertTrue(asks.isStale(500L, 1_501L));
        }
    }
}
