package com.github.mkram17.bazaarutils.data.bazaar.book;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.UnitCount;
import org.junit.jupiter.api.AfterEach;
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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("PriceLevel and Occupancy")
class PriceLevelOccupancyTest {
    @AfterEach
    void restoreBases() {
        PriceLevel.OWNERSHIP_BASIS.reset();
        PriceLevel.EQUALITY_BASIS.reset();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Interval monoid, supremum join, and monus")
    class IntervalMonoidAndMonus {
        @Test
        @DisplayName("constructs EMPTY singleton, interval bounds from span, and exact occupancy")
        void occupancyConstructsFromUnitCountSpanAndExact() {
            var empty = PriceLevel.Occupancy.EMPTY;
            assertEquals(new PriceLevel.Occupancy(0L, 0L, 0L, 0), empty);
            assertSame(empty, PriceLevel.Occupancy.of(0L, 0L, 0L, 0));
            assertFalse(empty.hasVolume());
            assertTrue(empty.isExact());
            assertEquals(0L, empty.lowerSlack());
            assertEquals(0L, empty.upperSlack());

            var interval = PriceLevel.Occupancy.of(UnitCount.of(100, 90, 150), 2);
            assertEquals(90L, interval.minVolume());
            assertEquals(100L, interval.totalVolume());
            assertEquals(150L, interval.maxVolume());
            assertEquals(2, interval.orderCount());
            assertTrue(interval.hasVolume());
            assertFalse(interval.isExact());
            assertEquals(10L, interval.lowerSlack());
            assertEquals(50L, interval.upperSlack());
            assertEquals("100 (90..150)x in 2 orders", interval.describe());

            var exact = PriceLevel.Occupancy.of(UnitCount.exact(50), 1);
            assertTrue(exact.isExact());
            assertEquals("50x in 1 orders", exact.describe());
        }

        @Test
        @DisplayName("plus forms a commutative monoid with EMPTY and join computes interval supremum")
        void plusAndJoinFormMonoidAndSupremum() {
            var first = PriceLevel.Occupancy.of(90L, 100L, 120L, 1);
            var second = PriceLevel.Occupancy.of(150L, 200L, 210L, 2);

            assertEquals(first, first.plus(PriceLevel.Occupancy.EMPTY));
            assertEquals(first, PriceLevel.Occupancy.EMPTY.plus(first));
            assertEquals(new PriceLevel.Occupancy(240L, 300L, 330L, 3), first.plus(second));
            assertEquals(first.plus(second), second.plus(first));

            var left = PriceLevel.Occupancy.of(80L, 150L, 180L, 3);
            var right = PriceLevel.Occupancy.of(95L, 130L, 160L, 4);
            assertEquals(left, left.join(PriceLevel.Occupancy.EMPTY));
            assertEquals(left, PriceLevel.Occupancy.EMPTY.join(left));
            assertEquals(new PriceLevel.Occupancy(95L, 150L, 180L, 4), left.join(right));
        }

        @Test
        @DisplayName("monus subtracts intervals, widens asymmetric uncertainty, and collapses exact drains to EMPTY")
        void monusSubtractsIntervalAndClampsLowerAndZeroBounds() {
            var base = PriceLevel.Occupancy.of(90L, 100L, 150L, 2);

            assertSame(base, base.monus(PriceLevel.Occupancy.EMPTY));

            var sub = PriceLevel.Occupancy.of(30L, 40L, 50L, 1);
            assertEquals(new PriceLevel.Occupancy(40L, 60L, 120L, 1), base.monus(sub));

            var asymmetricSub = PriceLevel.Occupancy.of(10L, 20L, 50L, 1);
            assertEquals(new PriceLevel.Occupancy(40L, 80L, 140L, 1), base.monus(asymmetricSub));

            var draining = PriceLevel.Occupancy.of(10L, 20L, 30L, 1)
                    .monus(PriceLevel.Occupancy.of(15L, 25L, 30L, 1));
            assertEquals(new PriceLevel.Occupancy(0L, 0L, 15L, 0), draining);
            assertFalse(draining.hasVolume());

            assertEquals(PriceLevel.Occupancy.EMPTY,
                    PriceLevel.Occupancy.of(100L, 1).monus(PriceLevel.Occupancy.of(100L, 1)));
        }

        @Test
        @DisplayName("foldMap and summing collector agree across empty and interval streams")
        void foldMapAndSummingAgreeAcrossEmptyAndIntervalItems() {
            record Item(long min, long total, long max, int count) {
                PriceLevel.Occupancy toOcc() {
                    return PriceLevel.Occupancy.of(min, total, max, count);
                }
            }

            assertEquals(PriceLevel.Occupancy.EMPTY, PriceLevel.Occupancy.foldMap(List.<Item>of(), Item::toOcc));
            assertEquals(PriceLevel.Occupancy.EMPTY,
                    List.<Item>of().stream().collect(PriceLevel.Occupancy.summing(Item::toOcc)));

            var items = List.of(
                    new Item(80L, 100L, 120L, 1),
                    new Item(200L, 200L, 200L, 2),
                    new Item(40L, 50L, 70L, 1));
            var expected = new PriceLevel.Occupancy(320L, 350L, 390L, 4);

            assertEquals(expected, PriceLevel.Occupancy.foldMap(items, Item::toOcc));
            assertEquals(expected, items.stream().collect(PriceLevel.Occupancy.summing(Item::toOcc)));
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Ownership and equality basis")
    class OwnershipAndEqualityBasis {
        @ParameterizedTest(name = "{0}: floor=({1},{2}) vs self=(90,100,120,2) -> covers={3}")
        @CsvSource(delimiter = '|', value = {
                "VOLUME_AND_COUNT | 100 | 2 | true",
                "VOLUME_AND_COUNT | 120 | 2 | true",
                "VOLUME_AND_COUNT | 121 | 2 | false",
                "VOLUME_AND_COUNT | 100 | 3 | false",
                "VOLUME_ONLY      | 100 | 3 | true",
                "VOLUME_ONLY      | 120 | 5 | true",
                "VOLUME_ONLY      | 121 | 1 | false"
        })
        @DisplayName("covers evaluates upper volume envelope and basis order count")
        void coversEvaluatesUpperVolumeEnvelopeAndBasisOrderCount(
                PriceLevel.Basis basis, long floorVol, int floorCount, boolean expected
        ) {
            var self = PriceLevel.Occupancy.of(90L, 100L, 120L, 2);
            var floor = PriceLevel.Occupancy.of(floorVol, floorCount);

            assertEquals(expected, self.covers(floor, basis));
        }

        @ParameterizedTest(name = "{0}: level=({1},{2}) -> hasExternal={3}, isExclusive={4}")
        @CsvSource(delimiter = '|', value = {
                "VOLUME_AND_COUNT | 115 | 1 | false | true",
                "VOLUME_AND_COUNT | 100 | 2 | true  | false",
                "VOLUME_ONLY      | 100 | 2 | false | true",
                "VOLUME_AND_COUNT | 121 | 1 | true  | false",
                "VOLUME_ONLY      | 121 | 1 | true  | false"
        })
        @DisplayName("Basis.hasExternal and Basis.isExclusive mirror coverage predicates")
        void basisHasExternalAndIsExclusiveMirrorCoveragePredicates(
                PriceLevel.Basis basis, long levelVol, int levelCount, boolean expectedExternal, boolean expectedExclusive
        ) {
            var toleratedSelf = PriceLevel.Occupancy.of(90L, 100L, 120L, 1);
            var level = PriceLevel.Occupancy.of(levelVol, levelCount);

            assertEquals(expectedExclusive, toleratedSelf.covers(level, basis));
            assertEquals(expectedExternal, !toleratedSelf.covers(level, basis));
            PriceLevel.OWNERSHIP_BASIS.set(basis);
            assertEquals(expectedExclusive, PriceLevel.of(10.0, level, new BazaarDataOrigin.ApiSnapshot(1_000L)).isExclusivelyOccupiedBy(toleratedSelf));
        }
    }

    @Nested
    @DisplayName("PriceLevel predicates")
    class PriceLevelPredicates {
        @Test
        @DisplayName("sameTradableState treats null and zero-volume levels identically as absent")
        void sameTradableStateTreatsNullAndEmptyAsAbsent() {
            var api = new BazaarDataOrigin.ApiSnapshot(1_000L);
            var placed = new BazaarDataOrigin.OrderPlaced(1_000L);

            var level = PriceLevel.of(10.0, PriceLevel.Occupancy.of(100L, 2), api);
            var emptyLevel = PriceLevel.of(10.0, PriceLevel.Occupancy.EMPTY, placed);

            assertEquals(100L, level.totalVolume());
            assertEquals(2, level.orderCount());

            assertTrue(PriceLevel.sameTradableState(null, emptyLevel));
            assertFalse(PriceLevel.sameTradableState(level, emptyLevel));
            PriceLevel.EQUALITY_BASIS.set(PriceLevel.Basis.VOLUME_ONLY);
            assertTrue(PriceLevel.sameTradableState(emptyLevel, null));
            assertFalse(PriceLevel.sameTradableState(level, null));
        }

        @Test
        @DisplayName("agreesWith and sameTradableState ignore price/origin and honor EQUALITY_BASIS")
        void agreesWithAndSameTradableStateHonorEqualityBasis() {
            var api = new BazaarDataOrigin.ApiSnapshot(1_000L);
            var placed = new BazaarDataOrigin.OrderPlaced(1_000L);

            var twoOrders = PriceLevel.of(10.0, PriceLevel.Occupancy.of(100L, 2), api);
            var oneOrderDifferentPrice = PriceLevel.of(25.0, PriceLevel.Occupancy.of(100L, 1), placed);

            assertFalse(twoOrders.agreesWith(oneOrderDifferentPrice));
            assertFalse(PriceLevel.sameTradableState(twoOrders, oneOrderDifferentPrice));

            PriceLevel.EQUALITY_BASIS.set(PriceLevel.Basis.VOLUME_ONLY);
            assertTrue(twoOrders.agreesWith(oneOrderDifferentPrice));
            assertTrue(PriceLevel.sameTradableState(twoOrders, oneOrderDifferentPrice));
        }

        @Test
        @DisplayName("isExclusivelyOccupiedBy honors OWNERSHIP_BASIS independently of EQUALITY_BASIS")
        void exclusivityHonorsOwnershipBasisIndependentlyOfEqualityBasis() {
            var api = new BazaarDataOrigin.ApiSnapshot(1_000L);
            var level = PriceLevel.of(10.0, PriceLevel.Occupancy.of(100L, 2), api);
            var expectedSelf = PriceLevel.Occupancy.of(100L, 1);

            PriceLevel.EQUALITY_BASIS.set(PriceLevel.Basis.VOLUME_ONLY);
            assertFalse(level.isExclusivelyOccupiedBy(expectedSelf));

            PriceLevel.OWNERSHIP_BASIS.set(PriceLevel.Basis.VOLUME_ONLY);
            assertTrue(level.isExclusivelyOccupiedBy(expectedSelf));
        }

        @ParameterizedTest(name = "{0} boundary={1} -> exceeds={2}")
        @CsvSource(delimiter = '|', value = {
                "INSTABUY  | 10.0 | false",
                "INSTABUY  | 9.9  | true",
                "INSTASELL | 10.0 | false",
                "INSTASELL | 10.1 | true"
        })
        @DisplayName("exceedsBoundary checks strict price breach according to side")
        void exceedsBoundaryChecksSideAndPrice(PriceType side, double boundary, boolean expected) {
            var api = new BazaarDataOrigin.ApiSnapshot(1_000L);
            var level10 = BookFixtures.level(10.0, 100L, 1, api);

            assertEquals(expected, level10.exceedsBoundary(side, boundary));
        }
    }
}
