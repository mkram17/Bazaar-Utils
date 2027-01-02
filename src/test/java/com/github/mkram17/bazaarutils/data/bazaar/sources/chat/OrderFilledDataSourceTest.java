package com.github.mkram17.bazaarutils.data.bazaar.sources.chat;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataQuery;
import com.github.mkram17.bazaarutils.data.bazaar.sources.OrderDataSourceTestBase;
import com.github.mkram17.bazaarutils.data.stored.ProfileFlagsStorage;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderChatEvent;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.testsupport.assertions.AuditAssertions;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderProgress;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderSlotPosition;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.UnitCount;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("OrderFilledDataSource — chat order fill resolution")
class OrderFilledDataSourceTest extends OrderDataSourceTestBase {

    @BeforeEach
    void registerSource() {
        conversions.seedDefaults();
        eventBus.register(new OrderFilledDataSource());
    }

    @Nested
    @DisplayName("Cross-session fill synthesis")
    class CrossSessionSynthesis {
        @Test
        @DisplayName("Untracked self fill synthesizes filled order without book mutation")
        void untrackedSelfFillSynthesizesWithoutBookMutation() {
            long t0 = BASE_TIME_MS;
            String soloId = "MITHRIL";
            String soloName = "Mithril";
            conversions.seed(soloId, soloName);
            profile.setCoop(false);

            eventBus.post(new OrderChatEvent.BuyOrderFilled(t0, soloName, 64, false));

            Order soloOrder = orders().stream()
                    .filter(order -> order.productId().equals(soloId))
                    .findFirst()
                    .orElseThrow();
            assertEquals(PriceInfo.Unknown.INSTANCE, soloOrder.price());
            assertEquals(OrderProgress.exact(64, 0), soloOrder.progress());
            assertEquals(OrderSlotPosition.Unknown.INSTANCE, soloOrder.slotPosition());
            assertEquals(OrderAttribution.Self.INSTANCE, soloOrder.attribution());
            assertInstanceOf(OrderStatus.Filled.class, soloOrder.status());
            assertTrue(BazaarDataQuery.product(soloId).isEmpty());
            assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Placed.class).size());
            assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Filled.class).size());
            assertTrue(eventBus.emittedEvents(BazaarDataUpdateEvent.class).isEmpty());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderFilledDataSource", "untracked-self-synthesis", "Synthesized untracked self fill 64x", soloOrder.id());
            AuditAssertions.assertDumpContains(
                    audit.plainBody(),
                    "OrderFilledDataSource -> Synthesized untracked self fill 64x",
                    "path: untracked-self-synthesis");
        }

        @Test
        @DisplayName("Untracked co-op fill marks profile observed co-op and synthesizes CoopPeer.UNKNOWN")
        void untrackedCoopFillMarksProfileAndSynthesizesPeer() {
            long t0 = BASE_TIME_MS;
            String coopId = "ENCHANTED_SUGAR";
            String coopName = "Enchanted Sugar";
            conversions.seed(coopId, coopName);

            eventBus.post(new OrderChatEvent.SellOfferFilled(t0 + 20L, coopName, 128, true));

            assertTrue(ProfileFlagsStorage.isKnownCoop(activeProfile()));
            Order coopOrder = orders().stream()
                    .filter(order -> order.productId().equals(coopId))
                    .findFirst()
                    .orElseThrow();
            assertEquals(PriceInfo.Unknown.INSTANCE, coopOrder.price());
            assertEquals(OrderAttribution.CoopPeer.UNKNOWN, coopOrder.attribution());
            assertTrue(BazaarDataQuery.product(coopId).isEmpty());
            assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Placed.class).size());
            assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Filled.class).size());
            assertTrue(eventBus.emittedEvents(BazaarDataUpdateEvent.class).isEmpty());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderFilledDataSource", "untracked-coop-synthesis", "Synthesized untracked co-op fill 128x", coopOrder.id());
            AuditAssertions.assertDumpContains(
                    audit.plainBody(),
                    "OrderFilledDataSource -> Synthesized untracked co-op fill 128x",
                    "path: untracked-coop-synthesis");
        }

        @Test
        @DisplayName("Subsequent untracked self fill on known co-op profile uses SelfInCoop")
        void untrackedSelfFillOnKnownCoopUsesSelfInCoop() {
            long t0 = BASE_TIME_MS;
            String coopId = "ENCHANTED_SUGAR";
            String coopName = "Enchanted Sugar";
            String knownCoopSelfId = "BOOSTER_COOKIE";
            String knownCoopSelfName = "Booster Cookie";
            conversions.seed(coopId, coopName);
            conversions.seed(knownCoopSelfId, knownCoopSelfName);

            eventBus.post(new OrderChatEvent.SellOfferFilled(t0 + 20L, coopName, 128, true));
            assertTrue(ProfileFlagsStorage.isKnownCoop(activeProfile()));

            eventBus.clearEvents();
            eventBus.post(new OrderChatEvent.BuyOrderFilled(t0 + 40L, knownCoopSelfName, 32, false));

            Order selfInCoopOrder = orders().stream()
                    .filter(order -> order.productId().equals(knownCoopSelfId))
                    .findFirst()
                    .orElseThrow();
            assertEquals(OrderAttribution.SelfInCoop.INSTANCE, selfInCoopOrder.attribution());

            assertEquals(2, audit.entries().size());
            AuditAssertions.assertEntry(
                    audit.entries().getFirst(), "OrderFilledDataSource", "untracked-self-synthesis", "Synthesized untracked self fill 32x", selfInCoopOrder.id());
        }
    }

    @Nested
    @DisplayName("Co-op and self attribution isolation")
    class CoopAndSelfAttributionIsolation {
        @Test
        @DisplayName("Co-op and self fills match only orders with compatible attribution")
        void coopAndSelfFillsIsolateByAttribution() {
            long t0 = BASE_TIME_MS;
            profile.setCoop(true);

            String productId = "ENCHANTED_GOLD";
            String productName = "Enchanted Gold";
            conversions.seed(productId, productName);

            Order selfOrder = OrderFixtures.withAttribution(
                    OrderFixtures.buyOrder(productId, 10.0, 100, t0 - 200L),
                    OrderAttribution.SelfInCoop.INSTANCE);
            Order peerOrder = OrderFixtures.buy(productId).price(10.0).amount(100).placedAt(t0 - 100L).coopPeer("Mate").build();
            seedOrders(selfOrder, peerOrder);

            // Co-op peer fill matches only CoopPeer (never steals earlier SelfInCoop)
            eventBus.post(new OrderChatEvent.BuyOrderFilled(t0, productName, 100, true));
            assertFalse(Order.findById(orders(), selfOrder.id()).orElseThrow().isFilled());
            assertTrue(Order.findById(orders(), peerOrder.id()).orElseThrow().isFilled());

            // Self fill matches only SelfInCoop
            eventBus.post(new OrderChatEvent.BuyOrderFilled(t0 + 10L, productName, 100, false));
            assertTrue(Order.findById(orders(), selfOrder.id()).orElseThrow().isFilled());

            assertEquals(2, audit.entries().size());
            AuditAssertions.assertEntry(
                    audit.entries().getFirst(), "OrderFilledDataSource", "match", "Filled 100x", selfOrder.id());
            AuditAssertions.assertEntry(
                    audit.entries().get(1), "OrderFilledDataSource", "match", "Filled 100x", peerOrder.id());
        }

        @Test
        @DisplayName("Already-filled CoopPeer does not suppress self fill synthesis")
        void filledCoopPeerDoesNotSuppressSelfSynthesis() {
            long t0 = BASE_TIME_MS;
            profile.setCoop(true);

            String dedupId = "ENCHANTED_DIAMOND";
            String dedupName = "Enchanted Diamond";
            conversions.seed(dedupId, dedupName);

            Order filledPeer = OrderFixtures.buy(dedupId).unknownPrice().unknownSlot().amount(50).placedAt(t0 - 50L).filledAt(t0 - 50L).attribution(OrderAttribution.CoopPeer.of("Mate")).build();
            seedOrders(filledPeer);

            eventBus.post(new OrderChatEvent.BuyOrderFilled(t0 + 20L, dedupName, 50, false));

            var dedupOrders = orders().stream()
                    .filter(order -> order.productId().equals(dedupId))
                    .toList();
            assertEquals(2, dedupOrders.size());
            assertTrue(dedupOrders.stream().anyMatch(order -> order.attribution().equals(OrderAttribution.SelfInCoop.INSTANCE)));

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderFilledDataSource", "untracked-self-synthesis", "Synthesized untracked self fill 50x", null);
        }
    }

    @Nested
    @DisplayName("Estimated fill promotion and deduplication")
    class EstimatedPromotionAndDedup {
        @Test
        @DisplayName("Estimated filled order promotes to exact confirmation without ghost order")
        void estimatedFilledPromotesToExact() {
            long t0 = BASE_TIME_MS;
            String productId = "ENCHANTED_REDSTONE";
            String productName = "Enchanted Redstone";
            conversions.seed(productId, productName);

            Order estimatedFilled = OrderFixtures.withProgress(
                    OrderFixtures.buyOrder(productId, 10.0, 64, t0 - 200L),
                    OrderProgress.predicted(64),
                    new OrderStatus.Filled(t0 - 100L));
            seedOrders(estimatedFilled);

            eventBus.post(new OrderChatEvent.BuyOrderFilled(t0, productName, 64, false));

            assertEquals(1, orders().size());
            Order promoted = orders().getFirst();
            assertEquals(estimatedFilled.id(), promoted.id());
            assertEquals(OrderProgress.exact(64, 0), promoted.progress());
            assertTrue(promoted.progress().isConfirmed());
            assertTrue(eventBus.allEvents().isEmpty());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderFilledDataSource", "confirm-estimated", "Confirmed fill 64x", promoted.id());
            AuditAssertions.assertDumpContains(
                    audit.plainBody(), "OrderFilledDataSource -> Confirmed fill 64x", "path: confirm-estimated");
        }

        @Test
        @DisplayName("Already confirmed filled order is a no-op")
        void alreadyConfirmedFilledIsNoop() {
            long t0 = BASE_TIME_MS;
            String productId = "ENCHANTED_QUARTZ";
            String productName = "Enchanted Quartz";
            conversions.seed(productId, productName);

            Order confirmed = OrderFixtures.buy(productId).price(10.0).amount(64).placedAt(t0 - 200L).filledAt(t0 - 100L).build();
            seedOrders(confirmed);

            eventBus.post(new OrderChatEvent.BuyOrderFilled(t0, productName, 64, false));

            assertEquals(1, orders().size());
            assertEquals(confirmed, orders().getFirst());
            assertTrue(BazaarDataQuery.product(productId).isEmpty());
            assertTrue(eventBus.allEvents().isEmpty());
            AuditAssertions.assertNoEntries(audit.entries());
        }

        @Test
        @DisplayName("Sequential fills drain matching siblings then no-op on third fill")
        void sequentialFillsDrainSiblingsThenNoop() {
            long t0 = BASE_TIME_MS;
            String productId = "JACOBS_TICKET";
            String productName = "Jacob's Ticket";
            conversions.seed(productId, productName);

            BookFixtures.product(productId).apiAt(t0 - 100L).bid(10.0, 200L, 2).seed();
            Order siblingA = OrderFixtures.buyOrder(productId, 10.0, 100, t0 - 300L);
            Order siblingB = OrderFixtures.buyOrder(productId, 10.0, 100, t0 - 200L);
            seedOrders(siblingA, siblingB);

            // 1st fill marks A Filled
            eventBus.post(new OrderChatEvent.BuyOrderFilled(t0, productName, 100, false));
            Order filledSiblingA = Order.findById(orders(), siblingA.id()).orElseThrow();
            assertTrue(filledSiblingA.isFilled() && filledSiblingA.progress().isConfirmed());
            assertInstanceOf(OrderStatus.Set.class, Order.findById(orders(), siblingB.id()).orElseThrow().status());
            var afterFirst = BazaarDataQuery.product(productId).orElseThrow().bids().at(10.0).orElseThrow();
            assertEquals(100L, afterFirst.totalVolume());
            assertEquals(1, afterFirst.orderCount());

            // 2nd fill advances to B cleanly
            eventBus.clearEvents();
            eventBus.post(new OrderChatEvent.BuyOrderFilled(t0 + 10L, productName, 100, false));
            Order filledSiblingB = Order.findById(orders(), siblingB.id()).orElseThrow();
            assertTrue(filledSiblingB.isFilled() && filledSiblingB.progress().isConfirmed());
            assertTrue(BazaarDataQuery.product(productId).orElseThrow().bids().at(10.0).isEmpty());
            assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Filled.class).size());

            // 3rd fill sees both confirmed filled and no-ops without duplicate synthesis or book mutation
            eventBus.clearEvents();
            eventBus.post(new OrderChatEvent.BuyOrderFilled(t0 + 20L, productName, 100, false));
            assertEquals(2, orders().size());
            assertTrue(eventBus.allEvents().isEmpty());

            assertEquals(2, audit.entries().size());
            AuditAssertions.assertEntry(
                    audit.entries().getFirst(), "OrderFilledDataSource", "match", "Filled 100x", siblingB.id());
            AuditAssertions.assertEntry(
                    audit.entries().get(1), "OrderFilledDataSource", "match", "Filled 100x", siblingA.id());
        }
    }

    @Nested
    @DisplayName("Book eviction and ahead-sibling inference")
    class BookEvictionAndInference {
        @Test
        @DisplayName("BUY fill evicts higher bids and infers ahead sibling")
        void buyFillEvictsHigherBidsAndInfersAheadSibling() {
            long t0 = BASE_TIME_MS;
            String productId = "ENCHANTED_EMERALD";
            String productName = "Enchanted Emerald";
            conversions.seed(productId, productName);

            var snap = new BazaarDataOrigin.ApiSnapshot(t0 - 100L);
            BookFixtures.product(productId).origin(snap)
                    .bid(12.0, 50L, 1)
                    .bid(10.0, 100L, 1)
                    .bid(8.0, 200L, 1)
                    .seed();

            Order aheadBuy = OrderFixtures.buyOrder(productId, 12.0, 50, t0 - 300L);
            Order targetBuy = OrderFixtures.buyOrder(productId, 10.0, 100, t0 - 200L);
            Order worseBuy = OrderFixtures.buyOrder(productId, 8.0, 200, t0 - 100L);
            seedOrders(aheadBuy, targetBuy, worseBuy);

            eventBus.post(new OrderChatEvent.BuyOrderFilled(t0, productName, 100, false));

            Order filledTargetBuy = Order.findById(orders(), targetBuy.id()).orElseThrow();
            assertTrue(filledTargetBuy.isFilled() && filledTargetBuy.progress().isConfirmed());
            Order inferredAhead = Order.findById(orders(), aheadBuy.id()).orElseThrow();
            assertTrue(inferredAhead.isFilled());
            assertEquals(OrderProgress.predicted(50), inferredAhead.progress());
            assertInstanceOf(OrderStatus.Set.class, Order.findById(orders(), worseBuy.id()).orElseThrow().status());

            var book = BazaarDataQuery.product(productId).orElseThrow();
            assertTrue(book.bids().at(12.0).isEmpty());
            assertTrue(book.bids().at(10.0).isEmpty());
            assertEquals(200L, book.bids().at(8.0).orElseThrow().totalVolume());

            assertEquals(2, eventBus.emittedEvents(UserOrderEvent.Filled.class).size());
            assertEquals(1, eventBus.emittedEvents(BazaarDataUpdateEvent.class).size());

            assertEquals(2, audit.entries().size());
            var inferredAudit = audit.entries().getFirst();
            assertEquals("FillInference", inferredAudit.source());
            assertEquals("Inferred fill +50x", inferredAudit.summary());
            assertNotNull(inferredAudit.order());
            assertEquals(aheadBuy.id(), inferredAudit.order().id());

            AuditAssertions.assertEntry(
                    audit.entries().get(1), "OrderFilledDataSource", "match", "Filled 100x", targetBuy.id());
            AuditAssertions.assertDumpContains(
                    audit.plainBody(), "OrderFilledDataSource -> Filled 100x", "path: match");
        }

        @Test
        @DisplayName("Truncated fill with unchanged overlay at target level still evicts ahead bids")
        void truncatedFillUnchangedOverlayStillEvictsAhead() {
            long t0 = BASE_TIME_MS;
            String truncId = "ENCHANTED_LAPIS_LAZULI";
            String truncName = "Enchanted Lapis Lazuli";
            conversions.seed(truncId, truncName);

            BookFixtures.product(truncId).apiAt(t0 - 100L).bid(12.0, 50L, 1).seed();
            // Snapshot >= FLY_GRACE_MS after t0 clears fly grace so Reconcile at 10.0 yields OverlayOutcome.UNCHANGED
            BookFixtures.product(truncId).apiAt(t0 + BazaarDataOrigin.ApiSnapshot.FLY_GRACE_MS).bid(10.0, 400L, 1).seed();

            Order truncAhead = OrderFixtures.buyOrder(truncId, 12.0, 50, t0 - 300L);
            Order truncTarget = OrderFixtures.withFill(
                    OrderFixtures.buyOrder(truncId, 10.0, 1_400, t0 - 200L),
                    UnitCount.fromItemWire(1_000, "1k"),
                    new OrderStatus.Partial(t0 - 150L, t0 - 150L));
            seedOrders(truncAhead, truncTarget);

            eventBus.post(new OrderChatEvent.BuyOrderFilled(t0, truncName, 1_400, false));

            Order filledTruncTarget = Order.findById(orders(), truncTarget.id()).orElseThrow();
            assertTrue(filledTruncTarget.isFilled() && filledTruncTarget.progress().isConfirmed());
            assertEquals(400L, BazaarDataQuery.product(truncId).orElseThrow().bids().at(10.0).orElseThrow().totalVolume());
            assertTrue(BazaarDataQuery.product(truncId).orElseThrow().bids().at(12.0).isEmpty());
            Order inferredTruncAhead = Order.findById(orders(), truncAhead.id()).orElseThrow();
            assertTrue(inferredTruncAhead.isFilled());
            assertEquals(OrderProgress.predicted(50), inferredTruncAhead.progress());

            assertEquals(2, audit.entries().size());
            AuditAssertions.assertEntry(
                    audit.entries().get(1), "OrderFilledDataSource", "match", "Filled 1400x", truncTarget.id());
        }

        @Test
        @DisplayName("SELL fill evicts lower asks and infers ahead sibling")
        void sellFillEvictsLowerAsksAndInfersAheadSibling() {
            long t0 = BASE_TIME_MS;
            String productId = "ENCHANTED_IRON";
            String productName = "Enchanted Iron";
            conversions.seed(productId, productName);

            var snap = new BazaarDataOrigin.ApiSnapshot(t0 - 100L);
            BookFixtures.product(productId).origin(snap)
                    .ask(8.0, 50L, 1)
                    .ask(10.0, 100L, 1)
                    .ask(12.0, 200L, 1)
                    .seed();

            Order aheadSell = OrderFixtures.sellOrder(productId, 8.0, 50, t0 - 300L);
            Order targetSell = OrderFixtures.sellOrder(productId, 10.0, 100, t0 - 200L);
            Order worseSell = OrderFixtures.sellOrder(productId, 12.0, 200, t0 - 100L);
            seedOrders(aheadSell, targetSell, worseSell);

            eventBus.post(new OrderChatEvent.SellOfferFilled(t0, productName, 100, false));

            Order filledTargetSell = Order.findById(orders(), targetSell.id()).orElseThrow();
            assertTrue(filledTargetSell.isFilled() && filledTargetSell.progress().isConfirmed());
            Order inferredAhead = Order.findById(orders(), aheadSell.id()).orElseThrow();
            assertTrue(inferredAhead.isFilled());
            assertEquals(OrderProgress.predicted(50), inferredAhead.progress());
            assertInstanceOf(OrderStatus.Set.class, Order.findById(orders(), worseSell.id()).orElseThrow().status());

            var book = BazaarDataQuery.product(productId).orElseThrow();
            assertTrue(book.asks().at(8.0).isEmpty());
            assertTrue(book.asks().at(10.0).isEmpty());
            assertEquals(200L, book.asks().at(12.0).orElseThrow().totalVolume());

            assertEquals(2, audit.entries().size());
            AuditAssertions.assertEntry(
                    audit.entries().get(1), "OrderFilledDataSource", "match", "Filled 100x", targetSell.id());
        }
    }
}
