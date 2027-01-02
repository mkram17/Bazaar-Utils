package com.github.mkram17.bazaarutils.features.gui.inventory.restrictions;

import com.github.mkram17.bazaarutils.core.Result;
import com.github.mkram17.bazaarutils.data.SellableAPI;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerActionEvent;
import com.github.mkram17.bazaarutils.features.ItemModifiers;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.DoubleRestrictionControl;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.StringRestrictionControl;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.assertions.RestrictionAssertions;
import com.github.mkram17.bazaarutils.testsupport.config.features.gui.InventoryConfigFixture;
import com.github.mkram17.bazaarutils.testsupport.data.SellableApiFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.MarketDataFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.features.ItemModifiersFixture;
import com.github.mkram17.bazaarutils.testsupport.features.ItemModifiersRegistryFixture;
import com.github.mkram17.bazaarutils.testsupport.features.gui.inventory.restrictions.RestrictionFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.VisualItemFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.modifier.DebugTooltipFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.SingleRestrictionHelper;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mockito;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;

import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("InstantSellRestrictions & SellSacksRestrictions")
class SellRestrictionsTest {
    private static final Set<BazaarScreenType> ALLOWED_SCREENS = Set.of(
            BazaarScreenType.MAIN_PAGE,
            BazaarScreenType.SEARCH_PAGE,
            BazaarScreenType.PRODUCTS_CATALOG_PAGE,
            BazaarScreenType.PRODUCT_PAGE);

    @Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @Order(2)
    @RegisterExtension
    final MarketDataFixture market = MarketDataFixture.extension();

    @Order(3)
    @RegisterExtension
    final BazaarScreenFixture screenFixture = BazaarScreenFixture.extension();

    @Order(4)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    @RegisterExtension
    final InventoryConfigFixture config = InventoryConfigFixture.extension();

    @RegisterExtension
    final PlayerChatFixture playerChat = PlayerChatFixture.extension();

    @RegisterExtension
    final VisualItemFixture visualItems = VisualItemFixture.extension();

    @RegisterExtension
    final DebugTooltipFixture debugTooltip = DebugTooltipFixture.extension();

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Enablement and screen constraints")
    class EnablementAndScreenConstraints {
        @ParameterizedTest(name = "{0}")
        @MethodSource("featurePresetCases")
        @DisplayName("requires both master toggle and feature target selection")
        void requiresBothMasterToggleAndTarget(FeaturePresetCase testCase) {
            config.setRestrictionsEnabled(testCase.toggle()).enableFeatures(testCase.features());

            var instantSell = eventBus.register(new InstantSellRestrictions());
            var sellSacks = eventBus.register(new SellSacksRestrictions());

            assertEquals(testCase.expectedInstantSell(), instantSell.isEnabled());
            assertEquals(testCase.expectedSellSacks(), sellSacks.isEnabled());
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(BazaarScreenType.class)
        @DisplayName("matches only MAIN_PAGE, SEARCH_PAGE, PRODUCTS_CATALOG_PAGE, and PRODUCT_PAGE")
        void matchesExactSellableScreens(BazaarScreenType screenType) {
            var instantSell = eventBus.register(new InstantSellRestrictions());
            var sellSacks = eventBus.register(new SellSacksRestrictions());
            boolean expected = ALLOWED_SCREENS.contains(screenType);
            Screen screen = Mockito.mock(Screen.class, Mockito.withSettings().stubOnly());
            var context = new ScreenContext(screen, screenType);

            assertEquals(expected, instantSell.screenConstraints().matches(context));
            assertEquals(expected, sellSacks.screenConstraints().matches(context));
        }

        static Stream<FeaturePresetCase> featurePresetCases() {
            return Stream.of(
                    new FeaturePresetCase("toggle=false, none", false, new RestrictionFeature[0], false, false),
                    new FeaturePresetCase("toggle=false, both", false,
                            new RestrictionFeature[]{RestrictionFeature.INSTANT_SELL, RestrictionFeature.SELL_SACKS}, false, false),
                    new FeaturePresetCase("toggle=true, none", true, new RestrictionFeature[0], false, false),
                    new FeaturePresetCase("toggle=true, INSTANT_SELL", true, new RestrictionFeature[]{RestrictionFeature.INSTANT_SELL}, true, false),
                    new FeaturePresetCase("toggle=true, SELL_SACKS", true, new RestrictionFeature[]{RestrictionFeature.SELL_SACKS}, false, true),
                    new FeaturePresetCase("toggle=true, both", true,
                            new RestrictionFeature[]{RestrictionFeature.INSTANT_SELL, RestrictionFeature.SELL_SACKS}, true, true),
                    new FeaturePresetCase("toggle=true, COOP_ORDERS", true, new RestrictionFeature[]{RestrictionFeature.COOP_ORDERS}, false, false),
                    new FeaturePresetCase("toggle=true, all", true, RestrictionFeature.values(), true, true));
        }

        record FeaturePresetCase(
                String label,
                boolean toggle,
                RestrictionFeature[] features,
                boolean expectedInstantSell,
                boolean expectedSellSacks
        ) {
            @Override
            public String toString() {
                return label;
            }
        }
    }

    @Nested
    @DisplayName("Multi-screen SellablePageLayout resolution")
    class LayoutResolutionAcrossScreens {
        @RegisterExtension
        final ItemModifiersFixture itemModifiers = ItemModifiersFixture.extension();

        @RegisterExtension
        final SellableApiFixture sellableApi = SellableApiFixture.extension();

        @ParameterizedTest(name = "{0}")
        @MethodSource("layoutCases")
        @DisplayName("resolves target button slot across all sellable screens and chest sizes")
        void resolvesTargetSlotAcrossScreens(LayoutCase testCase) {
            RestrictionFeature feature = testCase.target() == RestrictionTarget.INSTANT_SELL
                    ? RestrictionFeature.INSTANT_SELL
                    : RestrictionFeature.SELL_SACKS;
            config.setRestrictionsEnabled(true)
                    .enableFeatures(feature)
                    .setClicksOverride(2)
                    .clearRules()
                    .addRule(RestrictionFixtures.priceAbove(100).build());

            OrderInfo triggerOrder = RestrictionFixtures.order("Mithril", "MITHRIL", 50.0, 10);
            if (testCase.target() == RestrictionTarget.INSTANT_SELL) {
                sellableApi.instantSell(triggerOrder);
            } else {
                sellableApi.sellSacks(triggerOrder);
            }

            SingleRestrictionHelper<?> helper = testCase.target() == RestrictionTarget.INSTANT_SELL
                    ? eventBus.register(new InstantSellRestrictions())
                    : eventBus.register(new SellSacksRestrictions());

            StubContainer container = StubContainer.chest(testCase.rows())
                    .put(testCase.expectedSlot(), testCase.buttonStack().get());
            ContainerScreen screen = container.asContainerScreen();
            var context = screenFixture.setCurrentScreen(screen, testCase.screenType());
            eventBus.post(container.loadedEvent(screen, testCase.screenType(), "Bazaar ➜ Test"));

            assertEquals(testCase.expectedSlot(), helper.getState().orElseThrow().targetItem().slotIndex());
            Slot targetSlot = container.slot(screen, testCase.expectedSlot());
            assertEquals(Result.CANCELLED, helper.onClick(targetSlot.getItem(), container.preClick(screen, context, targetSlot)));
        }

        @Test
        @DisplayName("leaves state empty when SellableAPI has no result or button is absent")
        void leavesStateEmptyWhenApiOrButtonMissing() {
            config.setRestrictionsEnabled(true)
                    .enableFeatures(RestrictionFeature.INSTANT_SELL, RestrictionFeature.SELL_SACKS)
                    .clearRules()
                    .addRule(RestrictionFixtures.priceAbove(10).build());

            var instantSell = eventBus.register(new InstantSellRestrictions());
            var sellSacks = eventBus.register(new SellSacksRestrictions());

            StubContainer container = StubContainer.chest(6)
                    .put(47, RestrictionFixtures.instantSellChest())
                    .put(48, RestrictionFixtures.sellSacksCauldron());
            ContainerScreen screen = container.asContainerScreen();
            screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);

            // Missing SellableAPI results.
            sellableApi.clearAll();
            eventBus.post(container.loadedEvent(screen, BazaarScreenType.MAIN_PAGE, "Bazaar ➜ Main"));
            assertTrue(instantSell.getState().isEmpty());
            assertTrue(sellSacks.getState().isEmpty());

            // SellableAPI populated, buttons absent.
            OrderInfo order = RestrictionFixtures.order("Mithril", "MITHRIL", 50.0, 10);
            sellableApi.instantSell(order).sellSacks(order);
            StubContainer emptyContainer = StubContainer.chest(6);
            ContainerScreen emptyScreen = emptyContainer.asContainerScreen();
            screenFixture.setCurrentScreen(emptyScreen, BazaarScreenType.MAIN_PAGE);
            eventBus.post(emptyContainer.loadedEvent(emptyScreen, BazaarScreenType.MAIN_PAGE, "Bazaar ➜ Main"));
            assertTrue(instantSell.getState().isEmpty());
            assertTrue(sellSacks.getState().isEmpty());
        }

        @Test
        @DisplayName("fails closed before ContainerLoadedEvent on matching sell button slots only")
        void failsClosedPreloadOnConcreteSellButtonSlots() {
            config.setRestrictionsEnabled(true)
                    .enableFeatures(RestrictionFeature.INSTANT_SELL, RestrictionFeature.SELL_SACKS)
                    .setClicksOverride(2)
                    .clearRules()
                    .addRule(RestrictionFixtures.priceAbove(10).build());

            var instantSell = eventBus.register(new InstantSellRestrictions());
            var sellSacks = eventBus.register(new SellSacksRestrictions());

            StubContainer container = StubContainer.chest(6)
                    .put(47, RestrictionFixtures.instantSellChest())
                    .put(48, RestrictionFixtures.sellSacksCauldron())
                    .put(10, RestrictionFixtures.instantSellChest());
            ContainerScreen screen = container.asContainerScreen();
            var context = screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);

            assertTrue(instantSell.appliesTo(container.slot(screen, 47).getItem(), container.slot(screen, 47), context));
            assertFalse(instantSell.appliesTo(container.slot(screen, 48).getItem(), container.slot(screen, 48), context));
            assertFalse(instantSell.appliesTo(container.slot(screen, 10).getItem(), container.slot(screen, 10), context));

            assertTrue(sellSacks.appliesTo(container.slot(screen, 48).getItem(), container.slot(screen, 48), context));
            assertFalse(sellSacks.appliesTo(container.slot(screen, 47).getItem(), container.slot(screen, 47), context));
            assertFalse(sellSacks.appliesTo(container.slot(screen, 10).getItem(), container.slot(screen, 10), context));
        }

        static Stream<LayoutCase> layoutCases() {
            return Stream.of(
                    new LayoutCase("INSTANT_SELL on MAIN_PAGE (Sell Inventory Now)", RestrictionTarget.INSTANT_SELL,
                            BazaarScreenType.MAIN_PAGE, 6, 47, RestrictionFixtures::instantSellChest),
                    new LayoutCase("INSTANT_SELL on MAIN_PAGE (Sell Essence Now)", RestrictionTarget.INSTANT_SELL,
                            BazaarScreenType.MAIN_PAGE, 6, 47, RestrictionFixtures::instantSellEssenceChest),
                    new LayoutCase("SELL_SACKS on MAIN_PAGE", RestrictionTarget.SELL_SACKS,
                            BazaarScreenType.MAIN_PAGE, 6, 48, RestrictionFixtures::sellSacksCauldron),
                    new LayoutCase("INSTANT_SELL on SEARCH_PAGE", RestrictionTarget.INSTANT_SELL,
                            BazaarScreenType.SEARCH_PAGE, 6, 47, RestrictionFixtures::instantSellChest),
                    new LayoutCase("SELL_SACKS on SEARCH_PAGE", RestrictionTarget.SELL_SACKS,
                            BazaarScreenType.SEARCH_PAGE, 6, 48, RestrictionFixtures::sellSacksCauldron),
                    new LayoutCase("INSTANT_SELL on PRODUCTS_CATALOG_PAGE (54 slots)", RestrictionTarget.INSTANT_SELL,
                            BazaarScreenType.PRODUCTS_CATALOG_PAGE, 6, 47, RestrictionFixtures::instantSellChest),
                    new LayoutCase("SELL_SACKS on PRODUCTS_CATALOG_PAGE (54 slots)", RestrictionTarget.SELL_SACKS,
                            BazaarScreenType.PRODUCTS_CATALOG_PAGE, 6, 51, RestrictionFixtures::sellSacksCauldron),
                    new LayoutCase("INSTANT_SELL on PRODUCTS_CATALOG_PAGE (45 slots)", RestrictionTarget.INSTANT_SELL,
                            BazaarScreenType.PRODUCTS_CATALOG_PAGE, 5, 38, RestrictionFixtures::instantSellChest),
                    new LayoutCase("SELL_SACKS on PRODUCTS_CATALOG_PAGE (45 slots)", RestrictionTarget.SELL_SACKS,
                            BazaarScreenType.PRODUCTS_CATALOG_PAGE, 5, 42, RestrictionFixtures::sellSacksCauldron),
                    new LayoutCase("INSTANT_SELL on PRODUCT_PAGE", RestrictionTarget.INSTANT_SELL,
                            BazaarScreenType.PRODUCT_PAGE, 4, 11, RestrictionFixtures::productSellInstantlyHopper),
                    new LayoutCase("SELL_SACKS on PRODUCT_PAGE", RestrictionTarget.SELL_SACKS,
                            BazaarScreenType.PRODUCT_PAGE, 4, 29, RestrictionFixtures::sellSacksCauldron));
        }

        record LayoutCase(
                String label,
                RestrictionTarget target,
                BazaarScreenType screenType,
                int rows,
                int expectedSlot,
                Supplier<ItemStack> buttonStack
        ) {
            @Override
            public String toString() {
                return label;
            }
        }
    }

    @Nested
    @DisplayName("Rule evaluation, target isolation, and deduplication")
    class RuleEvaluationAndDeduplication {
        @RegisterExtension
        final ItemModifiersFixture itemModifiers = ItemModifiersFixture.extension();

        @RegisterExtension
        final SellableApiFixture sellableApi = SellableApiFixture.extension();

        @Test
        @DisplayName("isolates rules per target so instant-sell rules never bleed into sell-sacks and vice versa")
        void isolatesRulesPerTarget() {
            config.setRestrictionsEnabled(true)
                    .enableFeatures(RestrictionFeature.INSTANT_SELL, RestrictionFeature.SELL_SACKS)
                    .setClicksOverride(2)
                    .setNumericRules(
                            RestrictionFixtures.priceAbove(100).targets(RestrictionTarget.INSTANT_SELL).build(),
                            RestrictionFixtures.volumeAbove(500).targets(RestrictionTarget.SELL_SACKS).build())
                    .setStringRules(
                            RestrictionFixtures.named("Mithril").targets(RestrictionTarget.SELL_SACKS).build());

            sellableApi.instantSell(RestrictionFixtures.order("Mithril", "MITHRIL", 50.0, 10));
            sellableApi.sellSacks(RestrictionFixtures.order("Gold", "GOLD", 1.0, 10));

            var instantSell = eventBus.register(new InstantSellRestrictions());
            var sellSacks = eventBus.register(new SellSacksRestrictions());

            StubContainer container = StubContainer.chest(6)
                    .put(47, RestrictionFixtures.instantSellChest())
                    .put(48, RestrictionFixtures.sellSacksCauldron());
            ContainerScreen screen = container.asContainerScreen();
            screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);
            eventBus.post(container.loadedEvent(screen, BazaarScreenType.MAIN_PAGE, "Bazaar ➜ Main"));

            assertEquals(1, instantSell.getState().orElseThrow().triggeredRestrictors().size());
            assertEquals("PRICE > 100.0", instantSell.getState().orElseThrow().triggeredRestrictors().getFirst().describeRule());
            assertTrue(sellSacks.getState().orElseThrow().triggeredRestrictors().isEmpty());
        }

        @Test
        @DisplayName("deduplicates numeric rules triggered by both orders and OtherItems while ignoring string rules for OtherItems")
        void deduplicatesRulesAndIgnoresStringRulesForOtherItems() {
            DoubleRestrictionControl sharedPriceRule = RestrictionFixtures.priceAbove(100).build();
            DoubleRestrictionControl otherVolumeRule = RestrictionFixtures.volumeAbove(200).build();
            StringRestrictionControl nameOnlyRule = RestrictionFixtures.named("Other items").build();

            config.setRestrictionsEnabled(true)
                    .enableFeatures(RestrictionFeature.INSTANT_SELL, RestrictionFeature.SELL_SACKS)
                    .setClicksOverride(4)
                    .setNumericRules(sharedPriceRule, otherVolumeRule)
                    .setStringRules(nameOnlyRule);

            OrderInfo expensiveOrder = RestrictionFixtures.order("Diamond", "DIAMOND", 50.0, 10);
            sellableApi.instantSell(List.of(expensiveOrder), RestrictionFixtures.otherItems(250, 400.0));
            sellableApi.sellSacks(List.of(), RestrictionFixtures.otherItems(250, 400.0));

            var instantSell = eventBus.register(new InstantSellRestrictions());
            var sellSacks = eventBus.register(new SellSacksRestrictions());
            debugTooltip.setAltDown(true);

            StubContainer container = StubContainer.chest(6)
                    .put(47, RestrictionFixtures.instantSellChest())
                    .put(48, RestrictionFixtures.sellSacksCauldron());
            ContainerScreen screen = container.asContainerScreen();
            var context = screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);
            eventBus.post(container.loadedEvent(screen, BazaarScreenType.MAIN_PAGE, "Bazaar ➜ Main"));

            assertEquals(
                    List.of("PRICE > 100.0", "VOLUME > 200.0"),
                    instantSell.getState().orElseThrow().triggeredRestrictors().stream()
                            .map(control -> control.describeRule()).toList());

            Slot instantSlot = container.slot(screen, 47);
            assertEquals(Result.CANCELLED, instantSell.onClick(instantSlot.getItem(), container.preClick(screen, context, instantSlot)));
            assertEquals(
                    "Sell protected by rules: PRICE > 100.0 VOLUME > 200.0 (Safety Clicks Left: 3)",
                    playerChat.infoMessages().getFirst().text());

            List<Component> instantDebug = RestrictionFixtures.mutableLore("Sell Inventory Now");
            assertEquals(Result.HANDLED, appendDebugFor(instantSell, instantSlot.getItem(), instantDebug, instantSlot, context));
            RestrictionAssertions.assertDebugTooltip(
                    instantDebug, 1, "Instant Sell Restrictions: blocking (1/4)", true,
                    List.of("Rule: PRICE > 100.0", "Rule: VOLUME > 200.0"));

            Slot sacksSlot = container.slot(screen, 48);
            assertEquals(Result.CANCELLED, sellSacks.onClick(sacksSlot.getItem(), container.preClick(screen, context, sacksSlot)));
            assertEquals(
                    "Sell sacks protected by rules: PRICE > 100.0 VOLUME > 200.0 (Safety Clicks Left: 3)",
                    playerChat.infoMessages().get(1).text());
        }
    }

    @Nested
    @DisplayName("End-to-end real SellableAPI pipeline")
    class EndToEndSellableApiPipeline {
        @RegisterExtension
        final ProfileSessionFixture profileSession = ProfileSessionFixture.extension();

        @RegisterExtension
        final ItemModifiersRegistryFixture modifierRegistry = ItemModifiersRegistryFixture.extension();

        @AfterEach
        void resetSellableApi() {
            eventBus.post(new ProfileChangeEvent("cleanup"));
        }

        @Test
        @DisplayName("parses real button lore via SellableAPI and gates clicks through the real ItemModifiers pipeline")
        void runsRealSellableApiPipelineBeforeRestrictions() {
            config.setRestrictionsEnabled(true)
                    .enableFeatures(RestrictionFeature.INSTANT_SELL, RestrictionFeature.SELL_SACKS)
                    .setClicksOverride(2)
                    .setNumericRules(
                            RestrictionFixtures.priceAbove(10_000).targets(RestrictionTarget.INSTANT_SELL).build(),
                            RestrictionFixtures.priceAbove(15_000).targets(RestrictionTarget.SELL_SACKS).build())
                    .setStringRules();

            eventBus.register(new SellableAPI());
            eventBus.register(new ItemModifiers(List.of(), List.of()));
            var instantSell = eventBus.register(new InstantSellRestrictions());
            var sellSacks = eventBus.register(new SellSacksRestrictions());
            modifierRegistry.setStaticModifiers(instantSell, sellSacks);

            StubContainer container = StubContainer.chest(6)
                    .put(47, RestrictionFixtures.instantSellChest(
                            "Items to sell:",
                            " 100x Enchanted Mithril for 50,000 coins",
                            " 50x Other items for 2,000 coins",
                            "Click to sell!"))
                    .put(48, RestrictionFixtures.sellSacksCauldron(
                            "Items to sell:",
                            " 1,000x Mithril for 5,000 coins",
                            " 300x Other items for 20,000 coins",
                            "Click to sell!"));
            ContainerScreen screen = container.asContainerScreen();
            var context = screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);

            eventBus.post(container.loadedEvent(screen, BazaarScreenType.MAIN_PAGE, "Bazaar ➜ Farming"));

            assertTrue(SellableAPI.InstantSell.hasResult());
            assertTrue(SellableAPI.SellSacks.hasResult());

            Slot instantSlot = container.slot(screen, 47);
            ContainerActionEvent.Pre instantPre1 = container.preClick(screen, context, instantSlot);
            eventBus.post(instantPre1);
            assertTrue(instantPre1.isCancelled());
            assertEquals(1, instantSell.getClicks());
            assertEquals(0, sellSacks.getClicks());
            assertEquals(
                    "Sell protected by rules: PRICE > 10000.0 (Safety Clicks Left: 1)",
                    playerChat.infoMessages().getFirst().text());

            Slot sacksSlot = container.slot(screen, 48);
            ContainerActionEvent.Pre sacksPre1 = container.preClick(screen, context, sacksSlot);
            eventBus.post(sacksPre1);
            assertTrue(sacksPre1.isCancelled());
            assertEquals(1, instantSell.getClicks());
            assertEquals(1, sellSacks.getClicks());
            assertEquals(
                    "Sell sacks protected by rules: PRICE > 15000.0 (Safety Clicks Left: 1)",
                    playerChat.infoMessages().get(1).text());

            config.enableFeatures(RestrictionFeature.INSTANT_SELL);
            assertFalse(sellSacks.isEnabled());
            assertTrue(instantSell.isEnabled());

            ContainerActionEvent.Pre sacksPreDisabled = container.preClick(screen, context, sacksSlot);
            eventBus.post(sacksPreDisabled);
            assertFalse(sacksPreDisabled.isCancelled());
            assertEquals(1, sellSacks.getClicks());

            ContainerActionEvent.Pre instantPre2 = container.preClick(screen, context, instantSlot);
            eventBus.post(instantPre2);
            assertTrue(instantPre2.isCancelled());
            assertEquals(2, instantSell.getClicks());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private Result appendDebugFor(
            SingleRestrictionHelper<?> helper,
            ItemStack stack,
            List<Component> tooltip,
            @Nullable Slot slot,
            ScreenContext context
    ) {
        return helper.appendDebugTooltip(stack, tooltip, slot, context);
    }
}
