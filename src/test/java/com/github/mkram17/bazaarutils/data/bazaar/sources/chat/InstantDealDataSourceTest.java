package com.github.mkram17.bazaarutils.data.bazaar.sources.chat;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataQuery;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataRegistry;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversionsTestBridge;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.events.bazaar.chat.market.InstantDealChatEvent;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.assertions.AuditAssertions;
import com.github.mkram17.bazaarutils.testsupport.assertions.BookAssertions;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BazaarDataRegistryFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.RequestFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.pipeline.OrderResolutionAuditFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.InMemoryOrderStore;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderProgress;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("InstantDealDataSource — instant buy/sell book walk")
class InstantDealDataSourceTest {
    private static final long BASE_TIME_MS = 1_000_000_000L;
    private static final ProfileKey PROFILE = RequestFixtures.profile("MainProfile");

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

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void registerSource() {
        BazaarConversionsTestBridge.seedDefaults(Map.of(
                "ENCHANTED_SUGAR", "Enchanted Sugar",
                "SUMMONING_EYE", "Summoning Eye"));
        eventBus.register(new InstantDealDataSource());
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Instant buy book walk")
    class InstantBuyWalk {
        @Test
        @DisplayName("Instant buy walks multi-level asks and infers exclusive sell")
        void instantBuyWalksAsksAndInfersExclusiveSell() {
            long t0 = BASE_TIME_MS;
            String productId = "ENCHANTED_MITHRIL";
            String productName = "Enchanted Mithril";

            var snap = new BazaarDataOrigin.ApiSnapshot(t0 - 100L);
            BookFixtures.product(productId).origin(snap).ask(10.0, 40L, 1).seed();
            BookFixtures.product(productId).origin(snap).ask(12.0, 100L, 2).seed();
            BookFixtures.product(productId).origin(snap).ask(15.0, 100L, 1).seed();

            // Pre-session placedAt (unexpired at t0) verifies FillInference.Eligibility.ALWAYS accepts pre-session orders.
            Order sellA = OrderFixtures.sellOrder(productId, 12.0, 40, t0 - 600_000L);
            Order sellB = OrderFixtures.sellOrder(productId, 12.0, 60, t0 - 500_000L);
            Order sellC = OrderFixtures.sellOrder(productId, 15.0, 100, t0 - 200L);
            orderStore.seed(PROFILE, sellA, sellB, sellC);

            eventBus.post(new InstantDealChatEvent.InstantBuy(t0, productName, 1_120.0, 100));

            var book = BazaarDataQuery.product(productId).orElseThrow();
            assertTrue(book.asks().at(10.0).isEmpty());
            BookAssertions.assertBestAsk(registry.productData(productId), 12.0, 40L);
            assertEquals(100L, book.asks().at(15.0).orElseThrow().totalVolume());

            Order afterA = Order.findById(orderStore.orders(PROFILE), sellA.id()).orElseThrow();
            Order afterB = Order.findById(orderStore.orders(PROFILE), sellB.id()).orElseThrow();
            Order afterC = Order.findById(orderStore.orders(PROFILE), sellC.id()).orElseThrow();
            assertTrue(afterA.isFilled());
            assertEquals(OrderProgress.predicted(40), afterA.progress());
            assertInstanceOf(OrderStatus.Partial.class, afterB.status());
            assertEquals(OrderProgress.predicted(20), afterB.progress());
            assertInstanceOf(OrderStatus.Set.class, afterC.status());

            assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Filled.class).size());
            assertEquals(1, eventBus.emittedEvents(UserOrderEvent.PartiallyFilled.class).size());
            assertEquals(1, eventBus.emittedEvents(BazaarDataUpdateEvent.class).size());
        }
    }

    @Nested
    @DisplayName("Instant sell book walk")
    class InstantSellWalk {
        @Test
        @DisplayName("Instant sell walks bids and infers partial buy")
        void instantSellWalksBidsAndInfersPartialBuy() {
            long t0 = BASE_TIME_MS;
            String productId = "ENCHANTED_SUGAR";
            String productName = "Enchanted Sugar";

            var snap = new BazaarDataOrigin.ApiSnapshot(t0 - 100L);
            BookFixtures.product(productId).origin(snap).bid(20.0, 100L, 1).seed();
            BookFixtures.product(productId).origin(snap).bid(18.0, 50L, 1).seed();

            Order buy1 = OrderFixtures.buyOrder(productId, 20.0, 100, t0 - 200L);
            orderStore.seed(PROFILE, buy1);

            // Post-tax coins are ignored; only volume (60) walks the bid book.
            eventBus.post(new InstantDealChatEvent.InstantSell(t0, productName, 1_185.0, 60));

            var book = BazaarDataQuery.product(productId).orElseThrow();
            BookAssertions.assertBestBid(registry.productData(productId), 20.0, 40L);
            assertEquals(50L, book.bids().at(18.0).orElseThrow().totalVolume());

            Order after1 = Order.findById(orderStore.orders(PROFILE), buy1.id()).orElseThrow();
            assertInstanceOf(OrderStatus.Partial.class, after1.status());
            assertEquals(OrderProgress.predicted(60), after1.progress());

            var partialEvents = eventBus.emittedEvents(UserOrderEvent.PartiallyFilled.class);
            assertEquals(1, partialEvents.size());
            assertEquals(60, partialEvents.getFirst().getFilledDelta());
            assertEquals(1, eventBus.emittedEvents(BazaarDataUpdateEvent.class).size());
        }
    }

    @Nested
    @DisplayName("Shared level and unknown product guards")
    class SharedLevelAndUnknownProductGuards {
        @Test
        @DisplayName("Shared level never infers false fill")
        void sharedLevelNeverInfersFalseFill() {
            long t0 = BASE_TIME_MS;
            String productId = "BOOSTER_COOKIE";
            String productName = "Booster Cookie";

            // orderCount=2 with only 1 tracked order (100x) -> not exclusively occupied
            BookFixtures.product(productId).apiAt(t0 - 100L).bid(20.0, 150L, 2).seed();
            Order trackedBuy = OrderFixtures.buyOrder(productId, 20.0, 100, t0 - 200L);
            orderStore.seed(PROFILE, trackedBuy);

            eventBus.post(new InstantDealChatEvent.InstantSell(t0, productName, 900.0, 50));

            BookAssertions.assertBestBid(registry.productData(productId), 20.0, 100L);
            Order after = Order.findById(orderStore.orders(PROFILE), trackedBuy.id()).orElseThrow();
            assertInstanceOf(OrderStatus.Set.class, after.status());
            assertEquals(0, after.filledAmount());
            assertTrue(eventBus.emittedEvents(UserOrderEvent.class).isEmpty());
            assertEquals(1, eventBus.emittedEvents(BazaarDataUpdateEvent.class).size());
            AuditAssertions.assertNoEntries(audit.entries());
        }

        @Test
        @DisplayName("Unregistered product in registry is a no-op")
        void unregisteredProductIsNoop() {
            long t0 = BASE_TIME_MS;
            String productId = "SUMMONING_EYE";
            String productName = "Summoning Eye";

            assertNull(BazaarDataRegistry.get(productId));

            eventBus.post(new InstantDealChatEvent.InstantBuy(t0, productName, 500.0, 25));

            assertNull(BazaarDataRegistry.get(productId));
            assertTrue(eventBus.allEvents().isEmpty());
            AuditAssertions.assertNoEntries(audit.entries());
        }
    }
}
