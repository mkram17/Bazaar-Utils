package com.github.mkram17.bazaarutils.data.bazaar.sources.gui;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataRegistry;
import com.github.mkram17.bazaarutils.data.bazaar.book.BookCoverage;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversionsTestBridge;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.assertions.BookAssertions;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BazaarDataRegistryFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.RequestFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.pipeline.OrderResolutionAuditFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.InMemoryOrderStore;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.ProductLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("PageSummaryDataSource — product page summary reconciliation")
class PageSummaryDataSourceTest {
    private static final ProfileKey PROFILE = RequestFixtures.profile("MainProfile");

    private final AtomicLong clockMs = new AtomicLong(1_000_000_000L);

    @org.junit.jupiter.api.Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @org.junit.jupiter.api.Order(2)
    @RegisterExtension
    final BazaarDataRegistryFixture registry = BazaarDataRegistryFixture.extension();

    @org.junit.jupiter.api.Order(3)
    @RegisterExtension
    final OrderResolutionAuditFixture audit = OrderResolutionAuditFixture.extension(clockMs::get);

    @org.junit.jupiter.api.Order(4)
    @RegisterExtension
    final InMemoryOrderStore orderStore = InMemoryOrderStore.extension();

    @org.junit.jupiter.api.Order(5)
    @RegisterExtension
    final BazaarScreenFixture screenFixture = BazaarScreenFixture.extension();

    @org.junit.jupiter.api.Order(6)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void registerSource() {
        BazaarConversionsTestBridge.seedDefaults(Map.of(
                "ENCHANTED_SUGAR", "Enchanted Sugar",
                "RECOMBOBULATOR_3000", "Recombobulator 3000"));
        eventBus.register(new PageSummaryDataSource());
    }

    @AfterEach
    void resetTimer() {
        MinecraftTestSupport.resetSessionTimer();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Non-exhaustive 7-level window eviction")
    class NonExhaustiveWindowEviction {
        @Test
        @DisplayName("Seven-level window evicts interior gaps and preserves eighth-level boundary")
        void sevenLevelWindowEvictsGapAndPreservesEighth() {
            long now = System.currentTimeMillis();
            clockMs.set(now);

            String productId = "MITHRIL";

            long seedTs = now - 20_000L;
            var asks = List.of(
                    BookFixtures.apiLevel(10.0, 50, 1, seedTs),
                    BookFixtures.apiLevel(11.0, 50, 1, seedTs),
                    BookFixtures.apiLevel(12.0, 50, 1, seedTs),
                    BookFixtures.apiLevel(13.0, 50, 1, seedTs),
                    BookFixtures.apiLevel(14.0, 50, 1, seedTs),
                    BookFixtures.apiLevel(15.0, 50, 1, seedTs),
                    BookFixtures.apiLevel(16.0, 50, 1, seedTs),
                    BookFixtures.apiLevel(17.0, 50, 1, seedTs),
                    BookFixtures.apiLevel(18.0, 50, 1, seedTs)
            );
            var bids = List.of(
                    BookFixtures.apiLevel(9.0, 50, 1, seedTs),
                    BookFixtures.apiLevel(8.0, 50, 1, seedTs),
                    BookFixtures.apiLevel(7.0, 50, 1, seedTs),
                    BookFixtures.apiLevel(6.0, 50, 1, seedTs),
                    BookFixtures.apiLevel(5.0, 50, 1, seedTs),
                    BookFixtures.apiLevel(4.0, 50, 1, seedTs),
                    BookFixtures.apiLevel(3.0, 50, 1, seedTs),
                    BookFixtures.apiLevel(2.0, 50, 1, seedTs),
                    BookFixtures.apiLevel(1.0, 50, 1, seedTs)
            );
            var origin = new BazaarDataOrigin.ApiSnapshot(seedTs);
            var regData = BazaarDataRegistry.getOrCreate(productId);
            regData.apply(PriceType.INSTABUY, asks, origin, BookCoverage.of(origin, PriceType.INSTABUY, asks));
            regData.apply(PriceType.INSTASELL, bids, origin, BookCoverage.of(origin, PriceType.INSTASELL, bids));

            ItemInfo buyItem = ItemInfoFixtures.itemInfo(
                    15, "Create Buy Order",
                    "- 9.0 coins each | 50x in 1 order",
                    "- 8.0 coins each | 50x in 1 order",
                    "- 7.0 coins each | 50x in 1 order",
                    "- 6.0 coins each | 50x in 1 order",
                    "- 5.0 coins each | 50x in 1 order",
                    "- 4.0 coins each | 50x in 1 order",
                    "- 2.0 coins each | 50x in 1 order");
            ItemInfo sellItem = ItemInfoFixtures.itemInfo(
                    16, "Create Sell Offer",
                    "- 10.0 coins each | 50x from 1 offer",
                    "- 11.0 coins each | 50x from 1 offer",
                    "- 12.0 coins each | 50x from 1 offer",
                    "- 13.0 coins each | 50x from 1 offer",
                    "- 14.0 coins each | 50x from 1 offer",
                    "- 15.0 coins each | 50x from 1 offer",
                    "- 17.0 coins each | 50x from 1 offer");

            invokePageSummary(productId, buyItem, sellItem);

            var askLevels = registry.productData(productId).tradableLevels(PriceType.INSTABUY);
            assertFalse(askLevels.containsKey(16.0), "Missing level inside 7-level window must be evicted");
            assertTrue(askLevels.containsKey(18.0), "Level beyond 7-level boundary must be preserved");
            assertEquals(8, askLevels.size());
            BookAssertions.assertBestAsk(registry.productData(productId), 10.0, 50L);

            var bidLevels = registry.productData(productId).tradableLevels(PriceType.INSTASELL);
            assertFalse(bidLevels.containsKey(3.0), "Missing bid inside 7-level window must be evicted");
            assertTrue(bidLevels.containsKey(1.0), "Bid beyond 7-level boundary must be preserved");
            assertEquals(8, bidLevels.size());
            BookAssertions.assertBestBid(registry.productData(productId), 9.0, 50L);

            assertEquals(1, eventBus.emittedEvents(BazaarDataUpdateEvent.class).size());
        }
    }

    @Nested
    @DisplayName("Exhaustive splice and session fill inference")
    class ExhaustiveSpliceAndSessionInference {
        @Test
        @DisplayName("Zero-level exhaustive page evicts book and infers fill for session order")
        void zeroLevelPageEvictsBookAndInfersSessionFill() {
            if (TimeUtil.getModInitEpochMs() == 0L) {
                TimeUtil.ON_INIT.onModuleInit();
            }
            long sessionStart = TimeUtil.getModInitEpochMs();
            long now = sessionStart + 10_000L;
            clockMs.set(now);

            String productId = "ENCHANTED_SUGAR";

            BookFixtures.product(productId).apiAt(sessionStart - 10_000L).ask(15.0, 100L, 1).seed();
            BookFixtures.product(productId).apiAt(sessionStart - 10_000L).bid(10.0, 100L, 1).seed();

            Order sessionOrder = OrderFixtures.buyOrder(productId, 10.0, 100, sessionStart);
            orderStore.seed(PROFILE, sessionOrder);

            ItemInfo emptyBuy = ItemInfoFixtures.itemInfo(15, "Create Buy Order", "Click to place!");
            ItemInfo emptySell = ItemInfoFixtures.itemInfo(16, "Create Sell Offer", "Click to offer!");

            invokePageSummary(productId, emptyBuy, emptySell);

            assertTrue(registry.productData(productId).tradableLevels(PriceType.INSTABUY).isEmpty());
            assertTrue(registry.productData(productId).tradableLevels(PriceType.INSTASELL).isEmpty());

            Order updated = Order.findById(orderStore.orders(PROFILE), sessionOrder.id()).orElseThrow();
            assertEquals(100, updated.filledAmount());
            assertInstanceOf(OrderStatus.Filled.class, updated.status());

            assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Filled.class).size());
            assertEquals(1, eventBus.emittedEvents(BazaarDataUpdateEvent.class).size());
        }
    }

    @Nested
    @DisplayName("Cache lag protection and pre-session guards")
    class CacheLagAndPreSessionGuards {
        @Test
        @DisplayName("Recent OrderPlaced overlay within 2,500ms cache grace remains protected")
        void overlayWithinCacheGraceRemainsProtected() {
            long now = System.currentTimeMillis();
            clockMs.set(now);

            String productId = "BOOSTER_COOKIE";

            BazaarDataRegistry.getOrCreate(productId).updateOverlay(
                    PriceType.INSTASELL,
                    10.0,
                    ProductData.OverlayOp.place(100L),
                    new BazaarDataOrigin.OrderPlaced(now - 500L));

            ItemInfo emptyBuy = ItemInfoFixtures.itemInfo(15, "Create Buy Order", "Click to place!");
            ItemInfo emptySell = ItemInfoFixtures.itemInfo(16, "Create Sell Offer", "Click to offer!");

            invokePageSummary(productId, emptyBuy, emptySell);

            PriceLevel<?> protectedBid = registry.productData(productId).tradableLevels(PriceType.INSTASELL).get(10.0);
            assertNotNull(protectedBid, "Recent OrderPlaced overlay within 2,500ms cache grace must remain protected");
            assertEquals(100L, protectedBid.totalVolume());
            assertTrue(eventBus.emittedEvents(BazaarDataUpdateEvent.class).isEmpty());
        }

        @Test
        @DisplayName("Pre-session resumed order requires ProvenAbsent before inferring fill")
        void preSessionOrderRequiresProvenAbsentToInferFill() {
            if (TimeUtil.getModInitEpochMs() == 0L) {
                TimeUtil.ON_INIT.onModuleInit();
            }
            long sessionStart = TimeUtil.getModInitEpochMs();
            long now = sessionStart + 10_000L;
            long preSessionTs = sessionStart - 60_000L;
            clockMs.set(now);

            String productId = "RECOMBOBULATOR_3000";

            var seedOrigin = new BazaarDataOrigin.ApiSnapshot(preSessionTs);
            BazaarDataRegistry.getOrCreate(productId).apply(
                    PriceType.INSTASELL,
                    List.of(
                            BookFixtures.apiLevel(10.0, 100L, 1, preSessionTs),
                            BookFixtures.apiLevel(9.0, 100L, 1, preSessionTs)),
                    seedOrigin,
                    BookCoverage.FULL);

            Order presentOrder = OrderFixtures.buyOrder(productId, 10.0, 100, preSessionTs);
            Order absentOrder = OrderFixtures.buyOrder(productId, 9.0, 100, preSessionTs);
            orderStore.seed(PROFILE, presentOrder, absentOrder);

            // 1 bid level (< 7) -> exhaustive coverage: 10.0 is Present (volume dropped 100 -> 40), 9.0 is ProvenAbsent.
            ItemInfo buyItem = ItemInfoFixtures.itemInfo(
                    15, "Create Buy Order",
                    "- 10.0 coins each | 40x in 1 order");
            ItemInfo sellItem = ItemInfoFixtures.itemInfo(16, "Create Sell Offer", "Click to offer!");

            invokePageSummary(productId, buyItem, sellItem);

            Order afterPresent = Order.findById(orderStore.orders(PROFILE), presentOrder.id()).orElseThrow();
            assertEquals(0, afterPresent.filledAmount(),
                    "Pre-session order at a still-present level must not infer fill from volume drop");
            assertEquals(OrderStatus.Set.INSTANCE, afterPresent.status());

            Order afterAbsent = Order.findById(orderStore.orders(PROFILE), absentOrder.id()).orElseThrow();
            assertEquals(100, afterAbsent.filledAmount(),
                    "Pre-session order whose level is ProvenAbsent must infer full fill");
            assertInstanceOf(OrderStatus.Filled.class, afterAbsent.status());

            var filledEvents = eventBus.emittedEvents(UserOrderEvent.Filled.class);
            assertEquals(1, filledEvents.size());
            assertEquals(absentOrder.id(), filledEvents.getFirst().getOrder().id());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private void invokePageSummary(String productId, ItemInfo buyItem, ItemInfo sellItem) {
        ProductInfo productInfo = ProductInfo.fromProductId(productId).orElseThrow();
        StubContainer container = StubContainer.chest(4);
        container.put(ProductLayouts.Page.ITEM_DISPLAY, ItemInfoFixtures.itemStack(productInfo.getName()));
        container.put(ProductLayouts.Page.CREATE_BUY_ORDER, withItemType(buyItem.itemStack(), Items.FILLED_MAP));
        container.put(ProductLayouts.Page.CREATE_SELL_OFFER, withItemType(sellItem.itemStack(), Items.MAP));
        ContainerScreen screen = container.asContainerScreen();
        ContainerLoadedEvent event = container.loadedEvent(
                screen, BazaarScreenType.PRODUCT_PAGE, "Bazaar ➜ " + productInfo.getName());

        screenFixture.setCurrentScreen(screen, BazaarScreenType.PRODUCT_PAGE);
        eventBus.post(event);
    }

    private static ItemStack withItemType(ItemStack source, Item itemType) {
        ItemStack copy = new ItemStack(itemType, 1);
        var customName = source.get(DataComponents.CUSTOM_NAME);
        if (customName != null) copy.set(DataComponents.CUSTOM_NAME, customName);
        var lore = source.get(DataComponents.LORE);
        if (lore != null) copy.set(DataComponents.LORE, lore);
        return copy;
    }
}
