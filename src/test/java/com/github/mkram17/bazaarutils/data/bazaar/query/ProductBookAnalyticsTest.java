package com.github.mkram17.bazaarutils.data.bazaar.query;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.book.BookCoverage;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import com.github.mkram17.bazaarutils.data.bazaar.query.analytics.BookDepth;
import com.github.mkram17.bazaarutils.data.bazaar.query.analytics.MarketSpread;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("ProductBook analytics")
class ProductBookAnalyticsTest {
    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Side routing and book staleness")
    class SideRoutingAndStaleness {
        @ParameterizedTest(name = "{0} -> {1}")
        @MethodSource("transactionTypeSides")
        @DisplayName("routes TransactionType to the matching ask/bid ladder")
        void routesTransactionTypeToExpectedLadder(TransactionType txType, PriceType expectedSide) {
            var book = new ProductData("TEST_BOOK").asBook();
            assertEquals("TEST_BOOK", book.productId());
            assertSame(book.side(expectedSide), book.side(txType));
            assertSame(expectedSide == PriceType.INSTABUY ? book.asks() : book.bids(), book.side(txType));
        }

        @Test
        @DisplayName("tracks freshness and staleness across both ask and bid sides")
        void tracksBookStalenessAcrossBothSides() {
            var data = new ProductData("TEST_BOOK");
            var book = data.asBook();

            assertTrue(book.lastUpdatedAt().isEmpty());
            assertTrue(book.isStale(1_000L, 5_000L));

            var api1000 = new BazaarDataOrigin.ApiSnapshot(1_000L);
            data.apply(PriceType.INSTABUY, List.of(BookFixtures.level(100.0, 10L, 1, api1000)),
                    api1000, BookCoverage.FULL);
            assertEquals(1_000L, book.lastUpdatedAt().orElseThrow());
            assertFalse(book.isStale(500L, 1_500L));
            assertTrue(book.isStale(500L, 1_501L));

            data.updateOverlay(PriceType.INSTASELL, 80.0, ProductData.OverlayOp.place(10L),
                    new BazaarDataOrigin.OrderPlaced(2_000L));
            assertEquals(2_000L, book.lastUpdatedAt().orElseThrow());
            assertFalse(book.isStale(500L, 2_500L));
        }

        Stream<Arguments> transactionTypeSides() {
            return Stream.of(
                    Arguments.of(TransactionType.INSTANT_BUY, PriceType.INSTABUY),
                    Arguments.of(TransactionType.SELL_OFFER, PriceType.INSTABUY),
                    Arguments.of(TransactionType.INSTANT_SELL, PriceType.INSTASELL),
                    Arguments.of(TransactionType.BUY_ORDER, PriceType.INSTASELL));
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Market spread metrics")
    class MarketSpreadMetrics {
        @Test
        @DisplayName("computes empty, normal, inverted, and locked spread metrics")
        void spreadHandlesEmptyNormalAndInvertedBooks() {
            var data = new ProductData("TEST_SPREAD");
            var book = data.asBook();
            var api = new BazaarDataOrigin.ApiSnapshot(1_000L);

            assertTrue(book.spread().isEmpty());

            data.apply(PriceType.INSTABUY, List.of(BookFixtures.level(100.0, 50L, 1, api)), api, BookCoverage.FULL);
            assertTrue(book.spread().isEmpty());

            data.apply(PriceType.INSTASELL, List.of(BookFixtures.level(80.0, 50L, 1, api)), api, BookCoverage.FULL);
            MarketSpread normal = book.spread().orElseThrow();
            assertFalse(normal.isInverted());
            assertEquals(20.0, normal.absoluteSpread(), 1e-9);
            assertEquals(90.0, normal.midPrice(), 1e-9);
            assertEquals(0.2, normal.discountFromAsk(), 1e-9);
            assertEquals(0.25, normal.markupOverBid(), 1e-9);
            assertEquals(1.25, normal.priceRatio(), 1e-9);
            assertEquals((100.0 * 0.9875 - 80.0) / 80.0, normal.netFlipMargin(TaxRate.ofPercent(1.25)), 1e-9);

            data.apply(PriceType.INSTABUY, List.of(BookFixtures.level(90.0, 50L, 1, api)), api, BookCoverage.FULL);
            data.apply(PriceType.INSTASELL, List.of(BookFixtures.level(100.0, 50L, 1, api)), api, BookCoverage.FULL);
            MarketSpread inverted = book.spread().orElseThrow();
            assertTrue(inverted.isInverted());
            assertEquals(-10.0, inverted.absoluteSpread(), 1e-9);

            assertTrue(new MarketSpread(100.0, 100.0).isInverted());
        }

        @ParameterizedTest(name = "ask={0}, bid={1}")
        @CsvSource({
                "0.0, 10.0",
                "10.0, -1.0",
                "NaN, 10.0"
        })
        @DisplayName("rejects non-positive and NaN spread prices")
        void rejectsInvalidSpreadPrices(double ask, double bid) {
            assertThrows(IllegalArgumentException.class, () -> new MarketSpread(ask, bid));
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Book imbalance metrics")
    class BookImbalanceMetrics {
        @Test
        @DisplayName("evaluates missing, coin-balanced, fully symmetric, and asymmetric depth windows")
        void imbalanceEvaluatesMissingSymmetricAndAsymmetricWindows() {
            var data = new ProductData("TEST_IMBALANCE");
            var book = data.asBook();
            var api = new BazaarDataOrigin.ApiSnapshot(1_000L);

            assertTrue(book.imbalance(BookDepth.Window.full()).isEmpty());

            data.apply(PriceType.INSTABUY, List.of(BookFixtures.level(100.0, 10L, 1, api)), api, BookCoverage.FULL);
            assertTrue(book.imbalance(BookDepth.Window.full()).isEmpty());

            data.apply(PriceType.INSTASELL, List.of(BookFixtures.level(50.0, 20L, 1, api)), api, BookCoverage.FULL);
            var coinBalanced = book.imbalance(BookDepth.Window.full()).orElseThrow();
            assertEquals(0.0, coinBalanced.coinImbalance(), 1e-9);
            assertEquals(10.0 / 30.0, coinBalanced.volumeImbalance(), 1e-9);
            assertEquals(1.0, coinBalanced.bidToAskCoinRatio().orElseThrow(), 1e-9);
            assertEquals(2.0, coinBalanced.bidToAskVolumeRatio().orElseThrow(), 1e-9);

            data.apply(PriceType.INSTASELL, List.of(BookFixtures.level(100.0, 10L, 1, api)), api, BookCoverage.FULL);
            var symmetric = book.imbalance(BookDepth.Window.full()).orElseThrow();
            assertEquals(0.0, symmetric.coinImbalance(), 1e-9);
            assertEquals(0.0, symmetric.volumeImbalance(), 1e-9);
            assertEquals(1.0, symmetric.bidToAskCoinRatio().orElseThrow(), 1e-9);
            assertEquals(1.0, symmetric.bidToAskVolumeRatio().orElseThrow(), 1e-9);

            data.apply(PriceType.INSTABUY, List.of(
                    BookFixtures.level(100.0, 10L, 1, api),
                    BookFixtures.level(110.0, 30L, 1, api)), api, BookCoverage.FULL);
            data.apply(PriceType.INSTASELL, List.of(
                    BookFixtures.level(100.0, 10L, 1, api),
                    BookFixtures.level(90.0, 50L, 1, api)), api, BookCoverage.FULL);
            var asymmetric = book.imbalance(BookDepth.Window.upToPrice(110.0), BookDepth.Window.topLevels(1))
                    .orElseThrow();
            assertEquals((1_000.0 - 4_300.0) / 5_300.0, asymmetric.coinImbalance(), 1e-9);
            assertEquals((10.0 - 40.0) / 50.0, asymmetric.volumeImbalance(), 1e-9);
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Market flow metrics")
    class MarketFlowMetrics {
        @Test
        @DisplayName("computes summary notional, days of depth, flow imbalance, ratio, and weighted spread")
        void flowAndSummaryMetricsComputePositiveFlow() {
            var data = new ProductData("TEST_FLOW");
            var book = data.asBook();
            var api = new BazaarDataOrigin.ApiSnapshot(1_000L);

            assertTrue(book.flow().isEmpty());

            var askSummary = BookFixtures.summary(api).weightedPrice(120.0).totalVolume(7_000L).movingWeek(14_000L).totalOrders(40L).build();
            data.apply(PriceType.INSTABUY, List.of(), api, BookCoverage.NONE, askSummary);
            assertTrue(book.flow().isEmpty());

            var bidSummary = BookFixtures.summary(api).weightedPrice(80.0).totalVolume(3_500L).movingWeek(7_000L).totalOrders(20L).build();
            data.apply(PriceType.INSTASELL, List.of(), api, BookCoverage.NONE, bidSummary);

            assertEquals(2_000.0, askSummary.dailyVolume(), 1e-9);
            assertEquals(14_000.0 / 168.0, askSummary.hourlyVolume(), 1e-9);
            assertEquals(2_000.0 * 120.0, askSummary.dailyNotional().orElseThrow(), 1e-9);
            assertEquals(14_000.0 * 120.0, askSummary.weeklyNotional().orElseThrow(), 1e-9);
            assertEquals(3.5, askSummary.daysOfDepth().orElseThrow(), 1e-9);
            assertEquals(0.25, askSummary.shareOfDailyFlow(500L).orElseThrow(), 1e-9);

            var flow = book.flow().orElseThrow();
            assertEquals(14_000L, flow.buyMovingWeek());
            assertEquals(7_000L, flow.sellMovingWeek());
            assertEquals(21_000L, flow.totalMovingWeek());
            assertEquals(2_000.0 * 120.0 + 1_000.0 * 80.0, flow.dailyTurnoverCoins().orElseThrow(), 1e-9);
            assertEquals(7_000.0 / 21_000.0, flow.flowImbalance().orElseThrow(), 1e-9);
            assertEquals(2.0, flow.buyToSellRatio().orElseThrow(), 1e-9);

            var weightedSpread = flow.weightedSpread().orElseThrow();
            assertEquals(120.0, weightedSpread.bestAsk(), 1e-9);
            assertEquals(80.0, weightedSpread.bestBid(), 1e-9);
        }

        @Test
        @DisplayName("returns empty optional metrics when movingWeek and weightedPrice are zero")
        void zeroMovingWeekAndZeroWeightedPriceReturnEmptyMetrics() {
            var api = new BazaarDataOrigin.ApiSnapshot(1_000L);
            var zeroAsk = BookFixtures.summary(api).weightedPrice(0.0).totalVolume(500L).movingWeek(0L).totalOrders(1L).build();
            var zeroBid = BookFixtures.summary(api).weightedPrice(0.0).totalVolume(200L).movingWeek(0L).totalOrders(1L).build();

            assertTrue(zeroAsk.dailyNotional().isEmpty());
            assertTrue(zeroAsk.weeklyNotional().isEmpty());
            assertTrue(zeroAsk.daysOfDepth().isEmpty());
            assertTrue(zeroAsk.shareOfDailyFlow(100L).isEmpty());

            var zeroData = new ProductData("TEST_ZERO_FLOW");
            zeroData.apply(PriceType.INSTABUY, List.of(), api, BookCoverage.NONE, zeroAsk);
            zeroData.apply(PriceType.INSTASELL, List.of(), api, BookCoverage.NONE, zeroBid);

            var zeroFlow = zeroData.asBook().flow().orElseThrow();
            assertTrue(zeroFlow.dailyTurnoverCoins().isEmpty());
            assertTrue(zeroFlow.flowImbalance().isEmpty());
            assertTrue(zeroFlow.buyToSellRatio().isEmpty());
            assertTrue(zeroFlow.weightedSpread().isEmpty());
        }
    }
}
