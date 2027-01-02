package com.github.mkram17.bazaarutils.data.bazaar.sources.chat;

import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.RenderedOrdersAPI;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataQuery;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequestBuffer;
import com.github.mkram17.bazaarutils.data.bazaar.sources.OrderDataSourceTestBase;
import com.github.mkram17.bazaarutils.data.bazaar.sources.gui.OrdersScreenDataSource;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderChatEvent;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.testsupport.assertions.AuditAssertions;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.RequestFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderProgress;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.UnitCount;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("OrderClaimedDataSource — chat claim resolution")
class OrderClaimedDataSourceTest extends OrderDataSourceTestBase {

    @BeforeEach
    void registerSource() {
        conversions.seedDefaults();
        eventBus.register(new OrderClaimedDataSource());
        eventBus.register(new RenderedOrdersAPI());
    }

    @Nested
    @DisplayName("Rendered snapshot claim cap and screen tombstones")
    class RenderedSnapshotClaimCap {
        @Test
        @DisplayName("Stale rendered snapshot claim caps at rendered amount")
        void staleRenderedSnapshotCapsClaimAmount() {
            long t0 = BASE_TIME_MS;
            String productId = "ENCHANTED_SUGAR";
            String productName = "Enchanted Sugar";
            conversions.seed(productId, productName);

            // 1,024x order had 96 filled when Manage Orders opened, then finished filling to 1,024 via chat.
            Order order = OrderFixtures.buy(productId).price(10.0).amount(1_024).placedAt(t0 - 200L).filledAt(t0 - 50L).build();
            seedOrders(order);
            screen.bindRenderedOrder(10, order);
            var claimReq = RequestFixtures.claim(order).projected(96).at(t0).build();
            assertTrue(outbox.submit(activeProfile(), claimReq));

            eventBus.post(new OrderChatEvent.BuyOrderClaimed(t0 + 20L, productName, 96, 960.0, 10.0));

            assertEquals(1, orders().size());
            Order after = orders().getFirst();
            assertEquals(96, after.claimedAmount());
            assertEquals(1_024, after.filledAmount());
            assertEquals(928, after.unclaimedFilled());
            assertTrue(after.isActionable());
            assertInstanceOf(OrderStatus.Filled.class, after.status());

            assertTrue(Order.findById(screen.renderedOrders().orders(), order.id()).isPresent());
            assertTrue(BazaarDataQuery.product(productId).isEmpty());
            var claimedEvents = eventBus.emittedEvents(UserOrderEvent.Claimed.class);
            assertEquals(1, claimedEvents.size());
            assertEquals(96, claimedEvents.getFirst().getClaimedDelta());
            assertTrue(eventBus.emittedEvents(BazaarDataUpdateEvent.class).isEmpty());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderClaimedDataSource", "request", "Claimed +96x", order.id());
            AuditAssertions.assertDumpContains(
                    audit.plainBody(), "OrderClaimedDataSource -> Claimed +96x", "path: request");
        }

        @Test
        @DisplayName("Screen-reconciled tombstone skips double chat claim")
        void screenReconciledTombstoneSkipsDoubleClaim() {
            long t0 = BASE_TIME_MS;
            String productId = "ENCHANTED_MITHRIL";
            String productName = "Enchanted Mithril";
            conversions.seed(productId, productName);

            Order order = OrderFixtures.buy(productId).price(10.0).amount(64).placedAt(t0 - 200L).filledAt(t0 - 100L).build();
            seedOrders(order);
            screen.bindRenderedOrder(10, order);
            var request = RequestFixtures.claim(order).projected(64).at(t0).build();
            assertTrue(outbox.submit(activeProfile(), request));

            OrderRequestAPI.reconcile(
                    activeProfile(),
                    request.id(),
                    new BazaarDataOrigin.OrdersScreen(t0 + 10L, "scr-claim"),
                    OrdersScreenDataSource.class);

            eventBus.post(new OrderChatEvent.BuyOrderClaimed(t0 + 20L, productName, 64, 640.0, 10.0));

            assertEquals(1, orders().size());
            assertEquals(0, orders().getFirst().claimedAmount());
            assertTrue(Order.findById(screen.renderedOrders().orders(), order.id()).isPresent());
            assertTrue(eventBus.allEvents().isEmpty());
            assertTrue(outbox.buffer().tombstones(activeProfile()).isEmpty());
            AuditAssertions.assertNoEntries(audit.entries());
        }
    }

    @Nested
    @DisplayName("Terminal and partial claims")
    class TerminalAndPartialClaims {
        @Test
        @DisplayName("Full claim on filled SELL transitions terminal and projects removal")
        void fullClaimOnFilledSellTransitionsTerminal() {
            long t0 = BASE_TIME_MS;
            String sellId = "BOOSTER_COOKIE";
            String sellName = "Booster Cookie";
            conversions.seed(sellId, sellName);

            Order sellOrder = OrderFixtures.sell(sellId).price(20.0).amount(64).placedAt(t0 - 200L).filledAt(t0 - 100L).build();
            seedOrders(sellOrder);
            screen.bindRenderedOrder(10, sellOrder);
            var sellReq = RequestFixtures.claim(sellOrder).projected(64).at(t0).build();
            assertTrue(outbox.submit(activeProfile(), sellReq));

            eventBus.post(new OrderChatEvent.SellOfferClaimed(t0 + 10L, sellName, 64, 1_264.0, 20.0));
            eventBus.emittedEvents(UserOrderEvent.Claimed.class).forEach(eventBus::post);

            assertTrue(Order.findById(orders(), sellOrder.id()).isEmpty());
            assertTrue(Order.findById(screen.renderedOrders().orders(), sellOrder.id()).isEmpty());
            assertTrue(outbox.buffer().pending(activeProfile()).isEmpty());
            var sellTombstones = outbox.buffer().tombstones(activeProfile());
            assertEquals(1, sellTombstones.size());
            assertEquals(OrderClaimedDataSource.class, sellTombstones.getFirst().source());
            assertTrue(BazaarDataQuery.product(sellId).isEmpty());
            var sellEvents = eventBus.emittedEvents(UserOrderEvent.Claimed.class);
            assertEquals(1, sellEvents.size());
            assertInstanceOf(OrderStatus.Claimed.class, sellEvents.getFirst().getOrder().status());
            assertTrue(eventBus.emittedEvents(BazaarDataUpdateEvent.class).isEmpty());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderClaimedDataSource", "request", "Claimed +64x", sellOrder.id());
        }

        @Test
        @DisplayName("Full claim on expired filled BUY transitions terminal and projects removal")
        void fullClaimOnExpiredFilledBuyTransitionsTerminal() {
            long t0 = BASE_TIME_MS;
            String expId = "SUMMONING_EYE";
            String expName = "Summoning Eye";
            conversions.seed(expId, expName);

            Order expiredFilled = OrderFixtures.buy(expId).price(10.0).amount(64).fill(64).placedAt(t0 - 500L).expiredAt(t0 - 100L).build();
            seedOrders(expiredFilled);
            screen.bindRenderedOrder(10, expiredFilled);

            eventBus.post(new OrderChatEvent.BuyOrderClaimed(t0 + 20L, expName, 64, 640.0, 10.0));
            eventBus.emittedEvents(UserOrderEvent.Claimed.class).forEach(eventBus::post);

            assertTrue(orders().isEmpty());
            assertTrue(Order.findById(screen.renderedOrders().orders(), expiredFilled.id()).isEmpty());
            var expEvents = eventBus.emittedEvents(UserOrderEvent.Claimed.class);
            assertEquals(1, expEvents.size());
            assertInstanceOf(OrderStatus.Claimed.class, expEvents.getFirst().getOrder().status());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderClaimedDataSource", "fallback", "Claimed +64x", expiredFilled.id());
            AuditAssertions.assertDumpContains(
                    audit.plainBody(), "OrderClaimedDataSource -> Claimed +64x", "path: fallback");
        }

        @Test
        @DisplayName("Partial inventory claim keeps BUY order actionable")
        void partialInventoryClaimKeepsBuyActionable() {
            long t0 = BASE_TIME_MS;
            String productId = "ENCHANTED_DIAMOND";
            String productName = "Enchanted Diamond";
            conversions.seed(productId, productName);

            Order partialBuy = OrderFixtures.buy(productId).price(10.0).amount(100).partiallyFilled(64, t0 - 100L).placedAt(t0 - 200L).build();
            seedOrders(partialBuy);
            screen.bindRenderedOrder(10, partialBuy);

            eventBus.post(new OrderChatEvent.BuyOrderClaimed(t0, productName, 32, 320.0, 10.0));

            assertEquals(1, orders().size());
            Order after = orders().getFirst();
            assertEquals(32, after.claimedAmount());
            assertEquals(64, after.filledAmount());
            assertTrue(after.isActionable());
            assertInstanceOf(OrderStatus.Partial.class, after.status());
            assertTrue(Order.findById(screen.renderedOrders().orders(), partialBuy.id()).isPresent());
            assertTrue(BazaarDataQuery.product(productId).isEmpty());
            assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Claimed.class).size());
            assertTrue(eventBus.emittedEvents(BazaarDataUpdateEvent.class).isEmpty());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderClaimedDataSource", "fallback", "Claimed +32x", partialBuy.id());
        }
    }

    @Nested
    @DisplayName("Truncated fill truth reconciliation")
    class TruncatedFillTruthReconciliation {
        @Test
        @DisplayName("Exact claim exceeding truncated fill advances fill and reconciles book")
        void exactClaimExceedingTruncatedFillReconcilesBook() {
            long t0 = BASE_TIME_MS;
            String gapId = "ENCHANTED_COBBLESTONE";
            String gapName = "Enchanted Cobblestone";
            conversions.seed(gapId, gapName);
            BookFixtures.product(gapId).apiAt(t0 - 100L).bid(10.0, 600L, 1).seed();

            // Truncated(1_400, "1.4k") + exact claim 1_472 -> fillGap = 72, book decremented by 72
            Order gapOrder = OrderFixtures.withFill(
                    OrderFixtures.buyOrder(gapId, 10.0, 2_000, t0 - 200L),
                    UnitCount.fromItemWire(1_400, "1.4k"),
                    new OrderStatus.Partial(t0 - 150L, t0 - 150L));
            seedOrders(gapOrder);

            eventBus.post(new OrderChatEvent.BuyOrderClaimed(t0, gapName, 1_472, 14_720.0, 10.0));

            Order afterGap = Order.findById(orders(), gapOrder.id()).orElseThrow();
            assertEquals(OrderProgress.exact(1_472, 1_472), afterGap.progress());
            assertEquals(1_472, afterGap.filledAmount());
            assertEquals(528L, BazaarDataQuery.product(gapId).orElseThrow().bids().at(10.0).orElseThrow().totalVolume());
            assertEquals(1, eventBus.emittedEvents(UserOrderEvent.PartiallyFilled.class).size());
            assertEquals(72, eventBus.emittedEvents(UserOrderEvent.PartiallyFilled.class).getFirst().getFilledDelta());
            assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Claimed.class).size());
            assertEquals(1, eventBus.emittedEvents(BazaarDataUpdateEvent.class).size());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderClaimedDataSource", "fallback", "Claimed +1472x", gapOrder.id());
        }

        @Test
        @DisplayName("Exact claim inside truncated band does not regress fill or touch book")
        void exactClaimInsideTruncatedBandAvoidsRegression() {
            long t0 = BASE_TIME_MS;
            String noRegId = "ENCHANTED_REDSTONE";
            String noRegName = "Enchanted Redstone";
            conversions.seed(noRegId, noRegName);

            // Truncated(1_400, "1.4k") + exact claim 1_380 (inside [1_350..1_449]) -> no fill regression, zero book mod
            Order noRegOrder = OrderFixtures.withFill(
                    OrderFixtures.buyOrder(noRegId, 10.0, 2_000, t0 - 200L),
                    UnitCount.fromItemWire(1_400, "1.4k"),
                    new OrderStatus.Partial(t0 - 150L, t0 - 150L));
            seedOrders(noRegOrder);

            eventBus.post(new OrderChatEvent.BuyOrderClaimed(t0 + 10L, noRegName, 1_380, 13_800.0, 10.0));

            Order afterNoReg = Order.findById(orders(), noRegOrder.id()).orElseThrow();
            assertEquals(OrderProgress.exact(1_380, 1_380), afterNoReg.progress());
            assertTrue(BazaarDataQuery.product(noRegId).isEmpty());
            assertTrue(eventBus.emittedEvents(UserOrderEvent.PartiallyFilled.class).isEmpty());
            assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Claimed.class).size());
            assertTrue(eventBus.emittedEvents(BazaarDataUpdateEvent.class).isEmpty());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderClaimedDataSource", "fallback", "Claimed +1380x", noRegOrder.id());
        }

        @Test
        @DisplayName("Exact claim matching estimated fill promotes to exact and reconciles book")
        void exactClaimMatchingEstimatedFillPromotesToExact() {
            long t0 = BASE_TIME_MS;
            String promoId = "ENCHANTED_LAPIS_LAZULI";
            String promoName = "Enchanted Lapis Lazuli";
            conversions.seed(promoId, promoName);
            BookFixtures.product(promoId).apiAt(t0 - 100L).bid(10.0, 570L, 1).seed();

            // Predicted(1_447) over truncated(1_400) + exact claim 1_447 -> promotes to exact(1_447, 1_447).
            // Because effectiveFill is exact while predicted, OrderSettlement skips Reconcile (book stays 570L).
            Order promoOrder = OrderFixtures.withProgress(
                    OrderFixtures.buyOrder(promoId, 10.0, 2_000, t0 - 200L),
                    new OrderProgress(UnitCount.fromItemWire(1_400, "1.4k"), UnitCount.ZERO, 1_447),
                    new OrderStatus.Partial(t0 - 150L, t0 - 150L));
            seedOrders(promoOrder);

            eventBus.post(new OrderChatEvent.BuyOrderClaimed(t0 + 20L, promoName, 1_447, 14_470.0, 10.0));

            Order afterPromo = Order.findById(orders(), promoOrder.id()).orElseThrow();
            assertEquals(OrderProgress.exact(1_447, 1_447), afterPromo.progress());
            assertEquals(570L, BazaarDataQuery.product(promoId).orElseThrow().bids().at(10.0).orElseThrow().totalVolume());
            assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Claimed.class).size());
            assertTrue(eventBus.emittedEvents(BazaarDataUpdateEvent.class).isEmpty());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderClaimedDataSource", "fallback", "Claimed +1447x", promoOrder.id());
        }

        @Test
        @DisplayName("Exact claim below estimated fill upgrades baseline while preserving estimate")
        void exactClaimBelowEstimatedUpgradesBaselineOnly() {
            long t0 = BASE_TIME_MS;
            String baseId = "ENCHANTED_QUARTZ";
            String baseName = "Enchanted Quartz";
            conversions.seed(baseId, baseName);

            // Estimated(1_500, Truncated(1_400)) + exact claim 1_447 -> upgrades baseline to Exact(1_447), keeps estimate 1_500
            Order baseOrder = OrderFixtures.withProgress(
                    OrderFixtures.buyOrder(baseId, 10.0, 2_000, t0 - 200L),
                    new OrderProgress(UnitCount.fromItemWire(1_400, "1.4k"), UnitCount.ZERO, 1_500),
                    new OrderStatus.Partial(t0 - 150L, t0 - 150L));
            seedOrders(baseOrder);

            eventBus.post(new OrderChatEvent.BuyOrderClaimed(t0 + 30L, baseName, 1_447, 14_470.0, 10.0));

            Order afterBase = Order.findById(orders(), baseOrder.id()).orElseThrow();
            assertEquals(
                    new OrderProgress(UnitCount.exact(1_447), UnitCount.exact(1_447), 1_500),
                    afterBase.progress());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderClaimedDataSource", "fallback", "Claimed +1447x", baseOrder.id());
        }
    }

    @Nested
    @DisplayName("Fallback matching and sequential claims")
    class FallbackAndSequentialClaims {
        @Test
        @DisplayName("Even displayed 10k price uses ±0.5 half-even tolerance on fallback")
        void evenDisplayedPriceUsesHalfEvenTolerance() {
            long t0 = BASE_TIME_MS;
            String evenId = "RECOMBOBULATOR_3000";
            String evenName = "Recombobulator 3000";
            conversions.seed(evenId, evenName);

            // Even displayed 10,000.0 (±0.5): matches 10,000.4, rejects 10,000.6
            Order matchEven = OrderFixtures.buy(evenId).price(10_000.4).amount(10).placedAt(t0 - 200L).filledAt(t0 - 100L).build();
            Order rejectEven = OrderFixtures.buy(evenId).price(10_000.6).amount(10).placedAt(t0 - 200L).filledAt(t0 - 100L).build();
            seedOrders(rejectEven, matchEven);

            eventBus.post(new OrderChatEvent.BuyOrderClaimed(t0, evenName, 10, 100_000.0, 10_000.0));

            assertTrue(Order.findById(orders(), matchEven.id()).isEmpty());
            assertTrue(Order.findById(orders(), rejectEven.id()).isPresent());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderClaimedDataSource", "fallback", "Claimed +10x", matchEven.id());
        }

        @Test
        @DisplayName("Odd displayed 10k price uses ±0.4 half-even tolerance on fallback")
        void oddDisplayedPriceUsesHalfEvenTolerance() {
            long t0 = BASE_TIME_MS;
            String oddId = "FIRST_MASTER_STAR";
            String oddName = "First Master Star";
            conversions.seed(oddId, oddName);

            // Odd displayed 10,001.0 (±0.4): matches 10,000.6, rejects 10,000.5
            Order matchOdd = OrderFixtures.buy(oddId).price(10_000.6).amount(10).placedAt(t0 - 200L).filledAt(t0 - 100L).build();
            Order rejectOdd = OrderFixtures.buy(oddId).price(10_000.5).amount(10).placedAt(t0 - 200L).filledAt(t0 - 100L).build();
            seedOrders(rejectOdd, matchOdd);

            eventBus.post(new OrderChatEvent.BuyOrderClaimed(t0 + 10L, oddName, 10, 100_010.0, 10_001.0));

            assertTrue(Order.findById(orders(), matchOdd.id()).isEmpty());
            assertTrue(Order.findById(orders(), rejectOdd.id()).isPresent());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderClaimedDataSource", "fallback", "Claimed +10x", matchOdd.id());
        }

        @Test
        @DisplayName("Stale pending target falls back to matching live order")
        void stalePendingTargetFallsBackToLiveOrder() {
            long t0 = BASE_TIME_MS;
            String fbId = "ENCHANTED_HAY_BALE";
            String fbName = "Enchanted Hay Bale";
            conversions.seed(fbId, fbName);

            Order staleTarget = OrderFixtures.buy(fbId).price(10.0).amount(64).placedAt(t0 - 300L).filledAt(t0 - 200L).build();
            Order liveFallback = OrderFixtures.buy(fbId).price(10.0).amount(64).placedAt(t0 - 200L).filledAt(t0 - 100L).build();
            seedOrders(staleTarget);
            var reqFb = RequestFixtures.claim(staleTarget).projected(64).at(t0).build();
            assertTrue(outbox.submit(activeProfile(), reqFb));
            seedOrders(liveFallback);
            screen.bindRenderedOrder(10, liveFallback);

            eventBus.post(new OrderChatEvent.BuyOrderClaimed(t0 + 10L, fbName, 64, 640.0, 10.0));
            eventBus.emittedEvents(UserOrderEvent.Claimed.class).forEach(eventBus::post);

            assertTrue(Order.findById(orders(), liveFallback.id()).isEmpty());
            assertTrue(Order.findById(screen.renderedOrders().orders(), liveFallback.id()).isEmpty());
            assertTrue(outbox.buffer().pending(activeProfile()).isEmpty());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderClaimedDataSource", "stale-request-fallback", "Claimed +64x", liveFallback.id());
            AuditAssertions.assertDumpContains(
                    audit.plainBody(), "OrderClaimedDataSource -> Claimed +64x", "path: stale-request-fallback");
        }

        @Test
        @DisplayName("Stale pending target without fallback discards orphaned request cleanly")
        void stalePendingTargetWithoutFallbackDiscards() {
            long t0 = BASE_TIME_MS;
            String discId = "ENCHANTED_GOLD";
            String discName = "Enchanted Gold";
            conversions.seed(discId, discName);

            Order orphanTarget = OrderFixtures.buy(discId).price(15.0).amount(32).placedAt(t0 - 200L).filledAt(t0 - 100L).build();
            seedOrders(orphanTarget);
            var reqDisc = RequestFixtures.claim(orphanTarget).projected(32).at(t0 + 20L).build();
            assertTrue(outbox.submit(activeProfile(), reqDisc));
            seedOrders();

            eventBus.post(new OrderChatEvent.BuyOrderClaimed(t0 + 30L, discName, 32, 480.0, 15.0));

            assertTrue(orders().isEmpty());
            assertTrue(outbox.buffer().pending(activeProfile()).isEmpty());
            var outcomes = outbox.buffer().outcomes();
            assertTrue(outcomes.stream().anyMatch(outcome -> outcome.request().id().equals(reqDisc.id())
                    && outcome.kind() instanceof OrderRequestBuffer.OutcomeKind.Discarded));
            assertTrue(eventBus.allEvents().isEmpty());
            AuditAssertions.assertNoEntries(audit.entries());
        }

        @Test
        @DisplayName("Sequential partial claims advance without same-source tombstone drop")
        void sequentialPartialClaimsAdvanceCleanly() {
            long t0 = BASE_TIME_MS;
            String productId = "ENCHANTED_IRON";
            String productName = "Enchanted Iron";
            conversions.seed(productId, productName);

            Order order = OrderFixtures.buy(productId).price(10.0).amount(1_024).placedAt(t0 - 200L).filledAt(t0 - 100L).build();
            seedOrders(order);
            screen.bindRenderedOrder(10, order);

            // First +64 claim via request (leaves same-source tombstone in OrderClaimedDataSource)
            var req1 = RequestFixtures.claim(order).projected(64).at(t0).build();
            assertTrue(outbox.submit(activeProfile(), req1));
            eventBus.post(new OrderChatEvent.BuyOrderClaimed(t0 + 10L, productName, 64, 640.0, 10.0));

            Order after1 = Order.findById(orders(), order.id()).orElseThrow();
            assertEquals(64, after1.claimedAmount());

            // Second +64 claim right away must not be dropped by the first claim's same-source tombstone
            eventBus.post(new OrderChatEvent.BuyOrderClaimed(t0 + 20L, productName, 64, 640.0, 10.0));

            Order after2 = Order.findById(orders(), order.id()).orElseThrow();
            assertEquals(128, after2.claimedAmount());
            assertEquals(2, eventBus.emittedEvents(UserOrderEvent.Claimed.class).size());
            assertTrue(Order.findById(screen.renderedOrders().orders(), order.id()).isPresent());

            var entries = audit.entries();
            assertEquals(2, entries.size());
            AuditAssertions.assertEntry(
                    entries.getFirst(), "OrderClaimedDataSource", "fallback", "Claimed +64x", order.id());
            AuditAssertions.assertEntry(
                    entries.get(1), "OrderClaimedDataSource", "request", "Claimed +64x", order.id());
        }
    }
}
