package com.github.mkram17.bazaarutils.data.bazaar.sources.remote;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataRegistry;
import com.github.mkram17.bazaarutils.data.bazaar.book.BookCoverage;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductSnapshot;
import com.github.mkram17.bazaarutils.data.bazaar.book.remote.BazaarApiFetcher;
import com.github.mkram17.bazaarutils.data.bazaar.sources.OrderDataSourceTestBase;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataBatchUpdateEvent;
import com.github.mkram17.bazaarutils.events.bazaar.remote.ApiSnapshotEvent;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.assertions.BookAssertions;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.RequestFixtures;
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

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("ApiSnapshotDataSource — remote API snapshot application")
class ApiSnapshotDataSourceTest extends OrderDataSourceTestBase {
    private static final ProfileKey PROFILE = RequestFixtures.profile("MainProfile");

    @BeforeEach
    void registerSource() {
        conversions.seedDefaults();
        eventBus.register(new ApiSnapshotDataSource());
    }

    @AfterEach
    void resetTimer() {
        MinecraftTestSupport.resetSessionTimer();
    }

    @Nested
    @DisplayName("Fly-grace overlay protection")
    class FlyGraceOverlayProtection {
        @Test
        @DisplayName("Protects recent OrderPlaced overlay below 300ms and retires it at 300ms")
        void protectsOverlayWithin300msFlyGrace() {
            long baseTs = Math.max(BASE_TIME_MS, BazaarApiFetcher.getLastAppliedSnapshotTs() + 10_000L);
            String productId = "MITHRIL";

            BookFixtures.product(productId).apiAt(baseTs - 5_000L).bid(10.0, 50L, 1).seed();
            BazaarDataRegistry.getOrCreate(productId).updateOverlay(
                    PriceType.INSTASELL,
                    10.0,
                    ProductData.OverlayOp.place(100L),
                    new BazaarDataOrigin.OrderPlaced(baseTs));

            long withinGraceTs = baseTs + 299L;
            var withinOrigin = new BazaarDataOrigin.ApiSnapshot(withinGraceTs);
            var staleSnapshot = new ProductSnapshot<>(
                    List.of(),
                    List.of(BookFixtures.apiLevel(10.0, 50L, 1, withinGraceTs)),
                    null,
                    null);
            eventBus.post(new ApiSnapshotEvent(Map.of(productId, staleSnapshot), withinOrigin));

            PriceLevel<?> protectedLevel = BookAssertions.assertBestBid(registry.productData(productId), 10.0, 150L);
            BookAssertions.assertLevel(protectedLevel, 10.0, 150L, 2);
            assertEquals(withinGraceTs, BazaarApiFetcher.getLastAppliedSnapshotTs());

            long expiredGraceTs = baseTs + 300L;
            var expiredOrigin = new BazaarDataOrigin.ApiSnapshot(expiredGraceTs);
            var freshSnapshot = new ProductSnapshot<>(
                    List.of(),
                    List.of(BookFixtures.apiLevel(10.0, 50L, 1, expiredGraceTs)),
                    null,
                    null);
            eventBus.clearEvents();
            eventBus.post(new ApiSnapshotEvent(Map.of(productId, freshSnapshot), expiredOrigin));

            PriceLevel<?> updatedLevel = BookAssertions.assertBestBid(registry.productData(productId), 10.0, 50L);
            BookAssertions.assertLevel(updatedLevel, 10.0, 50L, 1);
            assertEquals(expiredGraceTs, BazaarApiFetcher.getLastAppliedSnapshotTs());

            var batches = eventBus.emittedEvents(BazaarDataBatchUpdateEvent.class);
            assertEquals(1, batches.size());
            assertTrue(batches.getFirst().affects(productId));
        }
    }

    @Nested
    @DisplayName("Fill inference, summary non-churn, and snapshot timestamp")
    class FillInferenceAndSnapshotTimestamp {
        @Test
        @DisplayName("Infers fills on open orders only and skips closed orders")
        void infersFillsOnOpenOrdersOnlyAndSkipsClosedOrders() {
            MinecraftTestSupport.ensureSessionTimerStarted();
            long sessionStart = TimeUtil.getModInitEpochMs();
            long baseTs = Math.max(sessionStart + 10_000L, BazaarApiFetcher.getLastAppliedSnapshotTs() + 10_000L);

            String pidOpen = "ENCHANTED_SUGAR";
            conversions.seed(pidOpen, "Enchanted Sugar");

            Order openOrder = OrderFixtures.buyOrder(pidOpen, 10.0, 100, baseTs - 5_000L);
            Order closedOrder = OrderFixtures.buy(pidOpen).price(12.0).amount(50).placedAt(baseTs - 5_000L).filledAt(baseTs - 4_000L).build();
            orderStore.seed(PROFILE, openOrder, closedOrder);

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
            eventBus.post(new ApiSnapshotEvent(Map.of(pidOpen, openSnap), origin));

            Order afterOpen = Order.findById(orderStore.orders(PROFILE), openOrder.id()).orElseThrow();
            assertEquals(60, afterOpen.filledAmount());
            assertInstanceOf(OrderStatus.Partial.class, afterOpen.status());
            assertEquals(closedOrder, Order.findById(orderStore.orders(PROFILE), closedOrder.id()).orElseThrow());

            var fillEvents = eventBus.emittedEvents(UserOrderEvent.PartiallyFilled.class);
            assertEquals(1, fillEvents.size());
            assertEquals(openOrder.id(), fillEvents.getFirst().getOrder().id());
            assertEquals(60, fillEvents.getFirst().getFilledDelta());
            assertEquals(baseTs, BazaarApiFetcher.getLastAppliedSnapshotTs());

            var batches = eventBus.emittedEvents(BazaarDataBatchUpdateEvent.class);
            assertEquals(1, batches.size());
            assertTrue(batches.getFirst().affects(pidOpen));
        }

        @Test
        @DisplayName("Summary-only updates remain non-churn and advance snapshot timestamp")
        void summaryOnlyUpdatesRemainNonChurnAndAdvanceSnapshotTimestamp() {
            MinecraftTestSupport.ensureSessionTimerStarted();
            long sessionStart = TimeUtil.getModInitEpochMs();
            long baseTs = Math.max(sessionStart + 10_000L, BazaarApiFetcher.getLastAppliedSnapshotTs() + 10_000L);

            String pidChanged = "ENCHANTED_SUGAR";
            String pidSummary = "BOOSTER_COOKIE";
            conversions.seed(pidChanged, "Enchanted Sugar");

            long seedTs = baseTs - 1_000L;
            var seedOrigin = new BazaarDataOrigin.ApiSnapshot(seedTs);
            BazaarDataRegistry.getOrCreate(pidChanged).apply(
                    PriceType.INSTASELL,
                    List.of(BookFixtures.apiLevel(10.0, 100L, 1, seedTs)),
                    seedOrigin,
                    BookCoverage.FULL,
                    BookFixtures.summary(seedOrigin).weightedPrice(10.0).totalVolume(100L).movingWeek(5_000L).totalOrders(1L).build());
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

            var origin = new BazaarDataOrigin.ApiSnapshot(baseTs);
            var changedSnap = new ProductSnapshot<>(
                    List.of(),
                    List.of(BookFixtures.apiLevel(10.0, 40L, 1, baseTs)),
                    null,
                    BookFixtures.summary(origin).weightedPrice(10.0).totalVolume(40L).movingWeek(5_060L).totalOrders(1L).build());
            var summaryOnlySnap = new ProductSnapshot<>(
                    List.of(BookFixtures.apiLevel(20.0, 100L, 1, baseTs)),
                    List.of(BookFixtures.apiLevel(18.0, 100L, 1, baseTs)),
                    BookFixtures.summary(origin).weightedPrice(20.0).totalVolume(100L).movingWeek(2_000L).totalOrders(1L).build(),
                    BookFixtures.summary(origin).weightedPrice(18.0).totalVolume(100L).movingWeek(2_000L).totalOrders(1L).build());
            eventBus.post(new ApiSnapshotEvent(
                    Map.of(pidChanged, changedSnap, pidSummary, summaryOnlySnap), origin));

            assertEquals(2_000L, registry.productData(pidSummary).summary(PriceType.INSTABUY).movingWeek());
            assertEquals(baseTs, BazaarApiFetcher.getLastAppliedSnapshotTs());
            var batches = eventBus.emittedEvents(BazaarDataBatchUpdateEvent.class);
            assertEquals(1, batches.size());
            assertTrue(batches.getFirst().affects(pidChanged));
            assertFalse(batches.getFirst().affects(pidSummary));

            eventBus.clearEvents();
            long summaryTickTs = baseTs + 5_000L;
            var summaryTickOrigin = new BazaarDataOrigin.ApiSnapshot(summaryTickTs);
            var pureSummarySnap = new ProductSnapshot<>(
                    List.of(BookFixtures.apiLevel(20.0, 100L, 1, summaryTickTs)),
                    List.of(BookFixtures.apiLevel(18.0, 100L, 1, summaryTickTs)),
                    BookFixtures.summary(summaryTickOrigin).weightedPrice(20.0).totalVolume(100L).movingWeek(3_000L).totalOrders(1L).build(),
                    BookFixtures.summary(summaryTickOrigin).weightedPrice(18.0).totalVolume(100L).movingWeek(3_000L).totalOrders(1L).build());
            eventBus.post(new ApiSnapshotEvent(Map.of(pidSummary, pureSummarySnap), summaryTickOrigin));

            assertEquals(summaryTickTs, BazaarApiFetcher.getLastAppliedSnapshotTs());
            assertEquals(3_000L, registry.productData(pidSummary).summary(PriceType.INSTABUY).movingWeek());
            assertTrue(eventBus.emittedEvents(BazaarDataBatchUpdateEvent.class).isEmpty());
        }
    }

    @Nested
    @DisplayName("Depth coverage boundaries")
    class DepthCoverageBoundaries {
        @Test
        @DisplayName("30-level Through evicts interior gaps while preserving 31st level; 29-level FULL evicts all unmentioned")
        void enforcesThroughVsFullDepthBoundaries() {
            long baseTs = Math.max(BASE_TIME_MS, BazaarApiFetcher.getLastAppliedSnapshotTs() + 10_000L);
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

            eventBus.post(new ApiSnapshotEvent(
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
}
