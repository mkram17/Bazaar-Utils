package com.github.mkram17.bazaarutils.data.bazaar.book;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.BookMutation;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;

import com.google.common.collect.ImmutableSet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("ProductData")
class ProductDataTest {
    @AfterEach
    void restoreBases() {
        PriceLevel.OWNERSHIP_BASIS.reset();
        PriceLevel.EQUALITY_BASIS.reset();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @Tag("unit")
    @DisplayName("Overlay mutations")
    class OverlayMutations {
        private ProductData data;

        @BeforeEach
        void seedBaseLevel() {
            data = new ProductData("TEST_OVERLAY");
            var api1000 = new BazaarDataOrigin.ApiSnapshot(1_000L);
            data.apply(PriceType.INSTABUY, List.of(BookFixtures.level(10.0, 100L, 2, api1000)),
                    api1000, BookCoverage.NONE);
        }

        @Test
        @DisplayName("place seeds from existing base level")
        void placeSeedsFromBaseLevel() {
            assertEquals(ProductData.OverlayOutcome.CHANGED,
                    data.updateOverlay(PriceType.INSTABUY, 10.0, ProductData.OverlayOp.place(50L),
                            new BazaarDataOrigin.OrderPlaced(1_100L)));
            assertEquals(150L, data.tradableLevels(PriceType.INSTABUY).get(10.0).totalVolume());
            assertEquals(3, data.tradableLevels(PriceType.INSTABUY).get(10.0).orderCount());
        }

        @Test
        @DisplayName("declines non-positive place, decrement, and empty floor operations")
        void nonPositiveOverlayOpsDecline() {
            assertEquals(ProductData.OverlayOutcome.DECLINED,
                    data.updateOverlay(PriceType.INSTABUY, 10.0, ProductData.OverlayOp.place(0L),
                            new BazaarDataOrigin.OrderPlaced(1_150L)));
            assertEquals(ProductData.OverlayOutcome.DECLINED,
                    data.updateOverlay(PriceType.INSTABUY, 10.0, ProductData.OverlayOp.decrement(0L, true),
                            new BazaarDataOrigin.OrderCancelled(1_150L)));
            assertEquals(ProductData.OverlayOutcome.DECLINED,
                    data.updateOverlay(PriceType.INSTABUY, 10.0, ProductData.OverlayOp.floor(PriceLevel.Occupancy.EMPTY),
                            new BazaarDataOrigin.OrdersScreen(1_150L, "s1")));
        }

        @Test
        @DisplayName("partial decrement preserves orderCount while terminal decrement vacates to a tombstone")
        void partialAndTerminalDecrementsManageCountAndTombstone() {
            assertEquals(ProductData.OverlayOutcome.CHANGED,
                    data.updateOverlay(PriceType.INSTABUY, 10.0, ProductData.OverlayOp.decrement(40L, false),
                            new BazaarDataOrigin.OrderFilled(1_200L)));
            assertEquals(2, data.tradableLevels(PriceType.INSTABUY).get(10.0).orderCount());
            assertEquals(60L, data.tradableLevels(PriceType.INSTABUY).get(10.0).totalVolume());

            assertEquals(ProductData.OverlayOutcome.CHANGED,
                    data.updateOverlay(PriceType.INSTABUY, 10.0, ProductData.OverlayOp.decrement(60L, true),
                            new BazaarDataOrigin.OrderFilled(1_210L)));
            assertFalse(data.tradableLevels(PriceType.INSTABUY).containsKey(10.0));
            assertTrue(data.entryAt(PriceType.INSTABUY, 10.0).orElseThrow().isVacated());

            assertEquals(ProductData.OverlayOutcome.DECLINED,
                    data.updateOverlay(PriceType.INSTABUY, 10.0, ProductData.OverlayOp.decrement(10L, true),
                            new BazaarDataOrigin.OrderCancelled(1_220L)));
        }

        @Test
        @DisplayName("place revives a vacated tombstone to a fresh single-order level")
        void placeRevivesVacatedTombstone() {
            data.updateOverlay(PriceType.INSTABUY, 10.0, ProductData.OverlayOp.decrement(100L, true),
                    new BazaarDataOrigin.OrderFilled(1_210L));

            assertEquals(ProductData.OverlayOutcome.CHANGED,
                    data.updateOverlay(PriceType.INSTABUY, 10.0, ProductData.OverlayOp.place(40L),
                            new BazaarDataOrigin.OrderPlaced(1_230L)));
            var revived = data.tradableLevels(PriceType.INSTABUY).get(10.0);
            assertEquals(40L, revived.totalVolume());
            assertEquals(1, revived.orderCount());
        }

        @Test
        @DisplayName("floor merges via join without lowering and ignores stale timestamps")
        void floorMergesWithoutLoweringAndRejectsStaleOrigin() {
            data.updateOverlay(PriceType.INSTABUY, 10.0, ProductData.OverlayOp.decrement(100L, true),
                    new BazaarDataOrigin.OrderFilled(1_210L));
            data.updateOverlay(PriceType.INSTABUY, 10.0, ProductData.OverlayOp.place(40L),
                    new BazaarDataOrigin.OrderPlaced(1_230L));

            assertEquals(ProductData.OverlayOutcome.UNCHANGED,
                    data.updateOverlay(PriceType.INSTABUY, 10.0,
                            ProductData.OverlayOp.floor(PriceLevel.Occupancy.of(30L, 1)),
                            new BazaarDataOrigin.OrdersScreen(1_240L, "s1")));

            assertEquals(ProductData.OverlayOutcome.CHANGED,
                    data.updateOverlay(PriceType.INSTABUY, 10.0,
                            ProductData.OverlayOp.floor(PriceLevel.Occupancy.of(35L, 80L, 90L, 2)),
                            new BazaarDataOrigin.OrdersScreen(1_250L, "s2")));
            var floored = data.tradableLevels(PriceType.INSTABUY).get(10.0);
            assertEquals(80L, floored.totalVolume());
            assertEquals(2, floored.orderCount());

            assertEquals(ProductData.OverlayOutcome.UNCHANGED,
                    data.updateOverlay(PriceType.INSTABUY, 10.0, ProductData.OverlayOp.place(10L),
                            new BazaarDataOrigin.OrderPlaced(1_249L)));
        }

        @Test
        @DisplayName("batch updateOverlay returns true and advances lastUpdatedAt only when at least one entry changes")
        void batchUpdateOverlayReturnsTrueOnlyWhenAnyEntryChanges() {
            data.updateOverlay(PriceType.INSTABUY, 10.0,
                    ProductData.OverlayOp.floor(PriceLevel.Occupancy.of(120L, 2)),
                    new BazaarDataOrigin.OrdersScreen(1_250L, "s2"));

            Map<Double, ProductData.OverlayOp> batchNoOp = new LinkedHashMap<>();
            batchNoOp.put(10.0, ProductData.OverlayOp.floor(PriceLevel.Occupancy.of(50L, 1)));
            batchNoOp.put(99.0, ProductData.OverlayOp.decrement(10L, true));
            assertFalse(data.updateOverlay(PriceType.INSTABUY, batchNoOp,
                    new BazaarDataOrigin.OrdersScreen(1_260L, "s3")));
            assertEquals(1_250L, data.lastUpdatedAt(PriceType.INSTABUY));

            Map<Double, ProductData.OverlayOp> batchChange = new LinkedHashMap<>();
            batchChange.put(10.0, ProductData.OverlayOp.floor(PriceLevel.Occupancy.of(50L, 1)));
            batchChange.put(12.0, ProductData.OverlayOp.place(25L));
            assertTrue(data.updateOverlay(PriceType.INSTABUY, batchChange,
                    new BazaarDataOrigin.OrderPlaced(1_270L)));
            assertEquals(1_270L, data.lastUpdatedAt(PriceType.INSTABUY));
            assertEquals(25L, data.tradableLevels(PriceType.INSTABUY).get(12.0).totalVolume());
        }
    }

    @Nested
    @Tag("unit")
    @DisplayName("Snapshot grace and stuck overlay retirement")
    class SnapshotGraceAndStuckOverlay {
        private ProductData data;

        @BeforeEach
        void setUpOverlay() {
            data = new ProductData("TEST_STUCK_OVERLAY");
            data.updateOverlay(PriceType.INSTABUY, 10.0, ProductData.OverlayOp.place(200L),
                    new BazaarDataOrigin.OrderPlaced(1_000L));
        }

        @Test
        @DisplayName("overlay prevails inside 5,000ms API flight grace")
        void overlayPrevailsInsideApiFlightGrace() {
            var apiWithinGrace = new BazaarDataOrigin.ApiSnapshot(5_999L);
            data.apply(PriceType.INSTABUY, List.of(BookFixtures.level(10.0, 150L, 1, apiWithinGrace)),
                    apiWithinGrace, BookCoverage.FULL);

            assertEquals(LevelReconciliation.Layer.OVERLAY,
                    data.entryAt(PriceType.INSTABUY, 10.0).orElseThrow().prevailingLayer());
        }

        @Test
        @DisplayName("unchanged API snapshot retires stale overlay once grace elapses and advances base timestamp")
        void unchangedApiSnapshotRetiresStaleOverlayAfterGrace() {
            var apiWithinGrace = new BazaarDataOrigin.ApiSnapshot(1_100L);
            data.apply(PriceType.INSTABUY, List.of(BookFixtures.level(10.0, 150L, 1, apiWithinGrace)),
                    apiWithinGrace, BookCoverage.FULL);

            var apiPastGrace = new BazaarDataOrigin.ApiSnapshot(6_000L);
            boolean marketChanged = data.apply(
                    PriceType.INSTABUY, List.of(BookFixtures.level(10.0, 150L, 1, apiPastGrace)),
                    apiPastGrace, BookCoverage.FULL).bookChanged();

            assertTrue(marketChanged);
            var rec = data.entryAt(PriceType.INSTABUY, 10.0).orElseThrow();
            assertNull(rec.overlay());
            assertEquals(LevelReconciliation.Layer.BASE, rec.prevailingLayer());
            assertEquals(150L, rec.prevailing().totalVolume());

            var apiLater = new BazaarDataOrigin.ApiSnapshot(6_100L);
            assertFalse(data.apply(
                    PriceType.INSTABUY, List.of(BookFixtures.level(10.0, 150L, 1, apiLater)),
                    apiLater, BookCoverage.FULL).bookChanged());
            assertEquals(6_100L, data.entryAt(PriceType.INSTABUY, 10.0).orElseThrow().base().origin().timestamp());
        }
    }

    @Nested
    @Tag("unit")
    @DisplayName("Timestamps and summary non-churn")
    class TimestampsAndSummaryNonChurn {
        private ProductData data;
        private ProductData.Summary sum1500;

        @BeforeEach
        void seedInitialReadAndSummaryRefresh() {
            data = new ProductData("TEST_TIMESTAMPS");
        }

        @Test
        @DisplayName("initial read sets both timestamps and summary-only refresh updates lastUpdatedAt without churn")
        void initialAndSummaryOnlyRefreshAdvanceTimestampsWithoutChurn() {
            assertEquals(-1L, data.lastUpdatedAt(PriceType.INSTABUY));
            assertEquals(-1L, data.lastSnapshotAt(PriceType.INSTABUY));

            var api1000 = new BazaarDataOrigin.ApiSnapshot(1_000L);
            var sum1000 = BookFixtures.summary(api1000).weightedPrice(10.5).totalVolume(5_000L).movingWeek(70_000L).totalOrders(50L).build();
            assertTrue(data.apply(PriceType.INSTABUY, List.of(BookFixtures.level(10.0, 100L, 1, api1000)),
                    api1000, BookCoverage.NONE, sum1000).bookChanged());
            assertEquals(1_000L, data.lastUpdatedAt(PriceType.INSTABUY));
            assertEquals(1_000L, data.lastSnapshotAt(PriceType.INSTABUY));

            var api1500 = new BazaarDataOrigin.ApiSnapshot(1_500L);
            sum1500 = BookFixtures.summary(api1500).weightedPrice(10.6).totalVolume(5_100L).movingWeek(71_000L).totalOrders(51L).build();
            assertFalse(data.apply(PriceType.INSTABUY, List.of(), api1500, BookCoverage.NONE, sum1500).bookChanged());
            assertEquals(1_500L, data.lastUpdatedAt(PriceType.INSTABUY));
            assertEquals(1_500L, data.lastSnapshotAt(PriceType.INSTABUY));
            assertEquals(sum1500, data.summary(PriceType.INSTABUY));
        }

        @Test
        @DisplayName("stale summary is ignored while no-op snapshot still advances lastSnapshotAt")
        void staleSummaryIsIgnoredWhileSnapshotTimestampAdvances() {
            var api1500 = new BazaarDataOrigin.ApiSnapshot(1_500L);
            sum1500 = BookFixtures.summary(api1500).weightedPrice(10.6).totalVolume(5_100L).movingWeek(71_000L).totalOrders(51L).build();
            data.apply(PriceType.INSTABUY, List.of(BookFixtures.level(10.0, 100L, 1, api1500)),
                    api1500, BookCoverage.NONE, sum1500);

            var api2000 = new BazaarDataOrigin.ApiSnapshot(2_000L);
            var staleSum900 = BookFixtures.summary(new BazaarDataOrigin.ApiSnapshot(900L)).weightedPrice(9.0).totalVolume(100L).movingWeek(100L).totalOrders(1L).build();
            assertFalse(data.apply(PriceType.INSTABUY, List.of(), api2000, BookCoverage.NONE, staleSum900).bookChanged());
            assertEquals(1_500L, data.lastUpdatedAt(PriceType.INSTABUY));
            assertEquals(2_000L, data.lastSnapshotAt(PriceType.INSTABUY));
            assertEquals(sum1500, data.summary(PriceType.INSTABUY));
        }

        @Test
        @DisplayName("non-evicting and exhaustive empty snapshots preserve live overlay and build consistent side snapshot")
        void nonEvictingAndEmptySnapshotsPreserveLiveOverlay() {
            var api1500 = new BazaarDataOrigin.ApiSnapshot(1_500L);
            sum1500 = BookFixtures.summary(api1500).weightedPrice(10.6).totalVolume(5_100L).movingWeek(71_000L).totalOrders(51L).build();
            data.apply(PriceType.INSTABUY, List.of(BookFixtures.level(10.0, 100L, 1, api1500)),
                    api1500, BookCoverage.NONE, sum1500);

            data.updateOverlay(PriceType.INSTABUY, 10.0, ProductData.OverlayOp.place(50L),
                    new BazaarDataOrigin.OrderPlaced(3_000L));
            var api3100 = new BazaarDataOrigin.ApiSnapshot(3_100L);
            assertFalse(data.apply(PriceType.INSTABUY, List.of(), api3100, BookCoverage.NONE, null).bookChanged());
            assertEquals(3_000L, data.lastUpdatedAt(PriceType.INSTABUY));
            assertEquals(3_100L, data.lastSnapshotAt(PriceType.INSTABUY));

            data.updateOverlay(PriceType.INSTASELL, 8.0, ProductData.OverlayOp.place(25L),
                    new BazaarDataOrigin.OrderPlaced(3_000L));
            assertFalse(data.apply(PriceType.INSTASELL, List.of(), api3100, BookCoverage.FULL, null).bookChanged());
            assertEquals(3_000L, data.lastUpdatedAt(PriceType.INSTASELL));
            assertEquals(3_100L, data.lastSnapshotAt(PriceType.INSTASELL));

            var side = data.snapshot(PriceType.INSTABUY);
            assertEquals(150L, side.tradable().get(10.0).totalVolume());
            assertEquals(sum1500, side.summary());
        }
    }

    @Nested
    @Tag("unit")
    @DisplayName("Coverage eviction")
    class CoverageEviction {
        @Test
        @DisplayName("fast-path and non-fast-path agree on Through boundary eviction")
        void fastPathAndNonFastPathAgreeOnThroughEviction() {
            var fastBook = new ProductData("TEST_FAST");
            var slowBook = new ProductData("TEST_SLOW");
            var api1000 = new BazaarDataOrigin.ApiSnapshot(1_000L);
            var page1000 = new BazaarDataOrigin.PageSummary(1_000L);

            fastBook.apply(PriceType.INSTABUY, List.of(
                    BookFixtures.level(10.0, 100L, 1, api1000),
                    BookFixtures.level(11.0, 100L, 1, api1000),
                    BookFixtures.level(12.0, 100L, 1, api1000),
                    BookFixtures.level(13.0, 100L, 1, api1000)), api1000, BookCoverage.FULL);

            slowBook.apply(PriceType.INSTABUY, List.of(
                    BookFixtures.level(10.0, 100L, 1, page1000),
                    BookFixtures.level(11.0, 100L, 1, page1000),
                    BookFixtures.level(12.0, 100L, 1, page1000),
                    BookFixtures.level(13.0, 100L, 1, page1000)), page1000, BookCoverage.FULL);

            var fastUpdateOrigin = new BazaarDataOrigin.ApiSnapshot(2_000L);
            var slowUpdateOrigin = new BazaarDataOrigin.ApiSnapshot(1_000L);
            assertTrue(fastBook.apply(PriceType.INSTABUY, List.of(
                    BookFixtures.level(10.0, 100L, 1, fastUpdateOrigin),
                    BookFixtures.level(12.0, 100L, 1, fastUpdateOrigin)),
                    fastUpdateOrigin, new BookCoverage.Through(12.0)).bookChanged());
            assertTrue(slowBook.apply(PriceType.INSTABUY, List.of(
                    BookFixtures.level(10.0, 100L, 1, slowUpdateOrigin),
                    BookFixtures.level(12.0, 100L, 1, slowUpdateOrigin)),
                    slowUpdateOrigin, new BookCoverage.Through(12.0)).bookChanged());

            assertEquals(List.of(10.0, 12.0, 13.0),
                    fastBook.tradableLevels(PriceType.INSTABUY).keySet().stream().toList());
            assertEquals(List.of(10.0, 12.0, 13.0),
                    slowBook.tradableLevels(PriceType.INSTABUY).keySet().stream().toList());
        }

        @Test
        @DisplayName("AheadOf evicts strictly ahead levels while leaving boundary and beyond intact")
        void aheadOfEvictsStrictlyAheadLevels() {
            var book = new ProductData("TEST_AHEAD");
            var api1000 = new BazaarDataOrigin.ApiSnapshot(1_000L);
            book.apply(PriceType.INSTABUY, List.of(
                    BookFixtures.level(10.0, 100L, 1, api1000),
                    BookFixtures.level(12.0, 100L, 1, api1000),
                    BookFixtures.level(13.0, 100L, 1, api1000)), api1000, BookCoverage.FULL);

            book.apply(PriceType.INSTABUY, List.of(), new BazaarDataOrigin.ApiSnapshot(3_000L),
                    new BookCoverage.AheadOf(12.0));
            assertEquals(List.of(12.0, 13.0), book.tradableLevels(PriceType.INSTABUY).keySet().stream().toList());
        }

        @Test
        @DisplayName("overlay inside grace survives FULL snapshot eviction until grace expires")
        void overlayInsideGraceSurvivesEvictionUntilGraceExpires() {
            var book = new ProductData("TEST_GRACE_EVICT");
            book.updateOverlay(PriceType.INSTABUY, 11.5, ProductData.OverlayOp.place(50L),
                    new BazaarDataOrigin.OrderPlaced(3_500L));

            book.apply(PriceType.INSTABUY, List.of(), new BazaarDataOrigin.ApiSnapshot(8_499L), BookCoverage.FULL);
            assertTrue(book.tradableLevels(PriceType.INSTABUY).containsKey(11.5));

            book.apply(PriceType.INSTABUY, List.of(), new BazaarDataOrigin.ApiSnapshot(8_500L), BookCoverage.FULL);
            assertTrue(book.tradableLevels(PriceType.INSTABUY).isEmpty());
        }
    }

    @Nested
    @Tag("unit")
    @DisplayName("Walk operations")
    class WalkOperations {
        @Test
        @DisplayName("walk drains leading levels to EMPTY tombstones and partially consumes within budget")
        void walkDrainsBestBidsAndPartiallyConsumesWithinBudget() {
            var data = new ProductData("TEST_WALK");
            var api1000 = new BazaarDataOrigin.ApiSnapshot(1_000L);
            data.apply(PriceType.INSTASELL, List.of(
                    BookFixtures.level(100.0, 40L, 2, api1000),
                    BookFixtures.level(95.0, 80L, 3, api1000),
                    BookFixtures.level(90.0, 100L, 4, api1000)), api1000, BookCoverage.FULL);

            assertEquals(Set.of(100.0, 95.0), data.walk(PriceType.INSTASELL, ProductData.WalkOp.upTo(60L, 95.0),
                    new BazaarDataOrigin.InstantDeal(1_100L)));
            assertTrue(data.entryAt(PriceType.INSTASELL, 100.0).orElseThrow().isVacated());
            assertEquals(0, data.entryAt(PriceType.INSTASELL, 100.0).orElseThrow().prevailing().orderCount());
            assertEquals(60L, data.tradableLevels(PriceType.INSTASELL).get(95.0).totalVolume());
            assertEquals(3, data.tradableLevels(PriceType.INSTASELL).get(95.0).orderCount());
            assertEquals(100L, data.tradableLevels(PriceType.INSTASELL).get(90.0).totalVolume());
        }
    }

    @Nested
    @Tag("unit")
    @DisplayName("Reconcile overlay resolution")
    class ReconcileOverlayResolution {
        private final BookMutation.Reconcile.ResidualBounds residualBounds =
                new BookMutation.Reconcile.ResidualBounds(-50L, 50L);

        private final BazaarDataOrigin.OrderFilled origin1100 = new BazaarDataOrigin.OrderFilled(1_100L);

        @Test
        @DisplayName("phantom residual clears to vacated tombstone, survives grace, and declines EMPTY floor")
        void phantomResidualClearsToTombstoneAndRespectsGraceAndEmptyFloor() {
            var phantomData = seededProduct("TEST_RECON_PHANTOM", 50L, 1);
            var phantomOp = reconcileOp(10.0, -100L, -1, PriceLevel.Occupancy.EMPTY,
                    new BookMutation.Reconcile.ResidualBounds(-50L, 0L));

            assertEquals(ProductData.OverlayOutcome.CHANGED,
                    phantomData.updateOverlay(PriceType.INSTABUY, 10.0, phantomOp::resolve, origin1100));
            assertTrue(phantomData.entryAt(PriceType.INSTABUY, 10.0).orElseThrow().isVacated());

            phantomData.apply(PriceType.INSTABUY, List.of(BookFixtures.apiLevel(10.0, 50L, 1, 6_099L)),
                    new BazaarDataOrigin.ApiSnapshot(6_099L), BookCoverage.FULL);
            assertTrue(phantomData.entryAt(PriceType.INSTABUY, 10.0).orElseThrow().isVacated());

            phantomData.apply(PriceType.INSTABUY, List.of(BookFixtures.apiLevel(10.0, 50L, 1, 6_100L)),
                    new BazaarDataOrigin.ApiSnapshot(6_100L), BookCoverage.FULL);
            assertFalse(phantomData.entryAt(PriceType.INSTABUY, 10.0).orElseThrow().isVacated());

            phantomData.updateOverlay(PriceType.INSTABUY, 10.0, phantomOp::resolve,
                    new BazaarDataOrigin.OrderFilled(6_200L));
            assertEquals(ProductData.OverlayOutcome.DECLINED,
                    phantomData.updateOverlay(PriceType.INSTABUY, 10.0,
                            ProductData.OverlayOp.floor(PriceLevel.Occupancy.EMPTY),
                            new BazaarDataOrigin.OrdersScreen(6_210L, "s1")));
            assertTrue(phantomData.entryAt(PriceType.INSTABUY, 10.0).orElseThrow().isVacated());
        }

        @Test
        @DisplayName("already-matching base level returns UNCHANGED with no overlay written")
        void alreadyMatchingBaseReturnsUnchangedWithNullOverlay() {
            var matchingData = seededProduct("TEST_RECON_MATCH", 500L, 1);
            var matchingOp = reconcileOp(10.0, 0L, 0, PriceLevel.Occupancy.of(500L, 1), residualBounds);

            assertEquals(ProductData.OverlayOutcome.UNCHANGED,
                    matchingData.updateOverlay(PriceType.INSTABUY, 10.0, matchingOp::resolve, origin1100));
            assertNull(matchingData.entryAt(PriceType.INSTABUY, 10.0).orElseThrow().overlay());
        }

        @Test
        @DisplayName("tiny sibling clamps within residual bounds while wildly stale book declines")
        void tinySiblingClampsOrDeclinesWhenWildlyStale() {
            var tinySiblingOp = reconcileOp(10.0, -8_600L, -1,
                    PriceLevel.Occupancy.of(20L, 1), residualBounds);

            var tinySiblingData = seededProduct("TEST_RECON_TINY", 8_573L, 2);
            assertEquals(ProductData.OverlayOutcome.CHANGED,
                    tinySiblingData.updateOverlay(PriceType.INSTABUY, 10.0, tinySiblingOp::resolve, origin1100));
            assertEquals(20L, tinySiblingData.tradableLevels(PriceType.INSTABUY).get(10.0).totalVolume());
            assertEquals(1, tinySiblingData.tradableLevels(PriceType.INSTABUY).get(10.0).orderCount());

            var wildlyStaleData = seededProduct("TEST_RECON_STALE", 100L, 2);
            assertEquals(ProductData.OverlayOutcome.DECLINED,
                    wildlyStaleData.updateOverlay(PriceType.INSTABUY, 10.0, tinySiblingOp::resolve, origin1100));
            assertEquals(100L, wildlyStaleData.tradableLevels(PriceType.INSTABUY).get(10.0).totalVolume());
        }

        @Test
        @DisplayName("truncated remaining sibling keeps exact precision inside span and clamps at lower or zero bound")
        void truncatedRemainingSiblingPreservesExactOrClampsToBounds() {
            var truncatedTarget = PriceLevel.Occupancy.of(8_501L, 8_600L, 8_650L, 1);
            var truncOp = reconcileOp(10.0, -8_600L, -1, truncatedTarget, residualBounds);

            var exactInsideData = seededProduct("TEST_RECON_EXACT_INSIDE", 17_153L, 2);
            assertEquals(ProductData.OverlayOutcome.CHANGED,
                    exactInsideData.updateOverlay(PriceType.INSTABUY, 10.0, truncOp::resolve, origin1100));
            assertEquals(8_553L, exactInsideData.tradableLevels(PriceType.INSTABUY).get(10.0).totalVolume());

            assertEquals(ProductData.OverlayOutcome.UNCHANGED,
                    exactInsideData.updateOverlay(PriceType.INSTABUY, 10.0,
                            ProductData.OverlayOp.floor(PriceLevel.Occupancy.of(8_500L, 1)),
                            new BazaarDataOrigin.OrdersScreen(1_150L, "s1")));
            assertEquals(8_553L, exactInsideData.tradableLevels(PriceType.INSTABUY).get(10.0).totalVolume());

            var clampToMinData = seededProduct("TEST_RECON_CLAMP_MIN", 17_063L, 2);
            assertEquals(ProductData.OverlayOutcome.CHANGED,
                    clampToMinData.updateOverlay(PriceType.INSTABUY, 10.0, truncOp::resolve, origin1100));
            assertEquals(8_501L, clampToMinData.tradableLevels(PriceType.INSTABUY).get(10.0).totalVolume());

            var zeroClampTarget = PriceLevel.Occupancy.of(0L, 20L, 50L, 1);
            var zeroClampOp = reconcileOp(10.0, -8_600L, -1, zeroClampTarget, residualBounds);
            var clampZeroData = seededProduct("TEST_RECON_CLAMP_ZERO", 8_590L, 2);
            assertEquals(ProductData.OverlayOutcome.CHANGED,
                    clampZeroData.updateOverlay(PriceType.INSTABUY, 10.0, zeroClampOp::resolve, origin1100));
            assertTrue(clampZeroData.entryAt(PriceType.INSTABUY, 10.0).orElseThrow().isVacated());
        }

        @ParameterizedTest(name = "seedVol={0} -> DECLINED")
        @ValueSource(longs = {9_640L, 8_630L})
        @DisplayName("external order guard declines unexpected remaining volume")
        void externalOrderGuardsDeclineUnexpectedVolume(long seedVol) {
            var emptyTargetOp = reconcileOp(10.0, -8_600L, -1, PriceLevel.Occupancy.EMPTY, residualBounds);
            var extData = seededProduct("TEST_EXT_" + seedVol, seedVol, 2);

            assertEquals(ProductData.OverlayOutcome.DECLINED,
                    extData.updateOverlay(PriceType.INSTABUY, 10.0, emptyTargetOp::resolve, origin1100));
        }

        @Test
        @DisplayName("external order guard declines extra order count alongside tiny sibling")
        void externalOrderGuardDeclinesExtraOrderAlongsideTinySibling() {
            var tinySiblingOp = reconcileOp(10.0, -8_600L, -1,
                    PriceLevel.Occupancy.of(20L, 1), residualBounds);
            var extWithSiblingData = seededProduct("TEST_EXT_SIB", 8_583L, 3);

            assertEquals(ProductData.OverlayOutcome.DECLINED,
                    extWithSiblingData.updateOverlay(PriceType.INSTABUY, 10.0, tinySiblingOp::resolve, origin1100));
        }

        @Test
        @DisplayName("absent level and already-vacated tombstone decline while stale origin returns UNCHANGED")
        void absentVacatedAndStaleOriginGuards() {
            var emptyTargetOp = reconcileOp(10.0, -8_600L, -1, PriceLevel.Occupancy.EMPTY, residualBounds);
            var seeded = seededProduct("TEST_GUARDS", 100L, 1);
            assertEquals(ProductData.OverlayOutcome.DECLINED,
                    seeded.updateOverlay(PriceType.INSTABUY, 99.0, emptyTargetOp::resolve, origin1100));

            seeded.updateOverlay(PriceType.INSTABUY, 10.0, ProductData.OverlayOp.decrement(100L, true), origin1100);
            assertEquals(ProductData.OverlayOutcome.DECLINED,
                    seeded.updateOverlay(PriceType.INSTABUY, 10.0, emptyTargetOp::resolve,
                            new BazaarDataOrigin.OrderFilled(1_600L)));

            var staleCandidate = seededProduct("TEST_STALE_ORIGIN", 17_153L, 2);
            var truncOp = reconcileOp(10.0, -8_600L, -1,
                    PriceLevel.Occupancy.of(8_501L, 8_600L, 8_650L, 1), residualBounds);
            assertEquals(ProductData.OverlayOutcome.CHANGED,
                    staleCandidate.updateOverlay(PriceType.INSTABUY, 10.0, truncOp::resolve, origin1100));
            assertEquals(ProductData.OverlayOutcome.UNCHANGED,
                    staleCandidate.updateOverlay(PriceType.INSTABUY, 10.0, truncOp::resolve,
                            new BazaarDataOrigin.OrderFilled(999L)));
        }
    }

    @Nested
    @Tag("unit")
    @DisplayName("Warm cache consistency")
    class WarmCacheConsistency {
        @Test
        @DisplayName("tradable aliases base zero-copy when overlay is empty and all levels have liquidity")
        void tradableZeroCopyAliasWhenOverlayEmptyAndLiquid() {
            var data = new ProductData("ENCHANTED_DIAMOND");
            var origin = new BazaarDataOrigin.ApiSnapshot(1_000L);
            data.apply(
                    PriceType.INSTABUY,
                    List.of(
                            new PriceLevel<>(10.0, 50L, 1, origin),
                            new PriceLevel<>(20.0, 100L, 2, origin)),
                    origin,
                    BookCoverage.FULL);

            var side = data.snapshot(PriceType.INSTABUY);
            assertSame(side.base(), side.tradable());
        }

        @Test
        @DisplayName("getBookView returns stable handle and Cold/Warm reads stay consistent across overlay mutations")
        void getBookViewAndColdToWarmCacheStayConsistentAcrossMutations() {
            var data = new ProductData("TEST_CACHE");
            assertSame(data.getBookView(), data.getBookView());

            var api1000 = new BazaarDataOrigin.ApiSnapshot(1_000L);
            data.apply(PriceType.INSTABUY, List.of(
                    BookFixtures.level(10.0, 100L, 1, api1000),
                    BookFixtures.level(12.0, 200L, 2, api1000)), api1000, BookCoverage.FULL);

            assertEquals(100L, data.entryAt(PriceType.INSTABUY, 10.0).orElseThrow().prevailing().totalVolume());
            assertEquals(2, data.book(PriceType.INSTABUY).size());
            assertEquals(2, data.tradableLevels(PriceType.INSTABUY).size());

            data.updateOverlay(PriceType.INSTABUY, 10.0, ProductData.OverlayOp.decrement(100L, true),
                    new BazaarDataOrigin.OrderFilled(1_100L));
            assertTrue(data.entryAt(PriceType.INSTABUY, 10.0).orElseThrow().isVacated());
            assertEquals(1, data.tradableLevels(PriceType.INSTABUY).size());
            assertEquals(1, data.getBookView().asks().levels().size());
        }
    }

    @Nested
    @Tag("unit")
    @DisplayName("Lock-free BaseBook CAS and book version")
    class LockFreeBaseBookAndGenerations {
        @Test
        @DisplayName("rejected snapshot does not advance lastSnapshotAt and yields NONE effective coverage")
        void rejectedSnapshotDoesNotAdvanceLastSnapshotAt() {
            var data = new ProductData("TEST_REJECTED_SNAP");
            var api10k = new BazaarDataOrigin.ApiSnapshot(10_000L);
            data.apply(PriceType.INSTABUY, List.of(BookFixtures.level(10.0, 100L, 1, api10k)),
                    api10k, BookCoverage.FULL, null);
            assertEquals(10_000L, data.lastSnapshotAt(PriceType.INSTABUY));

            var stalePage = new BazaarDataOrigin.PageSummary(11_000L);
            ProductData.SpliceResult rejected = data.apply(
                    PriceType.INSTABUY, List.of(), stalePage, BookCoverage.FULL, null);

            assertFalse(rejected.snapshotAccepted());
            assertFalse(rejected.bookChanged());
            assertEquals(BookCoverage.NONE, rejected.effectiveCoverage(PriceType.INSTABUY));
            assertEquals(10_000L, data.lastSnapshotAt(PriceType.INSTABUY));
        }

        @Test
        @DisplayName("mixed grace-rejected PageSummary yields NONE effective coverage while advancing lastSnapshotAt")
        void mixedGraceRejectedPageSummaryYieldsNoneCoverage() {
            var data = new ProductData("TEST_MIXED_REJECT");
            var api10k = new BazaarDataOrigin.ApiSnapshot(10_000L);
            data.apply(
                    PriceType.INSTABUY,
                    List.of(BookFixtures.level(10.0, 100L, 1, api10k)),
                    api10k,
                    BookCoverage.FULL,
                    null);

            // Fresh PageSummary level accepted at 12.0 while existing ApiSnapshot level at 10.0 is rejected.
            var page11k = new BazaarDataOrigin.PageSummary(11_000L);
            ProductData.SpliceResult mixed = data.apply(
                    PriceType.INSTABUY,
                    List.of(
                            BookFixtures.level(10.0, 100L, 1, page11k),
                            BookFixtures.level(12.0, 50L, 1, page11k)),
                    page11k,
                    BookCoverage.FULL,
                    null);

            assertTrue(mixed.snapshotAccepted());
            assertEquals(11_000L, data.lastSnapshotAt(PriceType.INSTABUY));
            assertEquals(BookCoverage.NONE, mixed.effectiveCoverage(PriceType.INSTABUY));
        }

        @Test
        @DisplayName("summary-only refresh does not advance bookVersion while tradable book change does")
        void summaryOnlyRefreshDoesNotAdvanceBookVersion() {
            var data = new ProductData("TEST_BOOK_VERSION");
            var api1 = new BazaarDataOrigin.ApiSnapshot(1_000L);
            var sum1 = BookFixtures.summary(api1).weightedPrice(10.0).totalVolume(1_000L).movingWeek(10_000L).totalOrders(10L).build();
            data.apply(PriceType.INSTABUY, List.of(BookFixtures.level(10.0, 100L, 1, api1)),
                    api1, BookCoverage.FULL, sum1);

            long versionBefore = data.bookVersion();

            var api2 = new BazaarDataOrigin.ApiSnapshot(2_000L);
            var sum2 = BookFixtures.summary(api2).weightedPrice(10.5).totalVolume(1_200L).movingWeek(12_000L).totalOrders(12L).build();
            ProductData.SpliceResult res = data.apply(
                    PriceType.INSTABUY, List.of(BookFixtures.level(10.0, 100L, 1, api2)),
                    api2, BookCoverage.FULL, sum2);

            assertFalse(res.bookChanged());
            assertTrue(res.summaryChanged());
            assertEquals(versionBefore, data.bookVersion());

            var api3 = new BazaarDataOrigin.ApiSnapshot(3_000L);
            ProductData.SpliceResult bookRes = data.apply(
                    PriceType.INSTABUY, List.of(BookFixtures.level(10.5, 100L, 1, api3)),
                    api3, BookCoverage.FULL, sum2);

            assertTrue(bookRes.bookChanged());
            assertEquals(versionBefore + 1L, data.bookVersion());
        }
    }

    @Nested
    @Tag("integration")
    @DisplayName("Concurrent two-sided publication")
    class ConcurrentTwoSidedPublication {
        @Test
        @DisplayName("concurrent two-sided apply publishes tear-free ask and bid pairs to ProductBook.spread()")
        void concurrentTwoSidedApplyPublishesTearFreeSpread() throws Exception {
            var data = new ProductData("TEST_NO_TEAR");
            var book = data.getBookView();
            var init = new BazaarDataOrigin.ApiSnapshot(1L);
            data.apply(
                    new ProductSnapshot<>(
                            List.of(BookFixtures.level(100.0, 50L, 1, init)),
                            List.of(BookFixtures.level(90.0, 50L, 1, init)),
                            null, null),
                    init, BookCoverage.FULL, BookCoverage.FULL);

            var running = new AtomicBoolean(true);
            var writerError = new AtomicReference<Throwable>();
            Thread writer = Thread.ofVirtual().start(() -> {
                try {
                    for (long step = 2; step <= 2_000; step++) {
                        var origin = new BazaarDataOrigin.ApiSnapshot(step);
                        double ask = (step % 2 == 0) ? 200.0 : 100.0;
                        double bid = ask - 10.0;
                        data.apply(
                                new ProductSnapshot<>(
                                        List.of(BookFixtures.level(ask, 50L, 1, origin)),
                                        List.of(BookFixtures.level(bid, 50L, 1, origin)),
                                        null, null),
                                origin, BookCoverage.FULL, BookCoverage.FULL);
                    }
                } catch (Throwable failure) {
                    writerError.set(failure);
                } finally {
                    running.set(false);
                }
            });

            while (running.get()) {
                var spread = book.spread().orElseThrow();
                assertEquals(10.0, spread.absoluteSpread(), 1e-9,
                        "Ask and bid sides must never tear across atomic two-sided apply");
            }

            writer.join(5_000L);
            assertFalse(writer.isAlive(), "Writer virtual thread must terminate within timeout");
            assertNull(writerError.get());
        }

        @Test
        @DisplayName("concurrent apply and overlay writes preserve both mutations under CAS retries")
        void concurrentApplyAndOverlayPreserveBothMutations() throws Exception {
            var data = new ProductData("TEST_CAS_CONTENTION");
            var init = new BazaarDataOrigin.ApiSnapshot(1L);
            data.apply(PriceType.INSTABUY, List.of(BookFixtures.level(10.0, 100L, 1, init)), init, BookCoverage.FULL);

            var error = new AtomicReference<Throwable>();
            int iterations = 500;
            Thread snapshotWriter = Thread.ofVirtual().start(() -> {
                try {
                    for (int i = 2; i <= iterations; i++) {
                        var origin = new BazaarDataOrigin.ApiSnapshot(i);
                        data.apply(PriceType.INSTABUY,
                                List.of(BookFixtures.level(10.0, 100L, 1, origin)),
                                origin, BookCoverage.FULL);
                    }
                } catch (Throwable failure) {
                    error.compareAndSet(null, failure);
                }
            });
            Thread overlayWriter = Thread.ofVirtual().start(() -> {
                try {
                    for (int i = 1; i <= iterations; i++) {
                        data.updateOverlay(PriceType.INSTABUY, 20.0 + i,
                                ProductData.OverlayOp.place(5L),
                                new BazaarDataOrigin.OrderPlaced(1_000L + i));
                    }
                } catch (Throwable failure) {
                    error.compareAndSet(null, failure);
                }
            });

            snapshotWriter.join(5_000L);
            overlayWriter.join(5_000L);
            assertFalse(snapshotWriter.isAlive());
            assertFalse(overlayWriter.isAlive());
            assertNull(error.get());
            assertEquals(iterations, data.lastSnapshotAt(PriceType.INSTABUY));
            assertEquals(5L, data.tradableLevels(PriceType.INSTABUY).get(20.0 + iterations).totalVolume());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static ProductData seededProduct(String productId, long volume, int count) {
        var data = new ProductData(productId);
        data.apply(PriceType.INSTABUY, List.of(BookFixtures.apiLevel(10.0, volume, count, 1_000L)),
                new BazaarDataOrigin.ApiSnapshot(1_000L), BookCoverage.FULL);

        return data;
    }

    private static BookMutation.Reconcile<BazaarDataOrigin.OrderFilled> reconcileOp(
            double price,
            long netVolumeDelta,
            int netCountDelta,
            PriceLevel.Occupancy target,
            BookMutation.Reconcile.ResidualBounds bounds
    ) {
        return new BookMutation.Reconcile<>(
                PriceType.INSTABUY,
                price,
                netVolumeDelta,
                netCountDelta,
                target,
                bounds,
                BookMutation.none(),
                ImmutableSet.of());
    }
}
