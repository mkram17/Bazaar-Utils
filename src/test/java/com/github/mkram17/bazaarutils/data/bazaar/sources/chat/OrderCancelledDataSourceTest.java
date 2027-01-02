package com.github.mkram17.bazaarutils.data.bazaar.sources.chat;

import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataQuery;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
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
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.UnitCount;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("OrderCancelledDataSource — chat cancel resolution")
class OrderCancelledDataSourceTest extends OrderDataSourceTestBase {

    @BeforeEach
    void registerSource() {
        conversions.seedDefaults();
        eventBus.register(new OrderCancelledDataSource());
    }

    @Nested
    @DisplayName("Request-backed cancels")
    class RequestBackedCancel {
        @Test
        @DisplayName("BUY cancel refund reconciles stale truncated overlay to zero")
        void buyCancelReconcilesOverlay() {
            long t0 = BASE_TIME_MS;

            // Truncated BUY order with stale overlay (620 units) vs exact refund 580 units (5,800 coins @ 10.0):
            // BookMutation.Reconcile clears the entire residual instead of leaving 40 phantom units.
            String buyId = "ENCHANTED_SUGAR";
            conversions.seed(buyId, "Enchanted Sugar");
            ProductData buyData = BookFixtures.product(buyId).apiAt(t0 - 200L).bid(10.0, 620L, 1).seed();
            buyData.updateOverlay(
                    PriceType.INSTASELL,
                    10.0,
                    seed -> PriceLevel.Occupancy.of(620L, 1),
                    new BazaarDataOrigin.OrdersScreen(t0 - 50L, "stale-scr"));

            Order truncBuy = OrderFixtures.withClaimed(
                    OrderFixtures.withFill(
                            OrderFixtures.buyOrder(buyId, 10.0, 2_000, t0 - 300L),
                            UnitCount.fromItemWire(1_400, "1.4k"),
                            new OrderStatus.Partial(t0 - 150L, t0 - 150L)),
                    UnitCount.fromItemWire(1_400, "1.4k"));
            seedOrders(truncBuy);
            var buyReq = RequestFixtures.cancelReq(truncBuy, t0);
            assertTrue(outbox.submit(activeProfile(), buyReq));

            eventBus.post(new OrderChatEvent.BuyOrderCancelled(t0 + 10L, 5_800.0));

            assertTrue(orders().isEmpty());
            assertTrue(BazaarDataQuery.product(buyId).orElseThrow().bids().at(10.0).isEmpty());
            var buyTombstones = outbox.buffer().tombstones(activeProfile());
            assertEquals(1, buyTombstones.size());
            assertEquals(OrderCancelledDataSource.class, buyTombstones.getFirst().source());
            var buyCancelEvents = eventBus.emittedEvents(UserOrderEvent.Cancelled.class);
            assertEquals(1, buyCancelEvents.size());
            assertEquals(truncBuy.id(), buyCancelEvents.getFirst().getOrder().id());
            assertEquals(1, eventBus.emittedEvents(BazaarDataUpdateEvent.class).size());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderCancelledDataSource", "request", "Cancelled", truncBuy.id());
            AuditAssertions.assertDumpContains(
                    audit.plainBody(), "OrderCancelledDataSource -> Cancelled", "path: request");
        }

        @Test
        @DisplayName("Request-backed SELL offer cancel evicts order and decrements ask book")
        void sellCancelEvictsAndDecrementsAskBook() {
            long t0 = BASE_TIME_MS;
            String sellId = "ENCHANTED_MITHRIL";
            String sellName = "Enchanted Mithril";
            conversions.seed(sellId, sellName);
            BookFixtures.product(sellId).apiAt(t0 - 100L).ask(25.0, 100L, 1).seed();
            Order sellOrder = OrderFixtures.sellOrder(sellId, 25.0, 100, t0 - 200L);
            seedOrders(sellOrder);
            var sellReq = RequestFixtures.cancelReq(sellOrder, t0 + 20L);
            assertTrue(outbox.submit(activeProfile(), sellReq));

            eventBus.post(new OrderChatEvent.SellOfferCancelled(t0 + 30L, sellName, 100));

            assertTrue(orders().isEmpty());
            assertTrue(BazaarDataQuery.product(sellId).orElseThrow().asks().at(25.0).isEmpty());
            assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Cancelled.class).size());
            assertEquals(1, eventBus.emittedEvents(BazaarDataUpdateEvent.class).size());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderCancelledDataSource", "request", "Cancelled", sellOrder.id());
        }

        @Test
        @DisplayName("Screen-reconciled tombstone prevents double eviction")
        void screenReconciledTombstonePreventsDoubleEviction() {
            long t0 = BASE_TIME_MS;
            String productId = "BOOSTER_COOKIE";
            conversions.seed(productId, "Booster Cookie");

            Order alreadyEvicted = OrderFixtures.buyOrder(productId, 10.0, 100, t0 - 300L);
            Order survivingTwin = OrderFixtures.buyOrder(productId, 10.0, 100, t0 - 200L);
            seedOrders(alreadyEvicted, survivingTwin);

            var request = RequestFixtures.cancelReq(alreadyEvicted, t0);
            assertTrue(outbox.submit(activeProfile(), request));

            // Phase 0 on OrdersScreen already evicted alreadyEvicted and reconciled the request.
            seedOrders(survivingTwin);
            OrderRequestAPI.reconcile(
                    activeProfile(),
                    request.id(),
                    new BazaarDataOrigin.OrdersScreen(t0 + 10L, "scr-cancel"),
                    OrdersScreenDataSource.class);

            eventBus.post(new OrderChatEvent.BuyOrderCancelled(t0 + 20L, 1_000.0));

            assertEquals(1, orders().size());
            assertEquals(survivingTwin.id(), orders().getFirst().id());
            assertTrue(eventBus.allEvents().isEmpty());
            assertTrue(outbox.buffer().tombstones(activeProfile()).isEmpty());
            AuditAssertions.assertNoEntries(audit.entries());
        }
    }

    @Nested
    @DisplayName("Productless BUY fallback cancels")
    class ProductlessBuyFallback {
        @Test
        @DisplayName("Productless BUY fallback matches display coin interval and skips unclaimed")
        void productlessBuyFallbackMatchesCoinInterval() {
            long t0 = BASE_TIME_MS;

            String unclaimedId = "ENCHANTED_COAL";
            String otherId = "ENCHANTED_IRON";
            String matchId = "ENCHANTED_GOLD";
            conversions.seed(unclaimedId, "Enchanted Coal");
            conversions.seed(otherId, "Enchanted Iron");
            conversions.seed(matchId, "Enchanted Gold");

            // Unclaimed partial buy (100x @ 200.0, 50 filled, 0 claimed -> 10,000 coins unfilled) is NOT cancellable
            Order unclaimedPartial = OrderFixtures.buy(unclaimedId).price(200.0).amount(100).partiallyFilled(50, t0 - 300L).placedAt(t0 - 400L).build();
            // Non-matching refund buy (100x @ 20.0 -> 2,000 coins)
            Order wrongPrice = OrderFixtures.buyOrder(otherId, 20.0, 100, t0 - 300L);
            // Matching buy (3x @ 3,333.5 -> 10,000.5 -> HALF_EVEN displays 10,000)
            Order matchingBuy = OrderFixtures.buyOrder(matchId, 3_333.5, 3, t0 - 200L);
            seedOrders(unclaimedPartial, wrongPrice, matchingBuy);

            eventBus.post(new OrderChatEvent.BuyOrderCancelled(t0, 10_000.0));

            assertTrue(Order.findById(orders(), matchingBuy.id()).isEmpty());
            assertTrue(Order.findById(orders(), unclaimedPartial.id()).isPresent());
            assertTrue(Order.findById(orders(), wrongPrice.id()).isPresent());
            var events = eventBus.emittedEvents(UserOrderEvent.Cancelled.class);
            assertEquals(1, events.size());
            assertEquals(matchingBuy.id(), events.getFirst().getOrder().id());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderCancelledDataSource", "fallback", "Cancelled", matchingBuy.id());
            AuditAssertions.assertDumpContains(
                    audit.plainBody(), "OrderCancelledDataSource -> Cancelled", "path: fallback");
        }
    }

    @Nested
    @DisplayName("Expired and orphaned cancels")
    class ExpiredAndOrphanedCancels {
        @Test
        @DisplayName("Cancelling expired order evicts without book mutation")
        void cancellingExpiredOrderEvictsWithoutBookMutation() {
            long t0 = BASE_TIME_MS;
            String productId = "SUMMONING_EYE";
            conversions.seed(productId, "Summoning Eye");

            BookFixtures.product(productId).apiAt(t0 - 100L).bid(10.0, 200L, 1).seed();
            Order expiredBuy = OrderFixtures.buy(productId).price(10.0).amount(100).placedAt(t0 - 700_000_000L).expiredAt(t0 - 86_400_000L).build();
            seedOrders(expiredBuy);

            eventBus.post(new OrderChatEvent.BuyOrderCancelled(t0, 1_000.0));

            assertTrue(orders().isEmpty());
            assertEquals(200L, BazaarDataQuery.product(productId).orElseThrow().bids().at(10.0).orElseThrow().totalVolume());
            var events = eventBus.emittedEvents(UserOrderEvent.Cancelled.class);
            assertEquals(1, events.size());
            assertEquals(expiredBuy.id(), events.getFirst().getOrder().id());
            assertTrue(eventBus.emittedEvents(BazaarDataUpdateEvent.class).isEmpty());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderCancelledDataSource", "fallback", "Cancelled", expiredBuy.id());
        }

        @Test
        @DisplayName("Stale pending cancel without fallback discards request cleanly")
        void stalePendingWithoutFallbackDiscardsRequest() {
            long t0 = BASE_TIME_MS;
            String productId = "ENCHANTED_DIAMOND";
            conversions.seed(productId, "Enchanted Diamond");

            Order orphan = OrderFixtures.buyOrder(productId, 10.0, 100, t0 - 200L);
            seedOrders(orphan);
            var request = RequestFixtures.cancelReq(orphan, t0);
            assertTrue(outbox.submit(activeProfile(), request));
            seedOrders();

            eventBus.post(new OrderChatEvent.BuyOrderCancelled(t0 + 10L, 1_000.0));

            assertTrue(orders().isEmpty());
            assertTrue(outbox.buffer().pending(activeProfile()).isEmpty());
            assertTrue(outbox.buffer().outcomes().stream()
                    .anyMatch(outcome -> outcome.request().id().equals(request.id())
                            && outcome.kind() instanceof OrderRequestBuffer.OutcomeKind.Discarded));
            assertTrue(eventBus.allEvents().isEmpty());
            AuditAssertions.assertNoEntries(audit.entries());
        }
    }
}
