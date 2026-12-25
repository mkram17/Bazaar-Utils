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
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.PlayerAccountUpgrades.BazaarFlipper;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser.ParsedConfirmation;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser.PlacementRejection;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderProgress;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("OrderPlacedDataSource — chat order placement resolution")
class OrderPlacedDataSourceTest {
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

    @RegisterExtension
    final PlayerChatFixture playerChat = PlayerChatFixture.extension();

    private final Map<String, String> products = new LinkedHashMap<>();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void registerSource() {
        products.clear();
        BazaarConversionsTestBridge.seedDefaults();
        eventBus.register(new OrderPlacedDataSource());
    }

    @AfterEach
    void resetTaxOverride() {
        TaxContext.QUAD_TAXES_OVERRIDE.reset();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Request-backed placements")
    class RequestBackedPlacement {
        @Test
        @DisplayName("Pending BUY request uses exact unit price over rounded chat total")
        void pendingBuyRequestUsesExactPrice() {
            long t0 = BASE_TIME_MS;
            String buyId = "BOOSTER_COOKIE";
            String buyName = "Booster Cookie";
            registerProduct(buyId, buyName);
            profile.setCoop(false);

            var validReq = RequestFixtures.place(buyId).name(buyName).buy().price(3_333.5).volume(3).at(t0).build();
            assertTrue(submitRequest(validReq));

            eventBus.post(new OrderChatEvent.BuyOrderCreated(t0 + 50L, buyName, 10_000.0, 3));

            assertEquals(1, orders().size());
            Order buyOrder = orders().getFirst();
            OrderAssertions.assertBuyOrder(buyOrder, buyId, 3_333.5, 3);
            assertEquals(OrderAttribution.Self.INSTANCE, buyOrder.attribution());
            assertTrue(outbox.buffer().pending(profile.requireActiveProfile()).isEmpty());
            var tombstones = outbox.buffer().tombstones(profile.requireActiveProfile());
            assertEquals(1, tombstones.size());
            assertEquals(OrderPlacedDataSource.class, tombstones.getFirst().source());

            BookAssertions.assertLevel(BookAssertions.assertBestBid(BazaarDataRegistry.get(buyId), 3_333.5, 3L), 3_333.5, 3L, 1);
            assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Placed.class).size());
            assertEquals(1, eventBus.emittedEvents(BazaarDataUpdateEvent.class).size());

            String expectedPath = "request(" + validReq.id().toString().substring(0, 8) + ")";
            var entry = AuditAssertions.assertSingleEntry(audit.entries(), expectedPath, "Placed 3x");
            assertEquals("OrderPlacedDataSource", entry.source());
            assertNotNull(entry.order());
            assertEquals(buyOrder.id(), entry.order().id());
            AuditAssertions.assertDumpContains(
                    audit.plainBody(), "OrderPlacedDataSource -> Placed 3x", "path: " + expectedPath);
        }

        @Test
        @DisplayName("Rejected draft is ignored and valid chat confirmation falls back with SelfInCoop")
        void rejectedDraftIgnoredAndFallsBack() {
            long t0 = BASE_TIME_MS;
            profile.setCoop(true);
            TaxContext.QUAD_TAXES_OVERRIDE.set(false);
            profile.setFlipperTier(BazaarFlipper.NOT_UPGRADED);

            String sellId = "ENCHANTED_SUGAR";
            String sellName = "Enchanted Sugar";
            registerProduct(sellId, sellName);

            var rejected = new ParsedConfirmation.Rejected(
                    new TransactionConfirmationParser.RawOrderDraft(sellName, sellId, TransactionType.Side.SELL, 999.0, 100),
                    PlacementRejection.OVERBIDDING_TOO_MUCH);
            var rejectedReq = RequestFixtures.placeReq(UUID.randomUUID(), t0 + 100L, rejected);
            assertTrue(rejectedReq.expectsRejection());
            assertTrue(submitRequest(rejectedReq));

            eventBus.post(new OrderChatEvent.SellOfferCreated(t0 + 150L, sellName, 1_975.0, 100));

            Order sellOrder = orders().stream()
                    .filter(order -> order.productId().equals(sellId))
                    .findFirst()
                    .orElseThrow();
            OrderAssertions.assertSellOrder(sellOrder, sellId, 20.0, 100);
            assertEquals(OrderAttribution.SelfInCoop.INSTANCE, sellOrder.attribution());
            assertEquals(1, outbox.buffer().pending(profile.requireActiveProfile()).size());
            assertEquals(rejectedReq.id(), outbox.buffer().pending(profile.requireActiveProfile()).getFirst().id());
            BookAssertions.assertBestAsk(BazaarDataRegistry.get(sellId), 20.0, 100L);

            var entry = AuditAssertions.assertSingleEntry(audit.entries(), "fallback", "Placed 100x");
            assertEquals("OrderPlacedDataSource", entry.source());
            assertNotNull(entry.order());
            assertEquals(sellOrder.id(), entry.order().id());
            AuditAssertions.assertDumpContains(
                    audit.plainBody(), "OrderPlacedDataSource -> Placed 100x", "path: fallback");
        }

        @Test
        @DisplayName("Screen-reconciled tombstone skips duplicate chat placement")
        void screenReconciledTombstoneSkipsDuplicate() {
            long t0 = BASE_TIME_MS;
            String productId = "MITHRIL";
            String productName = "Mithril";
            registerProduct(productId, productName);

            var request = RequestFixtures.place(productId).name(productName).buy().price(15.0).volume(64).at(t0).build();
            assertTrue(submitRequest(request));
            OrderRequestAPI.reconcile(
                    profile.requireActiveProfile(),
                    request.id(),
                    new BazaarDataOrigin.OrdersScreen(t0 + 20L, "screen-1"),
                    OrdersScreenDataSource.class);

            eventBus.post(new OrderChatEvent.BuyOrderCreated(t0 + 40L, productName, 960.0, 64));

            assertTrue(orders().isEmpty());
            assertTrue(BazaarDataQuery.product(productId).isEmpty());
            assertTrue(eventBus.allEvents().isEmpty());
            assertTrue(outbox.buffer().tombstones(profile.requireActiveProfile()).isEmpty());
            AuditAssertions.assertNoEntries(audit.entries());
        }
    }

    @Nested
    @DisplayName("Book crossing and maker inference")
    class BookCrossingAndMakerInference {
        @Test
        @DisplayName("Crossing BUY partially fills against asks and rests remaining volume on bids")
        void crossingBuyPartiallyFillsAndRestsRemaining() {
            long t0 = BASE_TIME_MS;
            String partialId = "ENCHANTED_DIAMOND";
            String partialName = "Enchanted Diamond";
            registerProduct(partialId, partialName);

            var snap = new BazaarDataOrigin.ApiSnapshot(t0 - 100L);
            BookFixtures.product(partialId).origin(snap).ask(10.0, 100L, 1).seed();
            BookFixtures.product(partialId).origin(snap).ask(12.0, 50L, 1).seed();

            var request = RequestFixtures.place(partialId).name(partialName).buy().price(11.0).volume(150).at(t0).build();
            assertTrue(submitRequest(request));

            eventBus.post(new OrderChatEvent.BuyOrderCreated(t0 + 30L, partialName, 1_650.0, 150));

            Order placedBuy = orders().stream()
                    .filter(order -> order.productId().equals(partialId))
                    .findFirst()
                    .orElseThrow();
            assertEquals(new PriceInfo.Exact(11.0), placedBuy.price());
            assertEquals(OrderProgress.predicted(100), placedBuy.progress());
            assertInstanceOf(OrderStatus.Partial.class, placedBuy.status());
            assertEquals(50, placedBuy.unfilledAmount());

            var partialBook = BazaarDataQuery.product(partialId).orElseThrow();
            assertTrue(partialBook.asks().at(10.0).isEmpty());
            assertEquals(50L, partialBook.asks().at(12.0).orElseThrow().totalVolume());
            assertEquals(50L, partialBook.bids().at(11.0).orElseThrow().totalVolume());

            assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Placed.class).size());
            var partialEvents = eventBus.emittedEvents(UserOrderEvent.PartiallyFilled.class);
            assertEquals(1, partialEvents.size());
            assertEquals(100, partialEvents.getFirst().getFilledDelta());
            assertEquals(1, eventBus.emittedEvents(BazaarDataUpdateEvent.class).size());

            String expectedPath = "request(" + request.id().toString().substring(0, 8) + ")";
            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderPlacedDataSource", expectedPath, "Placed 150x", placedBuy.id());
            AuditAssertions.assertDumpContains(audit.plainBody(), "OrderPlacedDataSource -> Placed 150x");
        }

        @Test
        @DisplayName("Crossing into tracked resting maker level infers maker fill")
        void crossingIntoTrackedMakerInfersMakerFill() {
            long t0 = BASE_TIME_MS;
            String makerId = "ENCHANTED_GOLD";
            String makerName = "Enchanted Gold";
            registerProduct(makerId, makerName);

            BookFixtures.product(makerId).apiAt(t0 - 100L).ask(10.0, 150L, 1).seed();
            Order makerSell = OrderFixtures.sellOrder(makerId, 10.0, 150, t0 - 500L);
            seedOrders(makerSell);

            var makerReq = RequestFixtures.place(makerId).name(makerName).buy().price(11.0).volume(100).at(t0 + 40L).build();
            assertTrue(submitRequest(makerReq));

            eventBus.post(new OrderChatEvent.BuyOrderCreated(t0 + 50L, makerName, 1_100.0, 100));

            Order updatedMaker = Order.findById(orders(), makerSell.id()).orElseThrow();
            assertEquals(100, updatedMaker.filledAmount());
            assertEquals(OrderProgress.predicted(100), updatedMaker.progress());
            assertInstanceOf(OrderStatus.Partial.class, updatedMaker.status());
            assertEquals(50L, BazaarDataQuery.product(makerId).orElseThrow().asks().at(10.0).orElseThrow().totalVolume());

            assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Placed.class).size());
            assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Filled.class).size());
            var makerPartialEvents = eventBus.emittedEvents(UserOrderEvent.PartiallyFilled.class);
            assertEquals(1, makerPartialEvents.size());
            assertEquals(makerSell.id(), makerPartialEvents.getFirst().getOrder().id());
            assertEquals(100, makerPartialEvents.getFirst().getFilledDelta());
            assertEquals(1, eventBus.emittedEvents(BazaarDataUpdateEvent.class).size());

            assertEquals(2, audit.entries().size());
            var inferredAudit = audit.entries().getFirst();
            assertEquals("FillInference", inferredAudit.source());
            assertEquals("Inferred fill +100x", inferredAudit.summary());
            assertNotNull(inferredAudit.order());
            assertEquals(makerSell.id(), inferredAudit.order().id());

            var placedAudit = audit.entries().get(1);
            String expectedPath = "request(" + makerReq.id().toString().substring(0, 8) + ")";
            assertEquals("OrderPlacedDataSource", placedAudit.source());
            assertEquals("Placed 100x", placedAudit.summary());
            assertEquals(expectedPath, placedAudit.path());
            assertNotNull(placedAudit.order());
            assertEquals(makerId, placedAudit.order().productId());

            String dump = audit.plainBody();
            assertTrue(dump.contains("OrderPlacedDataSource -> Placed 100x"));
            assertTrue(dump.contains("path: " + expectedPath));
        }
    }

    @Nested
    @DisplayName("Fallback total inversion")
    class FallbackTotalInversion {
        @Test
        @DisplayName("Fallback BUY inverts exact displayed total via fromBuyOrderTotal")
        void fallbackBuyInvertsExactTotal() {
            long t0 = BASE_TIME_MS;
            String exactId = "ENCHANTED_REDSTONE";
            String exactName = "Enchanted Redstone";
            registerProduct(exactId, exactName);

            eventBus.post(new OrderChatEvent.BuyOrderCreated(t0, exactName, 1_250.0, 100));

            Order exactOrder = orders().stream()
                    .filter(order -> order.productId().equals(exactId))
                    .findFirst()
                    .orElseThrow();
            assertEquals(new PriceInfo.Exact(12.5), exactOrder.price());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderPlacedDataSource", "fallback", "Placed 100x", exactOrder.id());
            AuditAssertions.assertDumpContains(audit.plainBody(), "OrderPlacedDataSource -> Placed 100x");
        }

        @Test
        @DisplayName("Fallback BUY recovers implied price interval when displayed total is rounded")
        void fallbackBuyInvertsImpliedTotal() {
            long t0 = BASE_TIME_MS;
            String impliedId = "JACOBS_TICKET";
            String impliedName = "Jacob's Ticket";
            registerProduct(impliedId, impliedName);

            eventBus.post(new OrderChatEvent.BuyOrderCreated(t0 + 10L, impliedName, 10_000.0, 3));

            Order impliedOrder = orders().stream()
                    .filter(order -> order.productId().equals(impliedId))
                    .findFirst()
                    .orElseThrow();
            var implied = assertInstanceOf(PriceInfo.Implied.class, impliedOrder.price());
            assertEquals(3_333.4, implied.minPrice(), 1e-9);
            assertEquals(3_333.5, implied.maxPrice(), 1e-9);

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderPlacedDataSource", "fallback", "Placed 3x", impliedOrder.id());
        }

        @Test
        @DisplayName("Fallback SELL recovers post-tax unit price under normal tax")
        void fallbackSellRecoversNormalTax() {
            long t0 = BASE_TIME_MS;
            profile.setFlipperTier(BazaarFlipper.NOT_UPGRADED);

            String normalId = "ENCHANTED_LAPIS_LAZULI";
            String normalName = "Enchanted Lapis Lazuli";
            registerProduct(normalId, normalName);
            TaxContext.QUAD_TAXES_OVERRIDE.set(false);

            eventBus.post(new OrderChatEvent.SellOfferCreated(t0, normalName, 1_975.0, 100));

            Order normalOrder = orders().stream()
                    .filter(order -> order.productId().equals(normalId))
                    .findFirst()
                    .orElseThrow();
            assertEquals(new PriceInfo.Exact(20.0), normalOrder.price());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderPlacedDataSource", "fallback", "Placed 100x", normalOrder.id());
        }

        @Test
        @DisplayName("Fallback SELL recovers post-tax unit price under quad taxes")
        void fallbackSellRecoversQuadTax() {
            long t0 = BASE_TIME_MS;
            profile.setFlipperTier(BazaarFlipper.NOT_UPGRADED);

            String quadId = "ENCHANTED_EMERALD";
            String quadName = "Enchanted Emerald";
            registerProduct(quadId, quadName);
            TaxContext.QUAD_TAXES_OVERRIDE.set(true);

            eventBus.post(new OrderChatEvent.SellOfferCreated(t0 + 10L, quadName, 1_900.0, 100));

            Order quadOrder = orders().stream()
                    .filter(order -> order.productId().equals(quadId))
                    .findFirst()
                    .orElseThrow();
            assertEquals(new PriceInfo.Exact(20.0), quadOrder.price());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderPlacedDataSource", "fallback", "Placed 100x", quadOrder.id());
            AuditAssertions.assertDumpContains(audit.plainBody(), "path: fallback");
        }
    }

    @Nested
    @DisplayName("Rejected and error paths")
    class RejectedAndErrorPaths {
        @Test
        @DisplayName("Fallback SELL with misconfigured tax skips placement and warns")
        void misconfiguredSellTaxSkipsAndWarns() {
            long t0 = BASE_TIME_MS;
            String productId = "ENCHANTED_QUARTZ";
            String productName = "Enchanted Quartz";
            registerProduct(productId, productName);
            profile.setFlipperTier(BazaarFlipper.NOT_UPGRADED);
            TaxContext.QUAD_TAXES_OVERRIDE.set(false);

            eventBus.post(new OrderChatEvent.SellOfferCreated(t0, productName, 1_900.0, 100));

            assertEquals(1, playerChat.throttledWarnings().size());
            assertTrue(playerChat.throttledWarnings().getFirst().message().contains("Bazaar Flipper tier"));

            assertTrue(orders().isEmpty());
            assertTrue(BazaarDataQuery.product(productId).isEmpty());
            assertTrue(eventBus.allEvents().isEmpty());
            AuditAssertions.assertNoEntries(audit.entries());
        }

        @Test
        @DisplayName("Unresolved product reports error without mutating orders or events")
        void unresolvedProductReportsWithoutMutation() {
            long t0 = BASE_TIME_MS;

            eventBus.post(new OrderChatEvent.BuyOrderCreated(t0, "Unknown Mystery Widget", 500.0, 10));

            assertEquals(1, playerChat.throttledCommands().size());
            var hint = playerChat.throttledCommands().getFirst();
            assertEquals("bu updateresources", hint.command());
            assertTrue(hint.message().getString().contains("Unknown Mystery Widget"));

            assertTrue(orders().isEmpty());
            assertTrue(eventBus.allEvents().isEmpty());
            AuditAssertions.assertNoEntries(audit.entries());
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
