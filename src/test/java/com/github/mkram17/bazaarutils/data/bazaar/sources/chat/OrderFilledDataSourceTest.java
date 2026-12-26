package com.github.mkram17.bazaarutils.data.bazaar.sources.chat;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataQuery;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversionsTestBridge;
import com.github.mkram17.bazaarutils.data.stored.ProfileFlagsStorage;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderChatEvent;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.assertions.AuditAssertions;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BazaarDataRegistryFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.pipeline.OrderResolutionAuditFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.InMemoryOrderStore;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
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
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("OrderFilledDataSource — chat order fill resolution")
class OrderFilledDataSourceTest {
    private static final long BASE_TIME_MS = 1_000_000_000L;

    @org.junit.jupiter.api.Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @org.junit.jupiter.api.Order(2)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    @RegisterExtension
    final BazaarDataRegistryFixture registry = BazaarDataRegistryFixture.extension();

    @RegisterExtension
    final OrderResolutionAuditFixture audit = OrderResolutionAuditFixture.extension(() -> BASE_TIME_MS);

    @RegisterExtension
    final InMemoryOrderStore orderStore = InMemoryOrderStore.extension();

    @RegisterExtension
    final ProfileSessionFixture profile = ProfileSessionFixture.extension();

    private final Map<String, String> products = new LinkedHashMap<>();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void registerSource() {
        products.clear();
        BazaarConversionsTestBridge.seedDefaults();
        eventBus.register(new OrderFilledDataSource());
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Cross-session fill synthesis")
    class CrossSessionSynthesis {
        @Test
        @DisplayName("Untracked self fill synthesizes filled order without book mutation")
        void untrackedSelfFillSynthesizesWithoutBookMutation() {
            long t0 = BASE_TIME_MS;
            String soloId = "MITHRIL";
            String soloName = "Mithril";
            registerProduct(soloId, soloName);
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

            String dump = audit.plainBody();
            assertTrue(dump.contains("OrderFilledDataSource -> Synthesized untracked self fill 64x"));
            assertTrue(dump.contains("path: untracked-self-synthesis"));
        }

        @Test
        @DisplayName("Untracked co-op fill marks profile observed co-op and synthesizes CoopPeer.UNKNOWN")
        void untrackedCoopFillMarksProfileAndSynthesizesPeer() {
            long t0 = BASE_TIME_MS;
            String coopId = "ENCHANTED_SUGAR";
            String coopName = "Enchanted Sugar";
            registerProduct(coopId, coopName);

            eventBus.post(new OrderChatEvent.SellOfferFilled(t0 + 20L, coopName, 128, true));

            assertTrue(ProfileFlagsStorage.isKnownCoop(profile.requireActiveProfile()));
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

            String dump = audit.plainBody();
            assertTrue(dump.contains("OrderFilledDataSource -> Synthesized untracked co-op fill 128x"));
            assertTrue(dump.contains("path: untracked-coop-synthesis"));
        }

        @Test
        @DisplayName("Subsequent untracked self fill on known co-op profile uses SelfInCoop")
        void untrackedSelfFillOnKnownCoopUsesSelfInCoop() {
            long t0 = BASE_TIME_MS;
            String coopId = "ENCHANTED_SUGAR";
            String coopName = "Enchanted Sugar";
            String knownCoopSelfId = "BOOSTER_COOKIE";
            String knownCoopSelfName = "Booster Cookie";
            registerProduct(coopId, coopName);
            registerProduct(knownCoopSelfId, knownCoopSelfName);

            eventBus.post(new OrderChatEvent.SellOfferFilled(t0 + 20L, coopName, 128, true));
            assertTrue(ProfileFlagsStorage.isKnownCoop(profile.requireActiveProfile()));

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
            registerProduct(productId, productName);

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

            var peerAudit = audit.entries().get(1);
            assertEquals("OrderFilledDataSource", peerAudit.source());
            assertEquals("Filled 100x", peerAudit.summary());
            assertEquals("match", peerAudit.path());
            assertNotNull(peerAudit.order());
            assertEquals(peerOrder.id(), peerAudit.order().id());
        }

        @Test
        @DisplayName("Already-filled CoopPeer does not suppress self fill synthesis")
        void filledCoopPeerDoesNotSuppressSelfSynthesis() {
            long t0 = BASE_TIME_MS;
            profile.setCoop(true);

            String dedupId = "ENCHANTED_DIAMOND";
            String dedupName = "Enchanted Diamond";
            registerProduct(dedupId, dedupName);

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
            registerProduct(productId, productName);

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

            String dump = audit.plainBody();
            assertTrue(dump.contains("OrderFilledDataSource -> Confirmed fill 64x"));
            assertTrue(dump.contains("path: confirm-estimated"));
        }

        @Test
        @DisplayName("Already confirmed filled order is a no-op")
        void alreadyConfirmedFilledIsNoop() {
            long t0 = BASE_TIME_MS;
            String productId = "ENCHANTED_QUARTZ";
            String productName = "Enchanted Quartz";
            registerProduct(productId, productName);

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
            registerProduct(productId, productName);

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

            var firstAudit = audit.entries().get(1);
            assertEquals("OrderFilledDataSource", firstAudit.source());
            assertEquals("Filled 100x", firstAudit.summary());
            assertEquals("match", firstAudit.path());
            assertNotNull(firstAudit.order());
            assertEquals(siblingA.id(), firstAudit.order().id());
        }
    }

    @Nested
    @DisplayName("Book eviction and priority resolution")
    class BookEvictionAndPriority {
        @Test
        @DisplayName("BUY fill evicts higher bids and infers ahead sibling")
        void buyFillEvictsHigherBidsAndInfersAheadSibling() {
            long t0 = BASE_TIME_MS;
            String productId = "ENCHANTED_EMERALD";
            String productName = "Enchanted Emerald";
            registerProduct(productId, productName);

            var snap = new BazaarDataOrigin.ApiSnapshot(t0 - 100L);
            BookFixtures.product(productId).origin(snap).bid(12.0, 50L, 1).seed();
            BookFixtures.product(productId).origin(snap).bid(10.0, 100L, 1).seed();
            BookFixtures.product(productId).origin(snap).bid(8.0, 200L, 1).seed();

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

            var matchAudit = audit.entries().get(1);
            assertEquals("OrderFilledDataSource", matchAudit.source());
            assertEquals("Filled 100x", matchAudit.summary());
            assertEquals("match", matchAudit.path());
            assertNotNull(matchAudit.order());
            assertEquals(targetBuy.id(), matchAudit.order().id());

            String dump = audit.plainBody();
            assertTrue(dump.contains("OrderFilledDataSource -> Filled 100x"));
            assertTrue(dump.contains("path: match"));
        }

        @Test
        @DisplayName("Truncated fill with unchanged overlay at target level still evicts ahead bids")
        void truncatedFillUnchangedOverlayStillEvictsAhead() {
            long t0 = BASE_TIME_MS;
            String truncId = "ENCHANTED_LAPIS_LAZULI";
            String truncName = "Enchanted Lapis Lazuli";
            registerProduct(truncId, truncName);

            BookFixtures.product(truncId).apiAt(t0 - 100L).bid(12.0, 50L, 1).seed();
            // Snapshot >= 300ms after t0 clears fly grace so Reconcile at 10.0 yields OverlayOutcome.UNCHANGED
            BookFixtures.product(truncId).apiAt(t0 + 500L).bid(10.0, 400L, 1).seed();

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
            registerProduct(productId, productName);

            var snap = new BazaarDataOrigin.ApiSnapshot(t0 - 100L);
            BookFixtures.product(productId).origin(snap).ask(8.0, 50L, 1).seed();
            BookFixtures.product(productId).origin(snap).ask(10.0, 100L, 1).seed();
            BookFixtures.product(productId).origin(snap).ask(12.0, 200L, 1).seed();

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

        @Test
        @DisplayName("Same-size BUY candidates resolve to highest bid price first")
        void highestBidBuyFillsFirst() {
            long t0 = BASE_TIME_MS;
            String buyPriceId = "ENCHANTED_COAL";
            String buyPriceName = "Enchanted Coal";
            registerProduct(buyPriceId, buyPriceName);

            Order lowBid = OrderFixtures.buyOrder(buyPriceId, 10.0, 100, t0 - 500L);
            Order highBid = OrderFixtures.buyOrder(buyPriceId, 12.0, 100, t0 - 100L);
            seedOrders(lowBid, highBid);

            eventBus.post(new OrderChatEvent.BuyOrderFilled(t0, buyPriceName, 100, false));

            assertTrue(Order.findById(orders(), highBid.id()).orElseThrow().isFilled());
            assertFalse(Order.findById(orders(), lowBid.id()).orElseThrow().isFilled());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderFilledDataSource", "match", "Filled 100x", highBid.id());
        }

        @Test
        @DisplayName("Same-size SELL candidates resolve to lowest ask price first")
        void lowestAskSellFillsFirst() {
            long t0 = BASE_TIME_MS;
            String sellPriceId = "ENCHANTED_COBBLESTONE";
            String sellPriceName = "Enchanted Cobblestone";
            registerProduct(sellPriceId, sellPriceName);

            Order highAsk = OrderFixtures.sellOrder(sellPriceId, 12.0, 100, t0 - 500L);
            Order lowAsk = OrderFixtures.sellOrder(sellPriceId, 10.0, 100, t0 - 100L);
            seedOrders(highAsk, lowAsk);

            eventBus.post(new OrderChatEvent.SellOfferFilled(t0, sellPriceName, 100, false));

            assertTrue(Order.findById(orders(), lowAsk.id()).orElseThrow().isFilled());
            assertFalse(Order.findById(orders(), highAsk.id()).orElseThrow().isFilled());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderFilledDataSource", "match", "Filled 100x", lowAsk.id());
        }

        @Test
        @DisplayName("Same-price candidates resolve higher filled progress before earlier placedAt")
        void higherFillProgressBeatsEarlierPlaced() {
            long t0 = BASE_TIME_MS;
            String progId = "ENCHANTED_OBSIDIAN";
            String progName = "Enchanted Obsidian";
            registerProduct(progId, progName);

            Order zeroFillOlder = OrderFixtures.buyOrder(progId, 10.0, 100, t0 - 500L);
            Order partialNewer = OrderFixtures.buy(progId).price(10.0).amount(100).partiallyFilled(40, t0 - 50L).placedAt(t0 - 100L).build();
            seedOrders(zeroFillOlder, partialNewer);

            eventBus.post(new OrderChatEvent.BuyOrderFilled(t0, progName, 100, false));

            assertTrue(Order.findById(orders(), partialNewer.id()).orElseThrow().isFilled());
            assertFalse(Order.findById(orders(), zeroFillOlder.id()).orElseThrow().isFilled());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderFilledDataSource", "match", "Filled 100x", partialNewer.id());
        }

        @Test
        @DisplayName("Same price and fill candidates resolve oldest placedAt first via FIFO")
        void samePriceAndFillWinsByFifo() {
            long t0 = BASE_TIME_MS;
            String fifoId = "ENCHANTED_FLINT";
            String fifoName = "Enchanted Flint";
            registerProduct(fifoId, fifoName);

            Order newer = OrderFixtures.buyOrder(fifoId, 10.0, 100, t0 - 100L);
            Order older = OrderFixtures.buyOrder(fifoId, 10.0, 100, t0 - 500L);
            seedOrders(newer, older);

            eventBus.post(new OrderChatEvent.BuyOrderFilled(t0, fifoName, 100, false));

            assertTrue(Order.findById(orders(), older.id()).orElseThrow().isFilled());
            assertFalse(Order.findById(orders(), newer.id()).orElseThrow().isFilled());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderFilledDataSource", "match", "Filled 100x", older.id());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private void registerProduct(String productId, String displayName) {
        products.put(productId, displayName);
        BazaarConversionsTestBridge.seedDefaults(products);
    }

    private List<Order> orders() {
        return orderStore.orders(profile.requireActiveProfile());
    }

    private void seedOrders(Order... orders) {
        orderStore.seed(profile.requireActiveProfile(), orders);
    }
}
