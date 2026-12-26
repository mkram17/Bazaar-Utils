package com.github.mkram17.bazaarutils.utils.bazaar.gui;

import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversionsTestBridge;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.ConfirmableLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.OrderConfirmLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.OrderOptionsLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.SellableLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.SignTriggerLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.BuyOrderLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.InstantLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OrderOptionsLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OrdersPageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OverviewLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.ProductLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.SellOfferLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.SettingsLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrdersPageGrid;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.ContainerLayout;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.ScreenLayout;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SignLayout;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotRegion;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotSpec;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@Tag("unit")
@DisplayName("BazaarLayouts & BazaarScreenType pairing")
class BazaarScreenTypeLayoutPairingTest {
    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Registry and 1:1 pairing invariants")
    class RegistryAndPairingInvariants {
        @ParameterizedTest(name = "{0}")
        @EnumSource(BazaarScreenType.class)
        @DisplayName("pairs every concrete screen 1:1 with a matching layout and keeps eager placeholders unregistered")
        void pairsEveryScreenTypeProperly(BazaarScreenType type) {
            Screen dummyScreen = mock(Screen.class);
            if (type.isEager()) {
                assertTrue(type.layout().isEmpty(), () -> "Eager placeholder " + type + " must not register a layout");
                assertTrue(BazaarLayouts.forContext(new ScreenContext(dummyScreen, type)).isEmpty());
                return;
            }

            ScreenLayout<BazaarScreenType> layout = type.layout().orElseThrow(
                    () -> new AssertionError("Missing ScreenLayout for " + type));
            assertEquals(type, layout.getScreen());
            assertTrue(layout.matches(new ScreenContext(dummyScreen, type)));
            assertSame(layout, BazaarLayouts.forContext(new ScreenContext(dummyScreen, type)).orElseThrow());
        }

        @Test
        @DisplayName("registers unique slot/region names and valid capability spec references across all 28 layouts")
        void validatesAllContainerSignAndCapabilityContracts() {
            List<ScreenLayout<BazaarScreenType>> all = BazaarLayouts.all();
            int containers = 0;
            int signs = 0;

            for (ScreenLayout<BazaarScreenType> layout : all) {
                switch (layout) {
                    case ContainerLayout<BazaarScreenType> container -> {
                        containers++;
                        assertFalse(container.getSlots().isEmpty() && container.getRegions().isEmpty());

                        Set<String> slotNames = new HashSet<>();
                        for (SlotSpec spec : container.getSlots()) {
                            assertTrue(slotNames.add(spec.name()),
                                    () -> "Duplicate SlotSpec '" + spec.name() + "' in " + container.getClass().getSimpleName());
                        }
                        Set<String> regionNames = new HashSet<>();
                        for (SlotRegion region : container.getRegions()) {
                            assertTrue(regionNames.add(region.name()),
                                    () -> "Duplicate SlotRegion '" + region.name() + "' in " + container.getClass().getSimpleName());
                        }
                        if (container instanceof ConfirmableLayout c) {
                            assertTrue(container.getSlots().contains(c.getConfirmSpec()));
                        }
                        if (container instanceof OrderOptionsLayout o) {
                            assertTrue(container.getSlots().contains(o.getCancelSpec()));
                        }
                        if (container instanceof SellableLayout s) {
                            assertTrue(container.getSlots().contains(s.getInstantSellSpec()));
                            s.getSellSacksSpec().ifPresent(spec -> assertTrue(container.getSlots().contains(spec)));
                        }
                        if (container instanceof SignTriggerLayout t) {
                            assertTrue(container.getSlots().contains(t.getSignTriggerSpec()));
                            assertTrue(all.contains(t.getSignLayout()));
                        }
                    }
                    case SignLayout<BazaarScreenType> sign -> {
                        signs++;
                        assertFalse(sign.getPromptLines().isEmpty(),
                                () -> "SignLayout " + sign.getClass().getSimpleName() + " should declare promptLines");
                    }
                }
            }

            assertEquals(21, containers);
            assertEquals(7, signs);
        }

        @Test
        @DisplayName("returns empty from forContext for null, non-Bazaar, and eager contexts")
        void returnsEmptyForNonConcreteContexts() {
            Screen dummy = mock(Screen.class);
            ScreenType foreignType = ScreenType.named("FOREIGN", screen -> false);

            assertTrue(BazaarLayouts.forContext(null).isEmpty());
            assertTrue(BazaarLayouts.forContext(new ScreenContext(dummy, null)).isEmpty());
            assertTrue(BazaarLayouts.forContext(new ScreenContext(dummy, foreignType)).isEmpty());
            assertTrue(BazaarLayouts.forContext(new ScreenContext(dummy, BazaarScreenType.CATALOG)).isEmpty());
            assertTrue(BazaarLayouts.as(null, SellableLayout.class).isEmpty());
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Capability lookups")
    class CapabilityLookups {
        @ParameterizedTest(name = "{0}")
        @MethodSource("capabilityCases")
        @DisplayName("matches exact screen sets for every capability interface")
        void matchesExactCapabilitySets(CapabilityCase testCase) {
            Screen dummy = mock(Screen.class);
            var matcher = BazaarLayouts.screensOf(testCase.capability());

            for (BazaarScreenType type : BazaarScreenType.values()) {
                ScreenContext context = new ScreenContext(dummy, type);
                boolean expected = testCase.expected().contains(type);
                assertEquals(expected, matcher.matches(context), () -> testCase.capability().getSimpleName() + " for " + type);
                assertEquals(expected, BazaarLayouts.as(context, testCase.capability()).isPresent(),
                        () -> "BazaarLayouts.as(" + type + ", " + testCase.capability().getSimpleName() + ")");
            }
        }

        Stream<CapabilityCase> capabilityCases() {
            return Stream.of(
                    new CapabilityCase(SellableLayout.class, EnumSet.of(
                            BazaarScreenType.MAIN_PAGE,
                            BazaarScreenType.SEARCH_PAGE,
                            BazaarScreenType.PRODUCTS_CATALOG_PAGE,
                            BazaarScreenType.PRODUCT_PAGE)),
                    new CapabilityCase(ConfirmableLayout.class, EnumSet.of(
                            BazaarScreenType.BUY_ORDER_CONFIRMATION,
                            BazaarScreenType.SELL_OFFER_CONFIRMATION,
                            BazaarScreenType.INSTANT_SELL_PRODUCT_CONFIRMATION,
                            BazaarScreenType.INSTANT_SELL_CATALOG_CONFIRMATION)),
                    new CapabilityCase(OrderConfirmLayout.class, EnumSet.of(
                            BazaarScreenType.BUY_ORDER_CONFIRMATION,
                            BazaarScreenType.SELL_OFFER_CONFIRMATION)),
                    new CapabilityCase(OrderOptionsLayout.class, EnumSet.of(
                            BazaarScreenType.SELL_OFFER_OPTIONS,
                            BazaarScreenType.PENDING_BUY_ORDER_OPTIONS,
                            BazaarScreenType.COMPLETED_BUY_ORDER_OPTIONS)),
                    new CapabilityCase(SignTriggerLayout.class, EnumSet.of(
                            BazaarScreenType.MAIN_PAGE,
                            BazaarScreenType.SEARCH_PAGE,
                            BazaarScreenType.INSTANT_BUY,
                            BazaarScreenType.BUY_ORDER_AMOUNT,
                            BazaarScreenType.BUY_ORDER_PRICE,
                            BazaarScreenType.SELL_OFFER_AMOUNT,
                            BazaarScreenType.SELL_OFFER_PRICE,
                            BazaarScreenType.COMPLETED_BUY_ORDER_OPTIONS)));
        }

        record CapabilityCase(Class<? extends ScreenLayout<BazaarScreenType>> capability, Set<BazaarScreenType> expected) {
            @Override
            public String toString() {
                return capability.getSimpleName();
            }
        }
    }

    @Nested
    @DisplayName("Live Hypixel topology spot checks")
    class LiveTopologySpotChecks {
        @Test
        @DisplayName("matches both OAK_SIGN and post-error REDSTONE_BLOCK fixup states for custom amount and price")
        void matchesCustomAmountAndPriceFixupStates() {
            StubContainer amountSign = StubContainer.chest(4)
                    .put(16, ItemInfoFixtures.itemStack(Items.OAK_SIGN, "Custom Amount"));
            StubContainer amountFixup = StubContainer.chest(4)
                    .put(16, ItemInfoFixtures.itemStack(Items.REDSTONE_BLOCK, "Custom Amount"));

            assertTrue(InstantLayouts.Buy.CUSTOM_AMOUNT.matches(amountSign, 16));
            assertTrue(InstantLayouts.Buy.CUSTOM_AMOUNT.matches(amountFixup, 16));
            assertTrue(BuyOrderLayouts.Amount.CUSTOM_AMOUNT.matches(amountSign, 16));
            assertTrue(BuyOrderLayouts.Amount.CUSTOM_AMOUNT.matches(amountFixup, 16));
            assertTrue(SellOfferLayouts.Amount.CUSTOM_AMOUNT.matches(amountSign, 16));
            assertTrue(SellOfferLayouts.Amount.CUSTOM_AMOUNT.matches(amountFixup, 16));

            StubContainer buyPrice15 = StubContainer.chest(4)
                    .put(15, ItemInfoFixtures.itemStack(Items.OAK_SIGN, "Custom Price", "Buy Order Setup"));
            StubContainer buyPriceFixup16 = StubContainer.chest(4)
                    .put(16, ItemInfoFixtures.itemStack(Items.REDSTONE_BLOCK, "Custom Price", "Buy Order Setup"));
            StubContainer sellPrice15 = StubContainer.chest(4)
                    .put(15, ItemInfoFixtures.itemStack(Items.OAK_SIGN, "Custom Price", "Sell Offer Setup"));
            StubContainer sellPriceFixup16 = StubContainer.chest(4)
                    .put(16, ItemInfoFixtures.itemStack(Items.REDSTONE_BLOCK, "Custom Price", "Sell Offer Setup"));

            assertTrue(BuyOrderLayouts.Price.CUSTOM_PRICE.matches(buyPrice15, 15));
            assertTrue(BuyOrderLayouts.Price.CUSTOM_PRICE.matches(buyPriceFixup16, 16));
            assertFalse(BuyOrderLayouts.Price.CUSTOM_PRICE.matches(sellPrice15, 15));
            assertTrue(SellOfferLayouts.Price.CUSTOM_PRICE.matches(sellPrice15, 15));
            assertTrue(SellOfferLayouts.Price.CUSTOM_PRICE.matches(sellPriceFixup16, 16));
            assertFalse(SellOfferLayouts.Price.CUSTOM_PRICE.matches(buyPrice15, 15));
        }

        @Test
        @DisplayName("distinguishes SellOffer, PendingBuyOrder, and CompletedBuyOrder options mutually exclusively")
        void distinguishesOrderOptionsMutuallyExclusively() {
            StubContainer sellOffer = StubContainer.chest(3)
                    .put(13, ItemInfoFixtures.itemStack(Items.DYED_TERRACOTTA.green(), "Cancel Order", "Refunds 64x items."));
            StubContainer pendingBuy = StubContainer.chest(3)
                    .put(11, ItemInfoFixtures.itemStack(Items.DYED_TERRACOTTA.green(), "Cancel Order", "Refunds 64x missing items."))
                    .put(15, ItemInfoFixtures.itemStack(Items.NAME_TAG, "Flip Order", "This order can't be flipped until it is filled!"));
            StubContainer completedBuy = StubContainer.chest(3)
                    .put(11, ItemInfoFixtures.itemStack(Items.DYED_TERRACOTTA.red(), "Cancel Order", "Cannot cancel order while there are goods to claim!"))
                    .put(15, ItemInfoFixtures.itemStack(Items.NAME_TAG, "Flip Order", "Click to pick new price!"));

            assertTrue(OrderOptionsLayouts.SellOffer.CANCEL.matches(sellOffer, 13));
            assertFalse(OrderOptionsLayouts.PendingBuyOrder.CANCEL.matches(sellOffer, 13));

            assertTrue(OrderOptionsLayouts.PendingBuyOrder.CANCEL.matches(pendingBuy, 11));
            assertTrue(OrderOptionsLayouts.PendingBuyOrder.FLIP.matches(pendingBuy, 15));
            assertFalse(OrderOptionsLayouts.CompletedBuyOrder.CANCEL.matches(pendingBuy, 11));
            assertFalse(OrderOptionsLayouts.CompletedBuyOrder.FLIP.matches(pendingBuy, 15));

            assertTrue(OrderOptionsLayouts.CompletedBuyOrder.CANCEL.matches(completedBuy, 11));
            assertTrue(OrderOptionsLayouts.CompletedBuyOrder.FLIP.matches(completedBuy, 15));
            assertFalse(OrderOptionsLayouts.PendingBuyOrder.CANCEL.matches(completedBuy, 11));
            assertFalse(OrderOptionsLayouts.PendingBuyOrder.FLIP.matches(completedBuy, 15));
        }

        @Test
        @DisplayName("matches Essence presets, empty-book price slot, Settings/Graphs/Overview specs, and ProductLayouts.displayProduct")
        void matchesPresetsSettingsGraphsOverviewAndDisplayProduct() {
            BazaarConversionsTestBridge.seedDefaults(Map.of("MITHRIL", "Mithril"));

            StubContainer essenceBuy = StubContainer.chest(4)
                    .put(10, ItemInfoFixtures.itemStack(Items.PLAYER_HEAD, "Buy 50!"))
                    .put(12, ItemInfoFixtures.itemStack(Items.CHEST, "Buy 100!"))
                    .put(14, ItemInfoFixtures.itemStack(Items.CHEST, "Buy 500!"));
            assertTrue(InstantLayouts.Buy.SMALL_PRESET.matches(essenceBuy, 10));
            assertTrue(InstantLayouts.Buy.MEDIUM_PRESET.matches(essenceBuy, 12));
            assertTrue(InstantLayouts.Buy.LARGE_PRESET.matches(essenceBuy, 14));

            StubContainer emptyBook = StubContainer.chest(4)
                    .put(11, ItemInfoFixtures.itemStack(Items.GRAVEL, "50% below lowest offer", "Buy Order Setup"));
            assertTrue(BuyOrderLayouts.Price.BELOW_LOWEST_OFFER.matches(emptyBook, 11));

            StubContainer overview = StubContainer.chest(6)
                    .put(45, ItemInfoFixtures.itemStack(Items.OAK_SIGN, "Search"))
                    .put(52, ItemInfoFixtures.itemStack(Items.REDSTONE_TORCH, "Bazaar Settings"));
            assertTrue(OverviewLayouts.SEARCH.matches(overview, 45));
            assertTrue(OverviewLayouts.BAZAAR_SETTINGS.matches(overview, 52));

            StubContainer settings = StubContainer.chest(4)
                    .put(11, ItemInfoFixtures.itemStack(Items.DROPPER, "Instasell Ignore List"))
                    .put(15, ItemInfoFixtures.itemStack(Items.GOLD_ORE, "Direct Mode"));
            assertTrue(SettingsLayouts.Main.INSTASELL_IGNORE_LIST.matches(settings, 11));
            assertTrue(SettingsLayouts.Main.SWITCH_VIEW_MODE.matches(settings, 15));

            StubContainer graphs = StubContainer.chest(4)
                    .put(16, ItemInfoFixtures.itemStack(Items.PAPER, "Instant Sell Moving Coins"));
            assertTrue(ProductLayouts.Graphs.INSTANT_SELL_MOVING_COINS.matches(graphs, 16));

            StubContainer productPage = StubContainer.chest(4)
                    .put(13, ItemInfoFixtures.itemStack(Items.PRISMARINE_CRYSTALS, "§bMithril"));
            ContainerScreen screen = productPage.asContainerScreen();
            assertEquals(
                    "MITHRIL",
                    ProductLayouts.Page.displayProduct(new ScreenContext(screen, BazaarScreenType.PRODUCT_PAGE))
                            .orElseThrow()
                            .getProductId());
        }

        @Test
        @DisplayName("keeps OrdersPageGrid projection aligned with OrdersPageLayout.ORDER_GRID")
        void keepsOrdersPageGridAlignedWithRegion() {
            assertEquals(OrdersPageGrid.COLS, OrdersPageLayout.ORDER_GRID.cols());
            for (int i = 0; i < OrdersPageGrid.SCREEN_CAPACITY; i++) {
                assertEquals(OrdersPageLayout.ORDER_GRID.toScreenSlot(i), OrdersPageGrid.toScreenSlot(i));
            }
        }
    }
}
