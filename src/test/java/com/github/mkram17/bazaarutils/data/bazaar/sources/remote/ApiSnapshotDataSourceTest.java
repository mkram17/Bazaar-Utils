package com.github.mkram17.bazaarutils.data.bazaar.sources.remote;

import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataQuery;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataRegistry;
import com.github.mkram17.bazaarutils.data.bazaar.book.BookCoverage;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductSnapshot;
import com.github.mkram17.bazaarutils.data.bazaar.sources.OrderDataSourceTestBase;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.events.bazaar.remote.ApiSnapshotEvent;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.assertions.BookAssertions;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("ApiSnapshotDataSource — remote API snapshot application")
class ApiSnapshotDataSourceTest extends OrderDataSourceTestBase {
    private ApiSnapshotDataSource source;

    @BeforeEach
    void setUp() {
        conversions.seedDefaults();
        source = new ApiSnapshotDataSource();
    }

    @AfterEach
    void resetTimer() {
        MinecraftTestSupport.resetSessionTimer();
    }

    @Nested
    @DisplayName("Fly-grace overlay protection")
    class FlyGraceOverlayProtection {
        @Test
        @DisplayName("protects recent OrderPlaced overlay below FLY_GRACE_MS and retires it at FLY_GRACE_MS")
        void protectsOverlayWithinFlyGrace() {
            long baseTs = Math.max(BASE_TIME_MS, ApiSnapshotDataSource.getLastAppliedSnapshotTs() + 10_000L);
            String productId = "MITHRIL";

            BookFixtures.product(productId).apiAt(baseTs - 5_000L).bid(10.0, 50L, 1).seed();
            BazaarDataRegistry.getOrCreate(productId).updateOverlay(
                    PriceType.INSTASELL,
                    10.0,
                    ProductData.OverlayOp.place(100L),
                    new BazaarDataOrigin.OrderPlaced(baseTs));

            long withinGraceTs = baseTs + BazaarDataOrigin.ApiSnapshot.FLY_GRACE_MS - 1L;
            var withinOrigin = new BazaarDataOrigin.ApiSnapshot(withinGraceTs);
            var staleSnapshot = new ProductSnapshot<>(
                    List.of(),
                    List.of(BookFixtures.apiLevel(10.0, 50L, 1, withinGraceTs)),
                    null,
                    null);
            source.ingest(new ApiSnapshotEvent(Map.of(productId, staleSnapshot), withinOrigin));

            PriceLevel<?> protectedLevel = BookAssertions.assertBestBid(registry.productData(productId), 10.0, 150L);
            BookAssertions.assertLevel(protectedLevel, 10.0, 150L, 2);
            assertEquals(withinGraceTs, ApiSnapshotDataSource.getLastAppliedSnapshotTs());

            long expiredGraceTs = baseTs + BazaarDataOrigin.ApiSnapshot.FLY_GRACE_MS;
            var expiredOrigin = new BazaarDataOrigin.ApiSnapshot(expiredGraceTs);
            var freshSnapshot = new ProductSnapshot<>(
                    List.of(),
                    List.of(BookFixtures.apiLevel(10.0, 50L, 1, expiredGraceTs)),
                    null,
                    null);
            eventBus.clearEvents();
            source.ingest(new ApiSnapshotEvent(Map.of(productId, freshSnapshot), expiredOrigin));

            PriceLevel<?> updatedLevel = BookAssertions.assertBestBid(registry.productData(productId), 10.0, 50L);
            BookAssertions.assertLevel(updatedLevel, 10.0, 50L, 1);
            assertEquals(expiredGraceTs, ApiSnapshotDataSource.getLastAppliedSnapshotTs());

            var updates = eventBus.emittedEvents(BazaarDataUpdateEvent.class);
            assertEquals(1, updates.size());
            assertTrue(updates.getFirst().affectsBook(productId));
        }
    }

    @Nested
    @DisplayName("Fill inference and summary non-churn")
    class FillInferenceAndSummaryNonChurn {
        @Test
        @DisplayName("infers fills on open orders only and skips closed orders")
        void infersFillsOnOpenOrdersOnlyAndSkipsClosedOrders() {
            MinecraftTestSupport.ensureSessionTimerStarted();
            long sessionStart = TimeUtil.getModInitEpochMs();
            long baseTs = Math.max(sessionStart + 10_000L, ApiSnapshotDataSource.getLastAppliedSnapshotTs() + 10_000L);

            String pidOpen = "ENCHANTED_SUGAR";
            conversions.seed(pidOpen, "Enchanted Sugar");

            Order openOrder = OrderFixtures.buyOrder(pidOpen, 10.0, 100, baseTs - 5_000L);
            Order closedOrder = OrderFixtures.buy(pidOpen).price(12.0).amount(50)
                    .placedAt(baseTs - 5_000L).filledAt(baseTs - 4_000L).build();
            seedOrders(openOrder, closedOrder);

            long seedTs = baseTs - 1_000L;
            var seedOrigin = new BazaarDataOrigin.ApiSnapshot(seedTs);
            BazaarDataRegistry.getOrCreate(pidOpen).apply(
                    PriceType.INSTASELL,
                    List.of(BookFixtures.apiLevel(10.0, 100L, 1, seedTs)),
                    seedOrigin,
                    BookCoverage.FULL,
                    BookFixtures.summary(seedOrigin).weightedPrice(10.0).totalVolume(100L).movingWeek(5_000L).totalOrders(1L).build());

            var origin = new BazaarDataOrigin.ApiSnapshot(baseTs);
            var openSnap = new ProductSnapshot<>(
                    List.of(),
                    List.of(BookFixtures.apiLevel(10.0, 40L, 1, baseTs)),
                    null,
                    BookFixtures.summary(origin).weightedPrice(10.0).totalVolume(40L).movingWeek(5_060L).totalOrders(1L).build());
            source.ingest(new ApiSnapshotEvent(Map.of(pidOpen, openSnap), origin));

            Order afterOpen = Order.findById(orders(), openOrder.id()).orElseThrow();
            assertEquals(60, afterOpen.filledAmount());
            assertInstanceOf(OrderStatus.Partial.class, afterOpen.status());
            assertEquals(closedOrder, Order.findById(orders(), closedOrder.id()).orElseThrow());

            var fillEvents = eventBus.emittedEvents(UserOrderEvent.PartiallyFilled.class);
            assertEquals(1, fillEvents.size());
            assertEquals(openOrder.id(), fillEvents.getFirst().getOrder().id());
            assertEquals(60, fillEvents.getFirst().getFilledDelta());
            assertEquals(baseTs, ApiSnapshotDataSource.getLastAppliedSnapshotTs());

            var updates = eventBus.emittedEvents(BazaarDataUpdateEvent.class);
            assertEquals(1, updates.size());
            assertTrue(updates.getFirst().affectsBook(pidOpen));
        }

        @Test
        @DisplayName("summary-only update emits summary-only BazaarDataUpdateEvent and advances watermark")
        void summaryOnlyUpdatesEmitSummaryOnlyAndAdvanceWatermark() {
            MinecraftTestSupport.ensureSessionTimerStarted();
            long sessionStart = TimeUtil.getModInitEpochMs();
            long baseTs = Math.max(sessionStart + 10_000L, ApiSnapshotDataSource.getLastAppliedSnapshotTs() + 10_000L);

            String pidSummary = "BOOSTER_COOKIE";
            long seedTs = baseTs - 1_000L;
            var seedOrigin = new BazaarDataOrigin.ApiSnapshot(seedTs);
            var summaryData = BazaarDataRegistry.getOrCreate(pidSummary);
            summaryData.apply(
                    PriceType.INSTABUY,
                    List.of(BookFixtures.apiLevel(20.0, 100L, 1, seedTs)),
                    seedOrigin,
                    BookCoverage.FULL,
                    BookFixtures.summary(seedOrigin).weightedPrice(20.0).totalVolume(100L).movingWeek(1_000L).totalOrders(1L).build());
            summaryData.apply(
                    PriceType.INSTASELL,
                    List.of(BookFixtures.apiLevel(18.0, 100L, 1, seedTs)),
                    seedOrigin,
                    BookCoverage.FULL,
                    BookFixtures.summary(seedOrigin).weightedPrice(18.0).totalVolume(100L).movingWeek(1_000L).totalOrders(1L).build());

            long summaryTickTs = baseTs + 1_000L;
            var summaryTickOrigin = new BazaarDataOrigin.ApiSnapshot(summaryTickTs);
            var pureSummarySnap = new ProductSnapshot<>(
                    List.of(BookFixtures.apiLevel(20.0, 100L, 1, summaryTickTs)),
                    List.of(BookFixtures.apiLevel(18.0, 100L, 1, summaryTickTs)),
                    BookFixtures.summary(summaryTickOrigin).weightedPrice(20.0).totalVolume(100L).movingWeek(3_000L).totalOrders(1L).build(),
                    BookFixtures.summary(summaryTickOrigin).weightedPrice(18.0).totalVolume(100L).movingWeek(3_000L).totalOrders(1L).build());
            source.ingest(new ApiSnapshotEvent(Map.of(pidSummary, pureSummarySnap), summaryTickOrigin));

            assertEquals(summaryTickTs, ApiSnapshotDataSource.getLastAppliedSnapshotTs());
            assertEquals(3_000L, registry.productData(pidSummary).summary(PriceType.INSTABUY).movingWeek());

            var updates = eventBus.emittedEvents(BazaarDataUpdateEvent.class);
            assertEquals(1, updates.size());
            assertTrue(updates.getFirst().getBookChangedProducts().isEmpty());
            assertEquals(Set.of(pidSummary), updates.getFirst().getSummaryChangedProducts());
        }
    }

    @Nested
    @DisplayName("Depth coverage boundaries")
    class DepthCoverageBoundaries {
        @Test
        @DisplayName("30-level Through evicts interior gaps while preserving 31st level; 29-level FULL evicts all unmentioned")
        void enforcesThroughVsFullDepthBoundaries() {
            long baseTs = Math.max(BASE_TIME_MS, ApiSnapshotDataSource.getLastAppliedSnapshotTs() + 10_000L);
            long seedTs = baseTs - 5_000L;
            var seedOrigin = new BazaarDataOrigin.ApiSnapshot(seedTs);

            String pid30 = "STOCK_OF_STONKS";
            String pid29 = "SUMMONING_EYE";
            conversions.seed(pid30, "Stock of Stonks");
            conversions.seed(pid29, "Summoning Eye");

            List<PriceLevel<BazaarDataOrigin.ApiSnapshot>> initialAsks = new ArrayList<>();
            List<PriceLevel<BazaarDataOrigin.ApiSnapshot>> initialBids = new ArrayList<>();
            for (int index = 0; index < 32; index++) {
                initialAsks.add(BookFixtures.apiLevel(10.0 + index, 50L, 1, seedTs));
                initialBids.add(BookFixtures.apiLevel(40.0 - index, 50L, 1, seedTs));
            }

            for (String productId : List.of(pid30, pid29)) {
                var data = BazaarDataRegistry.getOrCreate(productId);
                data.apply(PriceType.INSTABUY, initialAsks, seedOrigin, BookCoverage.FULL);
                data.apply(PriceType.INSTASELL, initialBids, seedOrigin, BookCoverage.FULL);
            }

            var origin = new BazaarDataOrigin.ApiSnapshot(baseTs);

            List<PriceLevel<BazaarDataOrigin.ApiSnapshot>> asks30 = new ArrayList<>();
            List<PriceLevel<BazaarDataOrigin.ApiSnapshot>> bids30 = new ArrayList<>();
            for (int index = 0; index < 29; index++) {
                asks30.add(BookFixtures.apiLevel(10.0 + index, 50L, 1, baseTs));
                bids30.add(BookFixtures.apiLevel(40.0 - index, 50L, 1, baseTs));
            }

            asks30.add(BookFixtures.apiLevel(40.0, 50L, 1, baseTs));
            bids30.add(BookFixtures.apiLevel(10.0, 50L, 1, baseTs));

            List<PriceLevel<BazaarDataOrigin.ApiSnapshot>> asks29 = new ArrayList<>();
            List<PriceLevel<BazaarDataOrigin.ApiSnapshot>> bids29 = new ArrayList<>();
            for (int index = 0; index < 29; index++) {
                asks29.add(BookFixtures.apiLevel(10.0 + index, 50L, 1, baseTs));
                bids29.add(BookFixtures.apiLevel(40.0 - index, 50L, 1, baseTs));
            }

            source.ingest(new ApiSnapshotEvent(
                    Map.of(
                            pid30, new ProductSnapshot<>(asks30, bids30, null, null),
                            pid29, new ProductSnapshot<>(asks29, bids29, null, null)),
                    origin));

            var asksAfter30 = registry.productData(pid30).tradableLevels(PriceType.INSTABUY);
            assertFalse(asksAfter30.containsKey(39.0), "Gap inside 30-level Through window must be evicted");
            assertTrue(asksAfter30.containsKey(41.0), "Level beyond 30-level Through boundary must be preserved");
            assertEquals(31, asksAfter30.size());

            var bidsAfter30 = registry.productData(pid30).tradableLevels(PriceType.INSTASELL);
            assertFalse(bidsAfter30.containsKey(11.0), "Gap inside 30-level Through bid window must be evicted");
            assertTrue(bidsAfter30.containsKey(9.0), "Bid beyond 30-level Through boundary must be preserved");
            assertEquals(31, bidsAfter30.size());

            var asksAfter29 = registry.productData(pid29).tradableLevels(PriceType.INSTABUY);
            var bidsAfter29 = registry.productData(pid29).tradableLevels(PriceType.INSTASELL);
            assertEquals(29, asksAfter29.size());
            assertEquals(29, bidsAfter29.size());
            assertFalse(asksAfter29.containsKey(41.0));
            assertFalse(bidsAfter29.containsKey(9.0));
        }
    }

    @Nested
    @DisplayName("Split-plane coalescing and shutdown")
    class SplitPlaneCoalescingAndShutdown {
        @Test
        @DisplayName("coalesces queued ingests into one render-thread settlement and posts only the latest event")
        void coalescesQueuedIngestsAndPostsLatestEvent() {
            minecraft.runTasksImmediately(false);
            long baseTs = Math.max(BASE_TIME_MS, ApiSnapshotDataSource.getLastAppliedSnapshotTs() + 10_000L);
            long coalescedBefore = ApiSnapshotDataSource.getCoalescedDeliveries();
            Generation marketGen = BazaarDataQuery.generation();
            Object stampBefore = marketGen.capture();

            var origin1 = new BazaarDataOrigin.ApiSnapshot(baseTs);
            var event1 = new ApiSnapshotEvent(Map.of(
                    "MITHRIL", new ProductSnapshot<>(
                            List.of(BookFixtures.apiLevel(10.0, 50L, 1, baseTs)),
                            List.of(),
                            null,
                            null)),
                    origin1);

            var origin2 = new BazaarDataOrigin.ApiSnapshot(baseTs + 1_000L);
            var event2 = new ApiSnapshotEvent(Map.of(
                    "GOLD_INGOT", new ProductSnapshot<>(
                            List.of(BookFixtures.apiLevel(20.0, 80L, 1, baseTs + 1_000L)),
                            List.of(),
                            BookFixtures.summary(origin2).weightedPrice(20.0).totalVolume(80L).movingWeek(1_000L).totalOrders(1L).build(),
                            null)),
                    origin2);

            source.ingest(event1);
            source.ingest(event2);

            assertEquals(1, minecraft.queuedTasks().size());
            assertEquals(coalescedBefore + 1, ApiSnapshotDataSource.getCoalescedDeliveries());
            assertTrue(ApiSnapshotDataSource.getLastSpliceNanos() >= 0L);
            // Pull generation advances immediately after splice; events and applied watermark wait for Render thread.
            assertFalse(marketGen.isCurrent(stampBefore));
            assertTrue(eventBus.emittedEvents(BazaarDataUpdateEvent.class).isEmpty());
            assertTrue(eventBus.emittedEvents(ApiSnapshotEvent.class).isEmpty());

            assertEquals(1, minecraft.drainTasks());

            var updates = eventBus.emittedEvents(BazaarDataUpdateEvent.class);
            assertEquals(1, updates.size());
            assertEquals(Set.of("MITHRIL", "GOLD_INGOT"), updates.getFirst().getBookChangedProducts());
            assertEquals(Set.of("GOLD_INGOT"), updates.getFirst().getSummaryChangedProducts());

            var snapshots = eventBus.emittedEvents(ApiSnapshotEvent.class);
            assertEquals(1, snapshots.size());
            assertSame(event2, snapshots.getFirst());
            assertEquals(baseTs + 1_000L, ApiSnapshotDataSource.getLastAppliedSnapshotTs());
        }

        @Test
        @DisplayName("onClientStopping discards pending settlement and ignores subsequent ingests")
        void onClientStoppingDiscardsPendingAndIgnoresSubsequentIngests() {
            minecraft.runTasksImmediately(false);
            long baseTs = Math.max(BASE_TIME_MS, ApiSnapshotDataSource.getLastAppliedSnapshotTs() + 10_000L);

            var event1 = new ApiSnapshotEvent(Map.of(
                    "MITHRIL", new ProductSnapshot<>(
                            List.of(BookFixtures.apiLevel(10.0, 50L, 1, baseTs)),
                            List.of(),
                            null,
                            null)),
                    new BazaarDataOrigin.ApiSnapshot(baseTs));
            source.ingest(event1);
            assertEquals(1, minecraft.queuedTasks().size());

            source.onClientStopping(minecraft.client());
            minecraft.drainTasks();

            assertTrue(eventBus.emittedEvents(BazaarDataUpdateEvent.class).isEmpty());
            assertTrue(eventBus.emittedEvents(ApiSnapshotEvent.class).isEmpty());

            var event2 = new ApiSnapshotEvent(Map.of(
                    "COAL", new ProductSnapshot<>(
                            List.of(BookFixtures.apiLevel(5.0, 100L, 1, baseTs + 1_000L)),
                            List.of(),
                            null,
                            null)),
                    new BazaarDataOrigin.ApiSnapshot(baseTs + 1_000L));
            source.ingest(event2);

            assertTrue(minecraft.queuedTasks().isEmpty());
            assertTrue(eventBus.emittedEvents(BazaarDataUpdateEvent.class).isEmpty());
            assertTrue(eventBus.emittedEvents(ApiSnapshotEvent.class).isEmpty());
        }

        @Test
        @DisplayName("no-op snapshot advances watermark and posts ApiSnapshotEvent without emitting BazaarDataUpdateEvent")
        void noopSnapshotAdvancesWatermarkWithoutUpdateEvent() {
            long baseTs = Math.max(BASE_TIME_MS, ApiSnapshotDataSource.getLastAppliedSnapshotTs() + 10_000L);
            var seedOrigin = new BazaarDataOrigin.ApiSnapshot(baseTs);
            BazaarDataRegistry.getOrCreate("MITHRIL").apply(
                    PriceType.INSTABUY,
                    List.of(BookFixtures.apiLevel(10.0, 50L, 1, baseTs)),
                    seedOrigin,
                    BookCoverage.FULL);

            var repeatOrigin = new BazaarDataOrigin.ApiSnapshot(baseTs + 1_000L);
            var repeatEvent = new ApiSnapshotEvent(Map.of(
                    "MITHRIL", new ProductSnapshot<>(
                            List.of(BookFixtures.apiLevel(10.0, 50L, 1, baseTs + 1_000L)),
                            List.of(),
                            null,
                            null)),
                    repeatOrigin);
            source.ingest(repeatEvent);

            assertEquals(baseTs + 1_000L, ApiSnapshotDataSource.getLastAppliedSnapshotTs());
            assertTrue(eventBus.emittedEvents(BazaarDataUpdateEvent.class).isEmpty());
            assertEquals(List.of(repeatEvent), eventBus.emittedEvents(ApiSnapshotEvent.class));
        }
    }
}
