package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversionsTestBridge;
import com.github.mkram17.bazaarutils.data.stored.ProfileFlagsStorage;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.assertions.AuditAssertions;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BazaarDataRegistryFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.PlayerAccountUpgrades;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxContext;
import com.github.mkram17.bazaarutils.utils.debug.DebugBuilder;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerManager;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;
import tech.thatgravyboat.skyblockapi.api.events.screen.PlayerInventoryChangeEvent;

import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("SellableAPI")
class SellableApiTest {
    @Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @Order(2)
    @RegisterExtension
    final BazaarDataRegistryFixture dataRegistry = BazaarDataRegistryFixture.extension();

    @Order(3)
    @RegisterExtension
    final ProfileSessionFixture profileSession = ProfileSessionFixture.extension();

    @Order(4)
    @RegisterExtension
    final BazaarScreenFixture screenFixture = BazaarScreenFixture.extension();

    @Order(5)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    @Order(6)
    @RegisterExtension
    final PlayerChatFixture playerChat = PlayerChatFixture.extension();

    private Inventory playerInventory;

    private MockedStatic<ProductInfo> productInfoMock;

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void setUp() {
        BazaarConversionsTestBridge.seedDefaults(Map.of(
                "MITHRIL", "Mithril",
                "GOLD_INGOT", "Gold Ingot",
                "FIG_LOG", "Fig Log",
                "NO_ORDERS_ITEM", "No Orders Item"));
        TaxContext.QUAD_TAXES_OVERRIDE.set(false);
        playerInventory = StubContainer.stubPlayerInventory();
        LocalPlayer player = mock(LocalPlayer.class, Mockito.withSettings().stubOnly());
        when(player.getInventory()).thenReturn(playerInventory);
        profileSession.setLocalPlayer(player);

        productInfoMock = Mockito.mockStatic(ProductInfo.class);
        productInfoMock.when(() -> ProductInfo.fromItemStack(any(ItemStack.class))).thenAnswer(invocation -> {
            ItemStack stack = invocation.getArgument(0, ItemStack.class);
            if (stack.isEmpty()) return Optional.empty();
            return ProductInfo.fromDisplayName(stack.getHoverName().getString());
        });
        productInfoMock.when(() -> ProductInfo.fromDisplayName(any(String.class))).thenCallRealMethod();

        eventBus.register(new SellableAPI());
    }

    @AfterEach
    void tearDown() {
        try {
            eventBus.post(new ProfileChangeEvent("cleanup"));
            TaxContext.QUAD_TAXES_OVERRIDE.reset();
        } finally {
            if (productInfoMock != null) {
                productInfoMock.close();
                productInfoMock = null;
            }
        }
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("SellableLayout resolution and parsing")
    class LayoutResolutionAndParsing {
        @ParameterizedTest(name = "{0}")
        @MethodSource("overviewAndCatalogScreens")
        @DisplayName("parses InstantSell, SellSacks, and stamps matching player targets across all overview and catalog screens")
        void parsesAcrossOverviewAndCatalogScreens(ScreenCase testCase) {
            ItemStack mithril = ItemInfoFixtures.itemStack("Mithril");
            ItemStack gold = ItemInfoFixtures.itemStack("Gold Ingot");
            playerInventory.setItem(0, mithril);
            playerInventory.setItem(1, gold);

            StubContainer container = StubContainer.chest(testCase.rows())
                    .put(testCase.instantSlot(), ItemInfoFixtures.itemStack(
                            Items.CHEST, "Sell Inventory Now",
                            " 64x Mithril for 640 coins"))
                    .put(testCase.sacksSlot(), ItemInfoFixtures.itemStack(
                            Items.CAULDRON, "Sell Sacks Now",
                            " 128x Gold Ingot for 1,280 coins"));
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            screenFixture.setCurrentScreen(screen, testCase.type());
            eventBus.post(container.loadedEvent(screen, testCase.type(), "Bazaar ➜ Test"));

            assertTrue(SellableAPI.InstantSell.hasResult());
            assertEquals(1, SellableAPI.InstantSell.orders().size());
            assertEquals("MITHRIL", SellableAPI.InstantSell.orders().getFirst().getProductId());

            assertTrue(SellableAPI.SellSacks.hasResult());
            assertEquals(1, SellableAPI.SellSacks.orders().size());
            assertEquals("GOLD_INGOT", SellableAPI.SellSacks.orders().getFirst().getProductId());

            assertEquals(Optional.of(TransactionType.INSTANT_SELL), SellableAPI.Targets.get(mithril));
            assertTrue(SellableAPI.Targets.get(gold).isEmpty());
        }

        @Test
        @DisplayName("parses PRODUCT_PAGE single-product lore and reconciles observed tax into ProfileFlagsStorage")
        void parsesProductPageAndReconcilesObservedTax() {
            profileSession.setFlipperTier(PlayerAccountUpgrades.BazaarFlipper.NOT_UPGRADED);
            ItemStack mithril = ItemInfoFixtures.itemStack("Mithril");
            playerInventory.setItem(0, mithril);

            StubContainer container = StubContainer.chest(4)
                    .put(11, ItemInfoFixtures.itemStack(
                            Items.HOPPER, "Sell Instantly",
                            "Mithril",
                            "Amount: 64x",
                            "Total: 640 coins",
                            "Current tax: 1.0%"))
                    .put(29, ItemInfoFixtures.itemStack(
                            Items.CAULDRON, "Sell Sacks Now",
                            " 32x Mithril for 320 coins"));
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            screenFixture.setCurrentScreen(screen, BazaarScreenType.PRODUCT_PAGE);
            eventBus.post(container.loadedEvent(screen, BazaarScreenType.PRODUCT_PAGE, "Bazaar ➜ Mithril"));

            assertEquals(1, SellableAPI.InstantSell.orders().size());
            assertEquals("MITHRIL", SellableAPI.InstantSell.orders().getFirst().getProductId());
            assertEquals(Optional.of(TransactionType.INSTANT_SELL), SellableAPI.Targets.get(mithril));
            assertEquals(
                    PlayerAccountUpgrades.BazaarFlipper.SECOND_TIER,
                    ProfileFlagsStorage.effectiveBazaarFlipperTier(profileSession.requireActiveProfile()));
        }

        Stream<ScreenCase> overviewAndCatalogScreens() {
            return Stream.of(
                    new ScreenCase("MAIN_PAGE (54)", BazaarScreenType.MAIN_PAGE, 6, 47, 48),
                    new ScreenCase("SEARCH_PAGE (54)", BazaarScreenType.SEARCH_PAGE, 6, 47, 48),
                    new ScreenCase("PRODUCTS_CATALOG_PAGE (45)", BazaarScreenType.PRODUCTS_CATALOG_PAGE, 5, 38, 42),
                    new ScreenCase("PRODUCTS_CATALOG_PAGE (54)", BazaarScreenType.PRODUCTS_CATALOG_PAGE, 6, 47, 51));
        }

        record ScreenCase(String label, BazaarScreenType type, int rows, int instantSlot, int sacksSlot) {
            @Override
            public String toString() {
                return label;
            }
        }
    }

    @Nested
    @DisplayName("OtherItems and live PlayerInventoryChangeEvent stamping")
    class OtherItemsAndLiveStamping {
        @Test
        @DisplayName("stamps volume-bounded OtherItems with active buy orders on MAIN_PAGE/SEARCH_PAGE only")
        void stampsOtherItemsOnOverviewScreensOnly() {
            BookFixtures.product("FIG_LOG").apiAt(1_000L).bid(10.0, 100, 1).seed();

            ItemStack fig1 = ItemInfoFixtures.itemStack("Fig Log");
            fig1.setCount(30);
            ItemStack fig2 = ItemInfoFixtures.itemStack("Fig Log");
            fig2.setCount(30);
            ItemStack noOrders = ItemInfoFixtures.itemStack("No Orders Item");
            noOrders.setCount(10);
            playerInventory.setItem(9, noOrders);
            playerInventory.setItem(10, fig1);
            playerInventory.setItem(11, fig2);

            // On PRODUCTS_CATALOG_PAGE, OtherItems must NOT stamp Targets.
            StubContainer catalog = StubContainer.chest(6)
                    .put(47, ItemInfoFixtures.itemStack(
                            Items.CHEST, "Sell Inventory Now",
                            " 10x Mithril for 100 coins",
                            " 30x Other items for 300 coins"));
            ContainerScreen catalogScreen = catalog.asContainerScreen(playerInventory);
            screenFixture.setCurrentScreen(catalogScreen, BazaarScreenType.PRODUCTS_CATALOG_PAGE);
            eventBus.post(catalog.loadedEvent(catalogScreen, BazaarScreenType.PRODUCTS_CATALOG_PAGE, "Bazaar ➜ Catalog"));
            assertTrue(SellableAPI.Targets.get(fig1).isEmpty());
            assertTrue(SellableAPI.Targets.get(fig2).isEmpty());

            // On MAIN_PAGE, volumeBound=30 stamps fig1 (30) and stops before fig2, skipping noOrders.
            StubContainer main = StubContainer.chest(6)
                    .put(47, ItemInfoFixtures.itemStack(
                            Items.CHEST, "Sell Inventory Now",
                            " 10x Mithril for 100 coins",
                            " 30x Other items for 300 coins"));
            ContainerScreen mainScreen = main.asContainerScreen(playerInventory);
            screenFixture.setCurrentScreen(mainScreen, BazaarScreenType.MAIN_PAGE);
            eventBus.post(main.loadedEvent(mainScreen, BazaarScreenType.MAIN_PAGE, "Bazaar ➜ Main"));
            assertTrue(SellableAPI.Targets.get(noOrders).isEmpty());
            assertEquals(Optional.of(TransactionType.INSTANT_SELL), SellableAPI.Targets.get(fig1));
            assertTrue(SellableAPI.Targets.get(fig2).isEmpty());

            // Live PlayerInventoryChangeEvent stamps new matching stacks on MAIN_PAGE.
            ItemStack arrivedMithril = ItemInfoFixtures.itemStack("Mithril");
            ItemStack arrivedFig = ItemInfoFixtures.itemStack("Fig Log");
            ItemStack arrivedNoOrders = ItemInfoFixtures.itemStack("No Orders Item");
            eventBus.post(new PlayerInventoryChangeEvent(main.playerSlot(mainScreen, 2), arrivedMithril));
            eventBus.post(new PlayerInventoryChangeEvent(main.playerSlot(mainScreen, 3), arrivedFig));
            eventBus.post(new PlayerInventoryChangeEvent(main.playerSlot(mainScreen, 4), arrivedNoOrders));

            assertEquals(Optional.of(TransactionType.INSTANT_SELL), SellableAPI.Targets.get(arrivedMithril));
            assertEquals(Optional.of(TransactionType.INSTANT_SELL), SellableAPI.Targets.get(arrivedFig));
            assertTrue(SellableAPI.Targets.get(arrivedNoOrders).isEmpty());
        }
    }

    @Nested
    @DisplayName("Cleanup and debug dump")
    class CleanupAndDebugDump {
        @Test
        @DisplayName("renders SellableSnapshot fields and clears live state on ScreenChange and history on ProfileChange")
        void rendersDumpAndClearsState() {
            ItemStack mithril = ItemInfoFixtures.itemStack("Mithril");
            playerInventory.setItem(0, mithril);

            StubContainer container = StubContainer.chest(4)
                    .put(11, ItemInfoFixtures.itemStack(
                            Items.HOPPER, "Sell Instantly",
                            "Mithril",
                            "Amount: 64x",
                            "Total: 640 coins",
                            "Current tax: 1.0%"));
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            screenFixture.setCurrentScreen(screen, BazaarScreenType.PRODUCT_PAGE);
            eventBus.post(container.loadedEvent(screen, BazaarScreenType.PRODUCT_PAGE, "Bazaar ➜ Mithril"));

            @SuppressWarnings("unchecked")
            var keyed = (DebugDumpEntry.KeyedScreen<SellableAPI.SellableSnapshot>) SellableAPI.DUMP;
            SellableAPI.SellableSnapshot snapshot;
            String body;
            try (MockedStatic<ContainerManager> manager = Mockito.mockStatic(ContainerManager.class)) {
                manager.when(ContainerManager::getTitle).thenReturn(Optional.of("Bazaar ➜ Mithril"));
                snapshot = keyed.activeSnapshot().get().orElseThrow();
                body = DebugBuilder.build("Sellable", snapshot).toPlainBody();
            }
            AuditAssertions.assertDumpContains(
                    body,
                    "PRODUCT_PAGE",
                    "Bazaar ➜ Mithril",
                    "Observed Tax",
                    "MITHRIL",
                    "InstantSell");

            // ScreenChange clears live state while keeping snapshot history.
            eventBus.post(new ScreenChangeEvent.Post(screen, mock(Screen.class)));
            assertFalse(SellableAPI.InstantSell.hasResult());
            assertEquals(0, SellableAPI.Targets.count());
            assertFalse(keyed.history().snapshot().isEmpty());

            // ProfileChange clears both live state and snapshot history.
            eventBus.post(new ProfileChangeEvent("switch"));
            assertTrue(keyed.history().snapshot().isEmpty());
        }
    }
}
