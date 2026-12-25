package com.github.mkram17.bazaarutils.data.bazaar.sources.chat;

import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataQuery;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataRegistry;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversionsTestBridge;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.bazaar.sources.gui.OrdersScreenDataSource;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderChatEvent;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.assertions.AuditAssertions;
import com.github.mkram17.bazaarutils.testsupport.assertions.BookAssertions;
import com.github.mkram17.bazaarutils.testsupport.assertions.OrderAssertions;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BazaarDataRegistryFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.RequestFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.pipeline.OrderRequestBufferFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.pipeline.OrderResolutionAuditFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.InMemoryOrderStore;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser.ParsedFlipPrice;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderProgress;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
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
@DisplayName("OrderFlippedDataSource — chat order flip resolution")
class OrderFlippedDataSourceTest {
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

    @RegisterExtension
    final OrderRequestBufferFixture outbox = OrderRequestBufferFixture.extension(() -> BASE_TIME_MS, orderStore);

    private final Map<String, String> products = new LinkedHashMap<>();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void registerSource() {
        products.clear();
        BazaarConversionsTestBridge.seedDefaults();
        eventBus.register(new OrderFlippedDataSource());
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Request-backed flips")
    class RequestBackedFlip {
        @Test
        @DisplayName("Valid flip request claims BUY order and places exact SELL offer")
        void validFlipRequestClaimsBuyAndPlacesExactSell() {
            long t0 = BASE_TIME_MS;
            String productId = "BOOSTER_COOKIE";
            String productName = "Booster Cookie";
            registerProduct(productId, productName);

            Order buyOrder = OrderFixtures.buy(productId).price(10.0).amount(100).placedAt(t0 - 200L).filledAt(t0 - 100L).build();
            seedOrders(buyOrder);
            var flipReq = RequestFixtures.flip(buyOrder).price(14.5).at(t0).build();
            assertEquals(14.5, flipReq.validSellPrice().orElseThrow());
            assertTrue(submitRequest(flipReq));

            eventBus.post(new OrderChatEvent.BuyOrderFlipped(t0 + 10L, productName, 100, 450.0));

            assertTrue(Order.findById(orders(), buyOrder.id()).isEmpty());
            Order newSell = orders().stream()
                    .filter(order -> order.productId().equals(productId) && order.isSellOffer())
                    .findFirst()
                    .orElseThrow();
            OrderAssertions.assertSellOrder(newSell, productId, 14.5, 100);
            BookAssertions.assertBestAsk(BazaarDataRegistry.get(productId), 14.5, 100L);
            assertTrue(outbox.buffer().pending(profile.requireActiveProfile()).isEmpty());
            var tombstones = outbox.buffer().tombstones(profile.requireActiveProfile());
            assertEquals(1, tombstones.size());
            assertEquals(OrderFlippedDataSource.class, tombstones.getFirst().source());

            var flippedEvents = eventBus.emittedEvents(UserOrderEvent.Flipped.class);
            assertEquals(1, flippedEvents.size());
            assertInstanceOf(OrderStatus.Claimed.class, flippedEvents.getFirst().getOrder().status());
            assertEquals(newSell.id(), flippedEvents.getFirst().getNewOrder().id());
            assertEquals(1, eventBus.emittedEvents(BazaarDataUpdateEvent.class).size());

            var entry = AuditAssertions.assertSingleEntry(audit.entries(), "request", "Flipped 100x");
            assertEquals("OrderFlippedDataSource", entry.source());
            AuditAssertions.assertFlipEntry(entry, "request", buyOrder.id(), newSell.id());
            AuditAssertions.assertDumpContains(
                    audit.plainBody(), "OrderFlippedDataSource -> Flipped 100x", "path: request", "newSell");
        }

        @Test
        @DisplayName("Malformed pending flip request is ignored and chat flip falls back cleanly")
        void malformedFlipRequestIgnoredAndFallsBack() {
            long t0 = BASE_TIME_MS;
            String malId = "ENCHANTED_SUGAR";
            String malName = "Enchanted Sugar";
            registerProduct(malId, malName);

            Order malBuy = OrderFixtures.buy(malId).price(10.0).amount(50).placedAt(t0 - 200L).filledAt(t0 - 100L).build();
            seedOrders(malBuy);
            var malReq = RequestFixtures.flip(malBuy).price(new ParsedFlipPrice.Malformed("bad-price")).at(t0 + 20L).build();
            assertTrue(malReq.expectsRejection());
            assertTrue(submitRequest(malReq));

            eventBus.post(new OrderChatEvent.BuyOrderFlipped(t0 + 30L, malName, 50, 125.0));

            Order fallbackSell = orders().stream()
                    .filter(order -> order.productId().equals(malId) && order.isSellOffer())
                    .findFirst()
                    .orElseThrow();
            OrderAssertions.assertSellOrder(fallbackSell, malId, 12.5, 50);
            assertEquals(1, outbox.buffer().pending(profile.requireActiveProfile()).size());
            assertEquals(malReq.id(), outbox.buffer().pending(profile.requireActiveProfile()).getFirst().id());

            var entry = AuditAssertions.assertSingleEntry(audit.entries(), "fallback", "Flipped 50x");
            assertEquals("OrderFlippedDataSource", entry.source());
            AuditAssertions.assertFlipEntry(entry, "fallback", malBuy.id(), fallbackSell.id());
            AuditAssertions.assertDumpContains(audit.plainBody(), "newSell");
        }

        @Test
        @DisplayName("Screen-reconciled tombstone skips duplicate chat flip sell")
        void screenReconciledTombstoneSkipsDuplicateSell() {
            long t0 = BASE_TIME_MS;
            String productId = "MITHRIL";
            String productName = "Mithril";
            registerProduct(productId, productName);

            Order buyOrder = OrderFixtures.buy(productId).price(10.0).amount(100).placedAt(t0 - 200L).filledAt(t0 - 100L).build();
            seedOrders(buyOrder);
            var request = RequestFixtures.flip(buyOrder).price(13.0).at(t0).build();
            assertTrue(submitRequest(request));

            // Phase 0 on OrdersScreen already swapped buy -> sell and reconciled the request.
            Order screenSell = OrderFixtures.sellOrder(productId, 13.0, 100, t0 + 10L);
            seedOrders(screenSell);
            OrderRequestAPI.reconcile(
                    profile.requireActiveProfile(),
                    request.id(),
                    new BazaarDataOrigin.OrdersScreen(t0 + 10L, "scr-flip"),
                    OrdersScreenDataSource.class);

            eventBus.post(new OrderChatEvent.BuyOrderFlipped(t0 + 20L, productName, 100, 300.0));

            assertEquals(1, orders().size());
            assertEquals(screenSell.id(), orders().getFirst().id());
            assertTrue(BazaarDataQuery.product(productId).isEmpty());
            assertTrue(eventBus.allEvents().isEmpty());
            assertTrue(outbox.buffer().tombstones(profile.requireActiveProfile()).isEmpty());
            AuditAssertions.assertNoEntries(audit.entries());
        }
    }

    @Nested
    @DisplayName("Fallback profit inversion")
    class FallbackProfitInversion {
        @Test
        @DisplayName("Fallback inverts positive displayed flip profit")
        void fallbackInvertsPositiveProfit() {
            long t0 = BASE_TIME_MS;
            String posId = "ENCHANTED_DIAMOND";
            String posName = "Enchanted Diamond";
            registerProduct(posId, posName);
            Order buyOrder = OrderFixtures.buy(posId).price(10.0).amount(100).placedAt(t0 - 200L).filledAt(t0 - 100L).build();
            seedOrders(buyOrder);

            eventBus.post(new OrderChatEvent.BuyOrderFlipped(t0, posName, 100, 250.0));

            Order posSell = orders().stream()
                    .filter(order -> order.productId().equals(posId) && order.isSellOffer())
                    .findFirst()
                    .orElseThrow();
            assertEquals(new PriceInfo.Exact(12.5), posSell.price());
            assertEquals(100, posSell.originalAmount());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderFlippedDataSource", "fallback", "Flipped 100x", null);
            assertEquals(posSell.id(), audit.entries().getFirst().secondaryOrder().id());

            String dump = audit.plainBody();
            assertTrue(dump.contains("OrderFlippedDataSource -> Flipped 100x"));
            assertTrue(dump.contains("newSell"));
        }

        @Test
        @DisplayName("Fallback inverts negative displayed flip profit")
        void fallbackInvertsNegativeProfit() {
            long t0 = BASE_TIME_MS;
            String negId = "ENCHANTED_GOLD";
            String negName = "Enchanted Gold";
            registerProduct(negId, negName);
            seedOrders(OrderFixtures.buy(negId).price(15.0).amount(100).placedAt(t0 - 200L).filledAt(t0 - 100L).build());

            eventBus.post(new OrderChatEvent.BuyOrderFlipped(t0 + 10L, negName, 100, -250.0));

            Order negSell = orders().stream()
                    .filter(order -> order.productId().equals(negId) && order.isSellOffer())
                    .findFirst()
                    .orElseThrow();
            assertEquals(new PriceInfo.Exact(12.5), negSell.price());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderFlippedDataSource", "fallback", "Flipped 100x", null);
            assertEquals(negSell.id(), audit.entries().getFirst().secondaryOrder().id());
        }

        @Test
        @DisplayName("Fallback recovers sell price for partial flip volume after prior claim")
        void fallbackInvertsPartialVolumeAfterClaimed() {
            long t0 = BASE_TIME_MS;
            String partId = "ENCHANTED_REDSTONE";
            String partName = "Enchanted Redstone";
            registerProduct(partId, partName);
            Order partialClaimedBuy = OrderFixtures.buy(partId).price(10.0).amount(100).claimed(40).placedAt(t0 - 200L).filledAt(t0 - 100L).build();
            seedOrders(partialClaimedBuy);

            eventBus.post(new OrderChatEvent.BuyOrderFlipped(t0 + 20L, partName, 60, -100.0));

            assertTrue(Order.findById(orders(), partialClaimedBuy.id()).isEmpty());
            Order partSell = orders().stream()
                    .filter(order -> order.productId().equals(partId) && order.isSellOffer())
                    .findFirst()
                    .orElseThrow();
            assertEquals(60, partSell.originalAmount());
            assertEquals(new PriceInfo.Exact(15.0), partSell.price());

            AuditAssertions.assertSingleFlipEntry(
                    audit.entries(), "OrderFlippedDataSource", "fallback", "Flipped 60x", partialClaimedBuy.id(), partSell.id());
        }
    }

    @Nested
    @DisplayName("Crossing and fallback unknown flips")
    class CrossingAndRejectedFlips {
        @Test
        @DisplayName("Fallback on unknown buy price produces Unknown sell without book modification")
        void unknownBuyPriceProducesUnknownSell() {
            long t0 = BASE_TIME_MS;
            String unkId = "JACOBS_TICKET";
            String unkName = "Jacob's Ticket";
            registerProduct(unkId, unkName);
            Order unkBuy = OrderFixtures.buy(unkId).unknownPrice().unknownSlot().amount(100).placedAt(t0 - 100L).filledAt(t0 - 100L).build();
            seedOrders(unkBuy);

            eventBus.post(new OrderChatEvent.BuyOrderFlipped(t0, unkName, 100, 500.0));

            Order unkSell = orders().stream()
                    .filter(order -> order.productId().equals(unkId) && order.isSellOffer())
                    .findFirst()
                    .orElseThrow();
            assertEquals(PriceInfo.Unknown.INSTANCE, unkSell.price());
            assertTrue(BazaarDataQuery.product(unkId).isEmpty());
            assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Flipped.class).size());
            assertTrue(eventBus.emittedEvents(BazaarDataUpdateEvent.class).isEmpty());

            var entry = AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderFlippedDataSource", "fallback", "Flipped 100x", null);
            assertNotNull(entry.secondaryOrder());
            assertEquals(unkSell.id(), entry.secondaryOrder().id());
            assertTrue(audit.plainBody().contains("newSell"));
        }

        @Test
        @DisplayName("Non-positive raw price recovery produces Unknown sell without book modification")
        void nonPositiveRecoveryProducesUnknownSell() {
            long t0 = BASE_TIME_MS;
            String nonPosId = "ENCHANTED_QUARTZ";
            String nonPosName = "Enchanted Quartz";
            registerProduct(nonPosId, nonPosName);
            Order buy = OrderFixtures.buy(nonPosId).price(10.0).amount(100).placedAt(t0 - 200L).filledAt(t0 - 100L).build();
            seedOrders(buy);

            eventBus.post(new OrderChatEvent.BuyOrderFlipped(t0 + 10L, nonPosName, 100, -1_500.0));

            Order nonPosSell = orders().stream()
                    .filter(order -> order.productId().equals(nonPosId) && order.isSellOffer())
                    .findFirst()
                    .orElseThrow();
            assertEquals(PriceInfo.Unknown.INSTANCE, nonPosSell.price());
            assertTrue(BazaarDataQuery.product(nonPosId).isEmpty());
            assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Flipped.class).size());
            assertTrue(eventBus.emittedEvents(BazaarDataUpdateEvent.class).isEmpty());

            var entry = AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderFlippedDataSource", "fallback", "Flipped 100x", null);
            assertNotNull(entry.secondaryOrder());
            assertEquals(nonPosSell.id(), entry.secondaryOrder().id());
        }

        @Test
        @DisplayName("Flipped SELL partially crosses bids and rests remaining volume on asks")
        void flippedSellPartiallyCrossesBidsAndRests() {
            long t0 = BASE_TIME_MS;
            String partialId = "ENCHANTED_EMERALD";
            String partialName = "Enchanted Emerald";
            registerProduct(partialId, partialName);

            var snap = new BazaarDataOrigin.ApiSnapshot(t0 - 100L);
            BookFixtures.product(partialId).origin(snap).bid(16.0, 60L, 1).seed();
            BookFixtures.product(partialId).origin(snap).bid(12.0, 40L, 1).seed();

            Order filledBuy = OrderFixtures.buy(partialId).price(10.0).amount(100).placedAt(t0 - 200L).filledAt(t0 - 50L).build();
            seedOrders(filledBuy);
            var flipReq = RequestFixtures.flip(filledBuy).price(15.0).at(t0).build();
            assertTrue(submitRequest(flipReq));

            eventBus.post(new OrderChatEvent.BuyOrderFlipped(t0 + 20L, partialName, 100, 500.0));

            Order newSell = orders().stream()
                    .filter(order -> order.productId().equals(partialId) && order.isSellOffer())
                    .findFirst()
                    .orElseThrow();
            assertEquals(new PriceInfo.Exact(15.0), newSell.price());
            assertEquals(OrderProgress.predicted(60), newSell.progress());
            assertInstanceOf(OrderStatus.Partial.class, newSell.status());
            assertEquals(40, newSell.unfilledAmount());

            var partialBook = BazaarDataQuery.product(partialId).orElseThrow();
            assertTrue(partialBook.bids().at(16.0).isEmpty());
            assertEquals(40L, partialBook.bids().at(12.0).orElseThrow().totalVolume());
            assertEquals(40L, partialBook.asks().at(15.0).orElseThrow().totalVolume());

            assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Flipped.class).size());
            var partialEvents = eventBus.emittedEvents(UserOrderEvent.PartiallyFilled.class);
            assertEquals(1, partialEvents.size());
            assertEquals(60, partialEvents.getFirst().getFilledDelta());
            assertEquals(1, eventBus.emittedEvents(BazaarDataUpdateEvent.class).size());

            var entry = AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderFlippedDataSource", "request", "Flipped 100x", null);
            assertNotNull(entry.secondaryOrder());
            assertEquals(newSell.id(), entry.secondaryOrder().id());
        }

        @Test
        @DisplayName("Flip crossing tracked resting maker bid settles FillInference")
        void flipCrossingTrackedMakerBidSettlesInference() {
            long t0 = BASE_TIME_MS;
            String makerId = "ENCHANTED_LAPIS_LAZULI";
            String makerName = "Enchanted Lapis Lazuli";
            registerProduct(makerId, makerName);

            BookFixtures.product(makerId).apiAt(t0 - 100L).bid(16.0, 100L, 1).seed();
            Order makerBuy = OrderFixtures.buyOrder(makerId, 16.0, 100, t0 - 300L);
            Order buyToFlip = OrderFixtures.buy(makerId).price(10.0).amount(60).placedAt(t0 - 200L).filledAt(t0 - 50L).build();
            seedOrders(makerBuy, buyToFlip);

            var makerFlipReq = RequestFixtures.flip(buyToFlip).price(15.0).at(t0 + 30L).build();
            assertTrue(submitRequest(makerFlipReq));

            eventBus.post(new OrderChatEvent.BuyOrderFlipped(t0 + 40L, makerName, 60, 300.0));

            Order updatedMaker = Order.findById(orders(), makerBuy.id()).orElseThrow();
            assertEquals(60, updatedMaker.filledAmount());
            assertEquals(OrderProgress.predicted(60), updatedMaker.progress());
            assertInstanceOf(OrderStatus.Partial.class, updatedMaker.status());
            assertEquals(40L, BazaarDataQuery.product(makerId).orElseThrow().bids().at(16.0).orElseThrow().totalVolume());

            assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Flipped.class).size());
            assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Filled.class).size());
            var makerPartialEvents = eventBus.emittedEvents(UserOrderEvent.PartiallyFilled.class);
            assertEquals(1, makerPartialEvents.size());
            assertEquals(makerBuy.id(), makerPartialEvents.getFirst().getOrder().id());
            assertEquals(60, makerPartialEvents.getFirst().getFilledDelta());
            assertEquals(1, eventBus.emittedEvents(BazaarDataUpdateEvent.class).size());

            assertEquals(2, audit.entries().size());
            var inferredAudit = audit.entries().getFirst();
            assertEquals("FillInference", inferredAudit.source());
            assertEquals("Inferred fill +60x", inferredAudit.summary());
            assertNotNull(inferredAudit.order());
            assertEquals(makerBuy.id(), inferredAudit.order().id());

            var flipAudit = audit.entries().get(1);
            assertEquals("OrderFlippedDataSource", flipAudit.source());
            assertEquals("Flipped 60x", flipAudit.summary());
            assertEquals("request", flipAudit.path());
            assertNotNull(flipAudit.order());
            assertEquals(buyToFlip.id(), flipAudit.order().id());
            assertNotNull(flipAudit.secondaryOrder());

            String dump = audit.plainBody();
            assertTrue(dump.contains("OrderFlippedDataSource -> Flipped 60x"));
            assertTrue(dump.contains("newSell"));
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

    private boolean submitRequest(OrderRequest<?> request) {
        return outbox.submit(profile.requireActiveProfile(), request);
    }
}
