package com.github.mkram17.bazaarutils.utils.bazaar.market.price;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversionsTestBridge;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BazaarDataRegistryFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;

import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("Market pricing (PriceInfo and PricingPosition)")
class MarketPricingTest {
    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
        BazaarConversionsTestBridge.seedDefaults();
    }

    @AfterEach
    void restoreOwnershipBasis() {
        PriceLevel.OWNERSHIP_BASIS.set(PriceLevel.Basis.VOLUME_AND_COUNT);
        PriceLevel.OWNERSHIP_BASIS.reset();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Hypixel coin formatting and 10,000-coin fold")
    class DecimalFormatAndTenThousandFold {
        @ParameterizedTest(name = "{0} -> {1}")
        @CsvSource({
                "12.25, 12.2",
                "12.35, 12.3",
                "12.75, 12.8",
                "9999.94, 9999.9",
                "9999.96, 10000.0",
                "10000.4, 10000.0",
                "10000.5, 10000.0",
                "10000.6, 10001.0",
                "10001.5, 10002.0"
        })
        @DisplayName("formats coins with half-even rounding and 10,000-coin whole-coin fold")
        void formatsCoinsUsingHalfEvenAndTenThousandFold(double raw, double expected) {
            assertEquals(expected, PriceInfo.hypixelDisplay(raw));
        }

        @Test
        @DisplayName("normalizes -0.0 display to +0.0")
        void normalizesNegativeZeroDisplay() {
            assertEquals(0L, Double.doubleToRawLongBits(PriceInfo.hypixelDisplay(-0.0)));
        }

        @ParameterizedTest(name = "{0} -> Exact")
        @ValueSource(doubles = {9_999.4, 10_000.4})
        @DisplayName("treats displayed prices below 10,000 or with fractional coins as Exact")
        void displayedPriceIsExactBelowFoldOrWithDecimals(double displayedPrice) {
            PriceInfo parsed = PriceInfo.displayed(displayedPrice);
            assertInstanceOf(PriceInfo.Exact.class, parsed);
            assertTrue(parsed.isExact());
            assertEquals(displayedPrice, parsed.pricePerItem());
        }

        @ParameterizedTest(name = "{0} -> Implied[{1}, {2}]")
        @CsvSource({
                "10000.0, 10000.0, 10000.5",
                "10002.0, 10001.5, 10002.5",
                "10001.0, 10000.6, 10001.4"
        })
        @DisplayName("treats whole displayed prices at or above 10,000 as parity-bounded Implied")
        void displayedWholePriceAtOrAboveFoldIsParityBounded(double displayedPrice, double expectedMin, double expectedMax) {
            var implied = assertInstanceOf(PriceInfo.Implied.class, PriceInfo.displayed(displayedPrice));
            assertEquals(expectedMin, implied.minPrice());
            assertEquals(expectedMax, implied.maxPrice());
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Displayed total and flip-profit inversion")
    class TotalAndFlipProfitInversion {
        @Test
        @DisplayName("inverts untaxed displayed totals into exact or implied price ticks")
        void invertsUntaxedDisplayedTotalsIntoExactOrImpliedTicks() {
            PriceInfo exactBelow = PriceInfo.fromDisplayedTotal(1_250.0, 100).orElseThrow();
            assertEquals(PriceInfo.exact(12.5), exactBelow);

            PriceInfo singleUnitAtFold = PriceInfo.fromDisplayedTotal(10_000.0, 1).orElseThrow();
            var singleImplied = assertInstanceOf(PriceInfo.Implied.class, singleUnitAtFold);
            assertEquals(10_000.0, singleImplied.minPrice());
            assertEquals(10_000.5, singleImplied.maxPrice());

            PriceInfo twoUnitsAtFold = PriceInfo.fromDisplayedTotal(20_000.0, 2).orElseThrow();
            var twoImplied = assertInstanceOf(PriceInfo.Implied.class, twoUnitsAtFold);
            assertEquals(9_999.8, twoImplied.minPrice());
            assertEquals(10_000.2, twoImplied.maxPrice());

            PriceInfo fallback = PriceInfo.fromBuyOrderTotal(123.4, 3);
            assertEquals(41.1, fallback.pricePerItem());
        }

        @ParameterizedTest(name = "total={0}, qty={1}, tax={2} -> empty")
        @CsvSource({
                "0.0, 10, 0.0",
                "-10.0, 10, 0.0",
                "100.0, 0, 0.0",
                "100.0, 10, 1.0",
                "123.4, 3, 0.0"
        })
        @DisplayName("rejects invalid or uninvertible displayed totals")
        void rejectsInvalidDisplayedTotals(double displayedTotal, int quantity, double taxRate) {
            assertEquals(Optional.empty(), PriceInfo.fromDisplayedTotal(displayedTotal, quantity, taxRate));
        }

        @ParameterizedTest(name = "total={0}, qty={1}, tax={2} -> Exact({3})")
        @CsvSource({
                "987.5, 100, 0.0125, 10.0",
                "108.6, 11, 0.0125, 10.0",
                "14812.0, 100, 0.0125, 150.0"
        })
        @DisplayName("inverts taxed sell-offer totals into exact unit prices across rounding ties")
        void invertsTaxedSellOfferTotalsIntoExactTicks(
                double displayedTotal, int quantity, double taxRate, double expectedUnitPrice
        ) {
            PriceInfo parsed = PriceInfo.fromSellOfferTotal(displayedTotal, quantity, taxRate).orElseThrow();
            assertEquals(PriceInfo.exact(expectedUnitPrice), parsed);
        }

        @Test
        @DisplayName("inverts single-unit taxed fold total to Implied and rejects mismatched totals")
        void invertsSingleUnitTaxedFoldAndRejectsMismatch() {
            PriceInfo singleUnitTaxed = PriceInfo.fromSellOfferTotal(10_369.0, 1, 0.0125).orElseThrow();
            assertInstanceOf(PriceInfo.Implied.class, singleUnitTaxed);
            assertTrue(singleUnitTaxed.matches(10_500.0));

            assertEquals(Optional.empty(), PriceInfo.fromSellOfferTotal(987.6, 100, 0.0125));
        }

        @ParameterizedTest(name = "buy={0}x{1}, profit={2} over {3} -> Exact({4})")
        @CsvSource({
                "10.0, 100, 500.0, 100, 15.0",
                "10.0, 100, 0.0, 100, 10.0",
                "10.0, 100, -200.0, 100, 8.0",
                "10.0, 100, 250.0, 50, 25.0"
        })
        @DisplayName("recovers exact sell price from positive, zero, negative, and partial flip profits")
        void recoversExactSellPriceFromFlipProfit(
                double buyPrice, int buyQty, double profit, int sellQty, double expectedSellPrice
        ) {
            assertEquals(
                    PriceInfo.exact(expectedSellPrice),
                    PriceInfo.fromFlipProfit(PriceInfo.exact(buyPrice), buyQty, profit, sellQty));
        }

        @Test
        @DisplayName("handles displayed, implied-buy, unknown-buy, and negative-result flip profits")
        void handlesImpliedAndUnknownFlipProfitEdgeCases() {
            assertEquals(
                    Optional.of(PriceInfo.exact(25.0)),
                    PriceInfo.fromDisplayedFlipProfit(250.0, 50, 10.0, 100));

            PriceInfo fromImpliedBuy = PriceInfo.fromFlipProfit(PriceInfo.implied(10.0, 1_000), 1_000, 5_000.0, 1_000);
            assertInstanceOf(PriceInfo.Implied.class, fromImpliedBuy);
            assertEquals(15.0, fromImpliedBuy.pricePerItem());

            assertEquals(
                    PriceInfo.Unknown.INSTANCE,
                    PriceInfo.fromFlipProfit(PriceInfo.Unknown.INSTANCE, 100, 500.0, 100));
            assertEquals(
                    PriceInfo.Unknown.INSTANCE,
                    PriceInfo.fromFlipProfit(PriceInfo.exact(10.0), 100, -1_500.0, 100));
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Tolerance matching, 0.1-coin ticks, and Hypixel price bounds")
    class ToleranceTicksAndBounds {
        @ParameterizedTest(name = "price={0}, vol={1} -> tolerance={2}")
        @CsvSource({
                "9999.4, 1, 0.0",
                "9999.6, 1, 0.5",
                "10000.0, 100, 0.005",
                "0.0, 10, 0.5",
                "10.0, 0, 0.5"
        })
        @DisplayName("computes 10,000-coin fold tolerance across price and volume boundaries")
        void computesTenThousandFoldTolerance(double price, int volume, double expectedTolerance) {
            assertEquals(expectedTolerance, PriceInfo.computeTolerance(price, volume));
        }

        @Test
        @DisplayName("matches exact, implied, and unknown price intervals symmetrically")
        void matchesPriceIntervalsSymmetrically() {
            PriceInfo exact = PriceInfo.exact(2_000.1);
            PriceInfo implied = PriceInfo.implied(2_000.0, 5);
            assertTrue(implied.matches(exact));
            assertTrue(exact.matches(implied));
            assertFalse(implied.matches(PriceInfo.exact(2_000.2)));
            assertFalse(PriceInfo.exact(2_000.2).matches(implied));

            assertFalse(PriceInfo.Unknown.INSTANCE.matches(exact));
            assertFalse(exact.matches(PriceInfo.Unknown.INSTANCE));
            assertFalse(PriceInfo.Unknown.INSTANCE.matches(PriceInfo.Unknown.INSTANCE));
            assertFalse(PriceInfo.Unknown.INSTANCE.matches(10.0));
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(doubles = {0.1, 12.3, 10_000.0})
        @DisplayName("accepts valid 0.1-coin Hypixel price ticks")
        void acceptsValidPointOneCoinTicks(double validPrice) {
            assertTrue(PriceInfo.isValidHypixelPrice(validPrice));
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(doubles = {0.0, -1.0, 0.05, 1.23, Double.NaN, Double.POSITIVE_INFINITY})
        @DisplayName("rejects zero, negative, sub-tick, and non-finite prices")
        void rejectsInvalidOrSubTickPrices(double invalidPrice) {
            assertFalse(PriceInfo.isValidHypixelPrice(invalidPrice));
        }

        @Test
        @DisplayName("enforces 2/3 bid floor and 3/2 ask ceiling")
        void enforcesTwoThirdsBidFloorAndThreeHalvesAskCeiling() {
            assertEquals(66.7, PriceInfo.minimumBid(100.0));
            assertEquals(0.1, PriceInfo.minimumBid(0.1));
            assertEquals(150.0, PriceInfo.maximumAsk(100.0));
            assertEquals(15.1, PriceInfo.maximumAsk(10.1));
        }

        @ParameterizedTest(name = "{0}.adjust({1}, {2}) -> {3}")
        @MethodSource("adjustPriceCases")
        @DisplayName("adjusts competitive, matched, and outbid prices in 0.1-coin steps")
        void adjustsPricingPositionInPointOneCoinSteps(
                PricingPosition position, double basePrice, TransactionType txType, double expectedPrice
        ) {
            assertEquals(expectedPrice, position.adjust(basePrice, txType));
        }

        Stream<Arguments> adjustPriceCases() {
            return Stream.of(
                    Arguments.of(PricingPosition.COMPETITIVE, 0.2, TransactionType.BUY_ORDER, 0.3),
                    Arguments.of(PricingPosition.COMPETITIVE, 10.0, TransactionType.SELL_OFFER, 9.9),
                    Arguments.of(PricingPosition.MATCHED, 10.0, TransactionType.BUY_ORDER, 10.0),
                    Arguments.of(PricingPosition.OUTBID, 10.0, TransactionType.BUY_ORDER, 9.9),
                    Arguments.of(PricingPosition.OUTBID, 10.0, TransactionType.SELL_OFFER, 10.1),
                    Arguments.of(PricingPosition.COMPETITIVE, 0.1, TransactionType.SELL_OFFER, 0.1));
        }
    }

    @Nested
    @DisplayName("Competitive pricing against live book occupancy")
    class CompetitivePositioningWithOccupancy {
        private @Nullable BazaarDataRegistryFixture registryFixture;

        @BeforeEach
        void setUpRegistry() {
            registryFixture = new BazaarDataRegistryFixture();
        }

        @AfterEach
        void tearDownRegistry() {
            if (registryFixture != null) {
                registryFixture.close();
                registryFixture = null;
            }
        }

        @Test
        @DisplayName("returns empty when product is absent from registry")
        void returnsEmptyWhenProductIsAbsentFromRegistry() {
            assertEquals(
                    OptionalDouble.empty(),
                    PriceInfo.priceForPosition(
                            "MISSING_PRICE", TransactionType.BUY_ORDER, PricingPosition.COMPETITIVE,
                            List.of(), false));
        }

        @Test
        @DisplayName("distinguishes volume-and-count from volume-only ownership when player covers top volume")
        void distinguishesVolumeAndCountFromVolumeOnlyWhenPlayerCoversTopVolume() {
            String productId = "MITHRIL";
            var origin = new BazaarDataOrigin.ApiSnapshot(1_000L);
            BookFixtures.product(productId).origin(origin).bid(10.0, 100L, 2).seed();
            BookFixtures.product(productId).origin(origin).ask(20.0, 100L, 2).seed();

            Order ownBuy = OrderFixtures.buyOrder(productId, 10.0, 100, 500L);
            Order ownSell = OrderFixtures.sellOrder(productId, 20.0, 100, 500L);
            List<Order> userOrders = List.of(ownBuy, ownSell);

            PriceLevel.OWNERSHIP_BASIS.set(PriceLevel.Basis.VOLUME_AND_COUNT);
            assertEquals(
                    OptionalDouble.of(10.1),
                    PriceInfo.priceForPosition(
                            productId, TransactionType.BUY_ORDER, PricingPosition.COMPETITIVE,
                            userOrders, false));
            PriceLevel.OWNERSHIP_BASIS.set(PriceLevel.Basis.VOLUME_ONLY);
            assertEquals(
                    OptionalDouble.of(10.0),
                    PriceInfo.priceForPosition(
                            productId, TransactionType.BUY_ORDER, PricingPosition.COMPETITIVE,
                            userOrders, false));
            assertEquals(
                    OptionalDouble.of(10.1),
                    PriceInfo.priceForPosition(
                            productId, TransactionType.BUY_ORDER, PricingPosition.COMPETITIVE,
                            userOrders, true));

            PriceLevel.OWNERSHIP_BASIS.set(PriceLevel.Basis.VOLUME_ONLY);
            assertEquals(
                    OptionalDouble.of(20.0),
                    PriceInfo.priceForPosition(
                            productId, TransactionType.SELL_OFFER, PricingPosition.COMPETITIVE,
                            userOrders, false));

            PriceLevel.OWNERSHIP_BASIS.set(PriceLevel.Basis.VOLUME_AND_COUNT);
            assertEquals(
                    OptionalDouble.of(19.9),
                    PriceInfo.priceForPosition(
                            productId, TransactionType.SELL_OFFER, PricingPosition.COMPETITIVE,
                            userOrders, false));
        }
    }
}
