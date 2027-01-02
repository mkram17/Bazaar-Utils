package com.github.mkram17.bazaarutils.utils.bazaar;

import com.github.mkram17.bazaarutils.core.Result;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerActionEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.features.ItemModifiers;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.RestrictionControl;
import com.github.mkram17.bazaarutils.testsupport.assertions.RestrictionAssertions;
import com.github.mkram17.bazaarutils.testsupport.features.ItemModifiersRegistryFixture;
import com.github.mkram17.bazaarutils.testsupport.features.gui.inventory.restrictions.RestrictionFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.VisualItemFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;

import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tech.thatgravyboat.skyblockapi.api.events.screen.ScreenInitializedEvent;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("SingleRestrictionHelper")
class SingleRestrictionHelperTest extends RestrictionHelperContractTest {
    private static final int TARGET_SLOT = 11;
    private static final int OTHER_SLOT = 12;
    private static final RestrictionControl<?> PRICE_RULE = RestrictionFixtures.priceAbove(100).build();
    private static final RestrictionControl<?> NAME_RULE = RestrictionFixtures.named("Mithril").build();

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Safety-click blocking lifecycle")
    class SafetyClickLifecycle {
        @ParameterizedTest(name = "safetyClicks={0}")
        @ValueSource(ints = {0, 1, 3})
        @DisplayName("cancels first N clicks, calls ItemModifiers.refresh after incrementing count, then lets next click proceed")
        void cancelsFirstNClicksThenAllowsNext(int safetyClicks) {
            FixtureScene scene = openScene(BazaarScreenType.MAIN_PAGE);
            TestSingleRestrictionHelper helper = eventBus.register(
                    new TestSingleRestrictionHelper("Test sell", safetyClicks, List.of(PRICE_RULE, NAME_RULE)));
            loadContainer(scene);

            AtomicInteger hookInvocations = new AtomicInteger();
            itemModifiers.onRefresh(refreshed -> {
                assertSame(helper, refreshed);
                int count = hookInvocations.incrementAndGet();
                assertEquals(count, helper.getClicks(), "clicks must be incremented before ItemModifiers.refresh");
            });

            for (int i = 0; i < safetyClicks; i++) {
                Result result = click(helper, scene, scene.targetSlot());

                assertEquals(Result.CANCELLED, result);
                assertEquals(i + 1, helper.getClicks());
                int expectedRemaining = safetyClicks - (i + 1);
                assertEquals(
                        "Sell protected: PRICE > 100.0 NAME: Mithril (Safety Clicks Left: " + expectedRemaining + ")",
                        playerChat.infoMessages().get(i).text());
            }

            assertEquals(safetyClicks, hookInvocations.get());
            playerChat.clear();

            assertEquals(Result.UNMODIFIED, click(helper, scene, scene.targetSlot()));
            assertEquals(safetyClicks, helper.getClicks());
            assertEquals(safetyClicks, hookInvocations.get());
            playerChat.assertNoInfo();
        }

        @ParameterizedTest(name = "action={0}")
        @MethodSource("gatedActions")
        @DisplayName("gates STANDARD_BUTTON mouse and keyboard container actions on restricted slots")
        void gatesMouseAndKeyboardActions(ContainerAction gatedAction) {
            FixtureScene scene = openScene(BazaarScreenType.MAIN_PAGE);
            TestSingleRestrictionHelper helper = eventBus.register(
                    new TestSingleRestrictionHelper("Test sell", 2, List.of(PRICE_RULE)));
            loadContainer(scene);

            assertEquals(Result.CANCELLED, action(helper, scene, scene.targetSlot(), gatedAction));
            assertEquals(1, helper.getClicks());
            assertEquals(1, playerChat.infoMessages().size());
        }

        @Test
        @DisplayName("never blocks unrelated container slots or overlapping player inventory slots")
        void ignoresUnrelatedAndOverlappingPlayerSlots() {
            FixtureScene scene = openScene(BazaarScreenType.MAIN_PAGE);
            TestSingleRestrictionHelper helper = eventBus.register(
                    new TestSingleRestrictionHelper("Test sell", 2, List.of(PRICE_RULE)));
            loadContainer(scene);

            assertEquals(Result.UNMODIFIED, click(helper, scene, scene.otherSlot()));
            assertEquals(Result.UNMODIFIED, click(helper, scene, scene.overlappingPlayerSlot()));
            assertEquals(0, helper.getClicks());
            playerChat.assertNoInfo();
            itemModifiers.assertNoInteractions();
        }

        @Test
        @DisplayName("allows unrestricted and unloaded states without blocking, chatting, or refreshing ItemModifiers")
        void allowsUnrestrictedAndFailsSafeWhenStateEmpty() {
            FixtureScene scene = openScene(BazaarScreenType.MAIN_PAGE);

            TestSingleRestrictionHelper clearHelper = eventBus.register(
                    new TestSingleRestrictionHelper("Clear sell", 2, List.of()));
            loadContainer(scene);
            assertEquals(Result.UNMODIFIED, click(clearHelper, scene, scene.targetSlot()));
            assertEquals(0, clearHelper.getClicks());
            playerChat.assertNoInfo();
            itemModifiers.assertNoInteractions();

            eventBus.unregister(clearHelper);

            TestSingleRestrictionHelper emptyStateHelper = eventBus.register(
                    new TestSingleRestrictionHelper("Empty sell", 2, List.of(PRICE_RULE)));
            emptyStateHelper.stateEnabled = false;
            loadContainer(scene);
            assertTrue(emptyStateHelper.getState().isEmpty());
            assertFalse(emptyStateHelper.appliesTo(scene.targetStack(), scene.targetSlot(), scene.context()));
            assertFalse(appliesToDebugFor(emptyStateHelper, scene.targetStack(), scene.targetSlot(), scene.context()));

            assertEquals(Result.UNMODIFIED, click(emptyStateHelper, scene, scene.targetSlot()));
            assertEquals(0, emptyStateHelper.getClicks());
            playerChat.assertNoInfo();
            itemModifiers.assertNoInteractions();
        }

        static Stream<ContainerAction> gatedActions() {
            return Stream.of(
                    ContainerAction.LEFT,
                    ContainerAction.RIGHT,
                    new ContainerAction.Swap(new ContainerAction.SwapTarget.Hotbar(0)),
                    ContainerAction.DROP_ONE);
        }
    }

    @Nested
    @DisplayName("Lifecycle resets")
    class LifecycleResets {
        @Test
        @DisplayName("clears state and resets clicks on ScreenInitializedEvent")
        void clearsStateAndClicksOnScreenInitialized() {
            FixtureScene scene = openScene(BazaarScreenType.MAIN_PAGE);
            TestSingleRestrictionHelper helper = eventBus.register(
                    new TestSingleRestrictionHelper("Test sell", 2, List.of(PRICE_RULE)));
            loadContainer(scene);

            assertEquals(Result.CANCELLED, click(helper, scene, scene.targetSlot()));
            assertEquals(1, helper.getClicks());

            eventBus.post(new ScreenInitializedEvent(scene.screen()));
            assertEquals(0, helper.getClicks());
            assertTrue(helper.getState().isEmpty());

            loadContainer(scene);
            assertEquals(Result.CANCELLED, click(helper, scene, scene.targetSlot()));
            assertEquals(1, helper.getClicks());
        }

        @Test
        @DisplayName("resets clicks and swaps between restricted and clear states on container reload")
        void resetsClicksAndUpdatesRestrictedStateOnReload() {
            FixtureScene scene = openScene(BazaarScreenType.MAIN_PAGE);
            TestSingleRestrictionHelper helper = eventBus.register(
                    new TestSingleRestrictionHelper("Test sell", 2, List.of(PRICE_RULE)));
            loadContainer(scene);

            assertEquals(Result.CANCELLED, click(helper, scene, scene.targetSlot()));
            assertEquals(1, helper.getClicks());

            helper.rules = List.of();
            loadContainer(scene);
            assertEquals(0, helper.getClicks());
            assertFalse(helper.appliesTo(scene.targetStack(), scene.targetSlot(), scene.context()));
            assertEquals(Result.UNMODIFIED, click(helper, scene, scene.targetSlot()));

            helper.rules = List.of(NAME_RULE);
            loadContainer(scene);
            assertEquals(0, helper.getClicks());
            assertTrue(helper.appliesTo(scene.targetStack(), scene.targetSlot(), scene.context()));
            assertEquals(Result.CANCELLED, click(helper, scene, scene.targetSlot()));
            assertEquals(1, helper.getClicks());
        }
    }

    @Nested
    @DisplayName("Lore, patch, and debug transitions")
    class LorePatchAndDebugLifecycle {
        @Test
        @DisplayName("transitions lore, patch, and debug tooltips from unloaded through blocking, overridden, and clear")
        void transitionsAcrossFullModifierLifecycle() {
            FixtureScene scene = openScene(BazaarScreenType.MAIN_PAGE);
            TestSingleRestrictionHelper helper = eventBus.register(
                    new TestSingleRestrictionHelper("Test sell", 2, List.of(PRICE_RULE)));
            debugTooltip.setAltDown(true);

            assertFalse(helper.appliesTo(scene.targetStack(), scene.targetSlot(), scene.context()));
            assertFalse(appliesToDebugFor(helper, scene.targetStack(), scene.targetSlot(), scene.context()));

            loadContainer(scene);
            assertTrue(helper.appliesTo(scene.targetStack(), scene.targetSlot(), scene.context()));
            assertFalse(helper.appliesTo(scene.playerStack(), scene.overlappingPlayerSlot(), scene.context()));
            assertTrue(appliesToDebugFor(helper, scene.targetStack(), scene.targetSlot(), scene.context()));
            List<Component> lore0 = RestrictionFixtures.mutableLore("Target Button", "Body");
            assertEquals(Result.HANDLED, modifyLoreFor(helper, scene.targetStack(), lore0, scene.targetSlot(), scene.context()));
            RestrictionAssertions.assertSafetyClicksLore(lore0, "Target Button", 2, true, List.of("Body"));
            RestrictionAssertions.assertSafetyClicksPatch(helper.patchComponents(scene.targetStack(), scene.targetSlot()), 2);
            List<Component> debug0 = RestrictionFixtures.mutableLore("Target Button");
            assertEquals(Result.HANDLED, appendDebugFor(helper, scene.targetStack(), debug0, scene.targetSlot(), scene.context()));
            RestrictionAssertions.assertDebugTooltip(debug0, 1, "Test sell: blocking (0/2)", true, List.of("Rule: PRICE > 100.0"));

            assertEquals(Result.CANCELLED, click(helper, scene, scene.targetSlot()));
            assertTrue(helper.appliesTo(scene.targetStack(), scene.targetSlot(), scene.context()));
            List<Component> lore1 = RestrictionFixtures.mutableLore("Target Button", "Body");
            assertEquals(Result.HANDLED, modifyLoreFor(helper, scene.targetStack(), lore1, scene.targetSlot(), scene.context()));
            RestrictionAssertions.assertSafetyClicksLore(lore1, "Target Button", 1, true, List.of("Body"));
            RestrictionAssertions.assertSafetyClicksPatch(helper.patchComponents(scene.targetStack(), scene.targetSlot()), 1);

            assertEquals(Result.CANCELLED, click(helper, scene, scene.targetSlot()));
            assertFalse(helper.appliesTo(scene.targetStack(), scene.targetSlot(), scene.context()));
            assertEquals(Result.UNMODIFIED, modifyLoreFor(helper, scene.targetStack(), RestrictionFixtures.mutableLore("Target Button", "Body"), scene.targetSlot(), scene.context()));
            RestrictionAssertions.assertNoPatch(helper.patchComponents(scene.targetStack(), scene.targetSlot()));
            assertTrue(appliesToDebugFor(helper, scene.targetStack(), scene.targetSlot(), scene.context()));
            List<Component> debug2 = RestrictionFixtures.mutableLore("Target Button");
            assertEquals(Result.HANDLED, appendDebugFor(helper, scene.targetStack(), debug2, scene.targetSlot(), scene.context()));
            RestrictionAssertions.assertDebugTooltip(debug2, 1, "Test sell: overridden (2/2)", true, List.of("Rule: PRICE > 100.0"));

            helper.rules = List.of();
            loadContainer(scene);
            assertFalse(helper.appliesTo(scene.targetStack(), scene.targetSlot(), scene.context()));
            assertEquals(Result.UNMODIFIED, modifyLoreFor(helper, scene.targetStack(), RestrictionFixtures.mutableLore("Target Button", "Body"), scene.targetSlot(), scene.context()));
            RestrictionAssertions.assertNoPatch(helper.patchComponents(scene.targetStack(), scene.targetSlot()));
            assertTrue(appliesToDebugFor(helper, scene.targetStack(), scene.targetSlot(), scene.context()));
            List<Component> debugClear = RestrictionFixtures.mutableLore("Target Button");
            assertEquals(Result.HANDLED, appendDebugFor(helper, scene.targetStack(), debugClear, scene.targetSlot(), scene.context()));
            RestrictionAssertions.assertDebugTooltip(debugClear, 1, "Test sell: clear", true, List.of("Rules: none"));
        }
    }

    @Nested
    @DisplayName("Null and player slot rejection")
    class NullAndPlayerSlotRejection {
        @Test
        @DisplayName("matches target container slot only and rejects null, unrelated, and player slots")
        void rejectsNullUnrelatedAndPlayerSlots() {
            FixtureScene scene = openScene(BazaarScreenType.MAIN_PAGE);
            TestSingleRestrictionHelper helper = eventBus.register(
                    new TestSingleRestrictionHelper("Test sell", 2, List.of(PRICE_RULE)));
            loadContainer(scene);

            assertTrue(helper.appliesTo(scene.targetStack(), scene.targetSlot(), scene.context()));
            assertTrue(appliesToDebugFor(helper, scene.targetStack(), scene.targetSlot(), scene.context()));

            assertFalse(helper.appliesTo(scene.targetStack(), null, scene.context()));
            assertFalse(appliesToDebugFor(helper, scene.targetStack(), null, scene.context()));
            assertFalse(helper.appliesTo(scene.otherStack(), scene.otherSlot(), scene.context()));
            assertFalse(appliesToDebugFor(helper, scene.otherStack(), scene.otherSlot(), scene.context()));
            assertFalse(helper.appliesTo(scene.playerStack(), scene.overlappingPlayerSlot(), scene.context()));
            assertFalse(appliesToDebugFor(helper, scene.playerStack(), scene.overlappingPlayerSlot(), scene.context()));
        }
    }

    @Nested
    @DisplayName("Event bus predicate gating and RegistrationScope isolation")
    class EventBusPredicateGating {
        @RegisterExtension
        final ItemModifiersRegistryFixture modifierRegistry = ItemModifiersRegistryFixture.extension();

        @RegisterExtension
        final VisualItemFixture visualItems = VisualItemFixture.extension();

        @BeforeEach
        void useRealItemModifiers() {
            itemModifiers.close();
        }

        @Test
        @DisplayName("honors @OnlyWhenEnabled, @OnlyOnSkyBlock, and @OnlyBazaarScreen predicates")
        void honorsInheritedEventPredicates() {
            FixtureScene scene = openScene(BazaarScreenType.MAIN_PAGE);
            TestSingleRestrictionHelper helper = eventBus.register(
                    new TestSingleRestrictionHelper("Gated sell", 2, List.of(PRICE_RULE)));

            helper.enabled = false;
            loadContainer(scene);
            assertTrue(helper.getState().isEmpty());

            helper.enabled = true;
            eventBus.setOnSkyBlock(false);
            loadContainer(scene);
            assertTrue(helper.getState().isEmpty());

            eventBus.setOnSkyBlock(true);
            screenFixture.setCurrentScreen(scene.screen(), BazaarScreenType.ORDERS_PAGE);
            eventBus.post(scene.container().loadedEvent(scene.screen(), BazaarScreenType.ORDERS_PAGE, "Bazaar Orders"));
            assertTrue(helper.getState().isEmpty());

            screenFixture.setCurrentScreen(scene.screen(), BazaarScreenType.MAIN_PAGE);
            loadContainer(scene);
            assertTrue(helper.getState().isPresent());
            assertEquals(Result.CANCELLED, click(helper, scene, scene.targetSlot()));
            assertEquals(1, helper.getClicks());
        }

        @Test
        @DisplayName("binds independent per-instance predicates when two subclasses register simultaneously")
        void isolatesPredicatesAcrossConcurrentSubclasses() {
            FixtureScene scene = openScene(BazaarScreenType.MAIN_PAGE);

            TestSingleRestrictionHelper mainOnlyEnabled = eventBus.register(
                    new TestSingleRestrictionHelper("Main only", 2, List.of(PRICE_RULE),
                            BazaarScreenMatcher.of(BazaarScreenType.MAIN_PAGE)));
            TestSingleRestrictionHelper ordersOnlyDisabled = eventBus.register(
                    new TestSingleRestrictionHelper("Orders only", 2, List.of(NAME_RULE),
                            BazaarScreenMatcher.of(BazaarScreenType.ORDERS_PAGE)));
            ordersOnlyDisabled.enabled = false;

            eventBus.register(new ItemModifiers(List.of(), List.of()));
            modifierRegistry.setStaticModifiers(mainOnlyEnabled, ordersOnlyDisabled);

            loadContainer(scene);
            assertTrue(mainOnlyEnabled.getState().isPresent());
            assertTrue(ordersOnlyDisabled.getState().isEmpty());

            ContainerActionEvent.Pre mainPre = scene.container().preClick(scene.screen(), scene.context(), scene.targetSlot());
            eventBus.post(mainPre);
            assertTrue(mainPre.isCancelled());
            assertEquals(1, mainOnlyEnabled.getClicks());
            assertEquals(0, ordersOnlyDisabled.getClicks());

            ContainerScreen ordersScreen = scene.container().asContainerScreen();
            ScreenContext ordersContext = screenFixture.setCurrentScreen(ordersScreen, BazaarScreenType.ORDERS_PAGE);
            ordersOnlyDisabled.enabled = true;
            eventBus.post(scene.container().loadedEvent(ordersScreen, BazaarScreenType.ORDERS_PAGE, "Bazaar Orders"));
            assertTrue(ordersOnlyDisabled.getState().isPresent());

            ContainerActionEvent.Pre ordersPre = scene.container().preClick(
                    ordersScreen, ordersContext, scene.container().slot(ordersScreen, TARGET_SLOT));
            eventBus.post(ordersPre);
            assertTrue(ordersPre.isCancelled());
            assertEquals(1, mainOnlyEnabled.getClicks());
            assertEquals(1, ordersOnlyDisabled.getClicks());
        }

        @Test
        @DisplayName("fails closed before ContainerLoadedEvent via matchesPreloadSlot with 0 clicks burned and no preload lore/patch")
        void failsClosedPreloadWithoutBurningClicksOrShowingBadges() {
            FixtureScene scene = openScene(BazaarScreenType.MAIN_PAGE);
            TestSingleRestrictionHelper helper = eventBus.register(
                    new TestSingleRestrictionHelper("Preload sell", 2, List.of(PRICE_RULE)));
            helper.preloadMatchSlot = TARGET_SLOT;
            helper.stateEnabled = false;

            eventBus.register(new ItemModifiers(List.of(), List.of()));
            modifierRegistry.setStaticModifiers(helper);

            assertTrue(helper.appliesTo(scene.targetStack(), scene.targetSlot(), scene.context()));
            assertFalse(helper.appliesTo(scene.otherStack(), scene.otherSlot(), scene.context()));
            assertEquals(Result.UNMODIFIED, modifyLoreFor(
                    helper, scene.targetStack(), RestrictionFixtures.mutableLore("Loading..."), scene.targetSlot(), scene.context()));
            RestrictionAssertions.assertNoPatch(helper.patchComponents(scene.targetStack(), scene.targetSlot()));

            ContainerActionEvent.Pre preloadClick = scene.container().preClick(scene.screen(), scene.context(), scene.targetSlot());
            eventBus.post(preloadClick);
            assertTrue(preloadClick.isCancelled());
            assertEquals(0, helper.getClicks());

            // Once ContainerLoadedEvent completes with empty state (button absent), clicks proceed.
            loadContainer(scene);
            assertFalse(helper.appliesTo(scene.targetStack(), scene.targetSlot(), scene.context()));
            assertEquals(Result.UNMODIFIED, click(helper, scene, scene.targetSlot()));
            assertEquals(0, helper.getClicks());
        }

        @Test
        @DisplayName("preload respects clicksOverride == 0, empty rules, overlapping player slots, ScreenInitializedEvent re-arm, and post-load full budget")
        void preloadRespectsEdgeCasesAndPostLoadFullBudget() {
            FixtureScene scene = openScene(BazaarScreenType.MAIN_PAGE);
            ItemModifiers itemMods = eventBus.register(new ItemModifiers(List.of(), List.of()));

            // clicksOverride == 0 allows preload click through immediately.
            TestSingleRestrictionHelper zeroBudget = eventBus.register(
                    new TestSingleRestrictionHelper("Zero budget", 0, List.of(PRICE_RULE)));
            zeroBudget.preloadMatchSlot = TARGET_SLOT;
            modifierRegistry.setStaticModifiers(zeroBudget);
            assertEquals(Result.UNMODIFIED, click(zeroBudget, scene, scene.targetSlot()));
            eventBus.unregister(zeroBudget);

            TestSingleRestrictionHelper helper = eventBus.register(
                    new TestSingleRestrictionHelper("Preload full budget", 2, List.of(PRICE_RULE)));
            helper.preloadMatchSlot = TARGET_SLOT;
            modifierRegistry.setStaticModifiers(helper);

            // Overlapping player slot is never blocked during preload.
            assertEquals(Result.UNMODIFIED, click(helper, scene, scene.overlappingPlayerSlot()));
            assertEquals(0, helper.getClicks());

            // Preload cancels without burning click budget.
            ContainerActionEvent.Pre pre = scene.container().preClick(scene.screen(), scene.context(), scene.targetSlot());
            eventBus.post(pre);
            assertTrue(pre.isCancelled());
            assertEquals(0, helper.getClicks());

            // ScreenInitializedEvent re-arms cleanly, and post-load still gets the full N=2 budget.
            eventBus.unregister(itemMods);
            eventBus.post(new ScreenInitializedEvent(scene.screen()));
            loadContainer(scene);
            assertEquals(Result.CANCELLED, click(helper, scene, scene.targetSlot()));
            assertEquals(1, helper.getClicks());
            assertEquals(Result.CANCELLED, click(helper, scene, scene.targetSlot()));
            assertEquals(2, helper.getClicks());
            assertEquals(Result.UNMODIFIED, click(helper, scene, scene.targetSlot()));
        }
    }

    @Nested
    @DisplayName("Direct ItemModifiers.refresh gating")
    class DirectRefreshGating {
        @Test
        @DisplayName("refreshes ItemModifiers only on blocking clicks, not on load, init, allowed, or unrelated clicks")
        void refreshesOnlyOnBlockingClicks() {
            FixtureScene scene = openScene(BazaarScreenType.MAIN_PAGE);
            TestSingleRestrictionHelper helper = eventBus.register(
                    new TestSingleRestrictionHelper("Tracked sell", 1, List.of(PRICE_RULE)));

            loadContainer(scene);
            itemModifiers.assertNoInteractions();

            click(helper, scene, scene.otherSlot());
            click(helper, scene, scene.overlappingPlayerSlot());
            itemModifiers.assertNoInteractions();

            click(helper, scene, scene.targetSlot());
            assertEquals(List.of(helper), itemModifiers.refreshedModifiers());

            click(helper, scene, scene.targetSlot());
            assertEquals(List.of(helper), itemModifiers.refreshedModifiers());

            eventBus.post(new ScreenInitializedEvent(scene.screen()));
            assertEquals(List.of(helper), itemModifiers.refreshedModifiers());

            helper.rules = List.of();
            loadContainer(scene);
            click(helper, scene, scene.targetSlot());
            assertEquals(List.of(helper), itemModifiers.refreshedModifiers());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private FixtureScene openScene(BazaarScreenType screenType) {
        ItemStack targetStack = ItemInfoFixtures.itemStack("Target Button", "Line A");
        ItemStack otherStack = ItemInfoFixtures.itemStack("Other Button", "Line B");
        ItemStack playerStack = ItemInfoFixtures.itemStack("Player Item", "Line P");
        Inventory playerInventory = StubContainer.stubPlayerInventory(TARGET_SLOT, playerStack);
        StubContainer container = StubContainer.chest(3)
                .put(TARGET_SLOT, targetStack)
                .put(OTHER_SLOT, otherStack);
        ContainerScreen screen = container.asContainerScreen(playerInventory);
        ScreenContext context = screenFixture.setCurrentScreen(screen, screenType);

        return new FixtureScene(
                container,
                playerInventory,
                screen,
                context,
                container.slot(screen, TARGET_SLOT),
                container.slot(screen, OTHER_SLOT),
                container.playerSlot(screen, TARGET_SLOT),
                targetStack,
                otherStack,
                playerStack);
    }

    private void loadContainer(FixtureScene scene) {
        eventBus.post(scene.container().loadedEvent(scene.screen(), BazaarScreenType.MAIN_PAGE, "Bazaar ➜ Test"));
    }

    private Result modifyLoreFor(
            TestSingleRestrictionHelper helper,
            ItemStack stack,
            List<Component> lore,
            @Nullable Slot slot,
            ScreenContext context
    ) {
        return helper.modifyLore(stack, lore, null, slot, context);
    }

    private boolean appliesToDebugFor(
            TestSingleRestrictionHelper helper,
            ItemStack stack,
            @Nullable Slot slot,
            ScreenContext context
    ) {
        return helper.appliesToDebug(stack, slot, context);
    }

    private Result appendDebugFor(
            TestSingleRestrictionHelper helper,
            ItemStack stack,
            List<Component> tooltip,
            @Nullable Slot slot,
            ScreenContext context
    ) {
        return helper.appendDebugTooltip(stack, tooltip, slot, context);
    }

    private Result click(TestSingleRestrictionHelper helper, FixtureScene scene, Slot slot) {
        return helper.onClick(slot.getItem(), scene.container().preClick(scene.screen(), scene.context(), slot));
    }

    private Result action(TestSingleRestrictionHelper helper, FixtureScene scene, Slot slot, ContainerAction action) {
        return helper.onClick(slot.getItem(), scene.container().action(slot).screen(scene.screen()).context(scene.context()).click(action).pre());
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private record FixtureScene(
            StubContainer container,
            Inventory playerInventory,
            ContainerScreen screen,
            ScreenContext context,
            Slot targetSlot,
            Slot otherSlot,
            Slot overlappingPlayerSlot,
            ItemStack targetStack,
            ItemStack otherStack,
            ItemStack playerStack
    ) {}

    private static final class TestSingleRestrictionHelper extends SingleRestrictionHelper<SingleRestrictionHelper.RestrictionState> {
        private final int safetyClicks;
        private final ScreenMatcher<BazaarScreenType> matcher;

        private List<RestrictionControl<?>> rules;
        private boolean enabled = true;
        private boolean stateEnabled = true;
        private int preloadMatchSlot = -1;

        private TestSingleRestrictionHelper(
                String name,
                int safetyClicks,
                List<RestrictionControl<?>> rules,
                ScreenMatcher<BazaarScreenType> matcher
        ) {
            super(name);
            this.safetyClicks = safetyClicks;
            this.rules = rules;
            this.matcher = matcher;
        }

        private TestSingleRestrictionHelper(String name, int safetyClicks, List<RestrictionControl<?>> rules) {
            this(name, safetyClicks, rules, BazaarScreenMatcher.of(BazaarScreenType.MAIN_PAGE));
        }

        @Override
        protected int getClicksOverride() {
            return safetyClicks;
        }

        @Override
        protected String getMessagePrefix() {
            return "Sell protected:";
        }

        @Override
        protected List<RestrictionControl<?>> getRestrictors() {
            return rules;
        }

        @Override
        protected boolean matchesPreloadSlot(@NotNull Slot slot, @NotNull ScreenContext context) {
            return preloadMatchSlot >= 0 && slot.getContainerSlot() == preloadMatchSlot;
        }

        @Override
        protected Optional<RestrictionState> makeState(@NotNull ContainerLoadedEvent event) {
            if (!stateEnabled) return Optional.empty();
            List<RestrictionControl<?>> snapshot = List.copyOf(rules);
            ItemStack stack = event.getContainer().getItem(TARGET_SLOT);

            return Optional.of(new RestrictionState() {
                @Override
                public @NotNull ItemInfo targetItem() {
                    return new ItemInfo(TARGET_SLOT, stack);
                }

                @Override
                public @NotNull List<RestrictionControl<?>> triggeredRestrictors() {
                    return snapshot;
                }
            });
        }

        @Override
        public boolean isEnabled() {
            return enabled;
        }

        @Override
        public ScreenMatcher<BazaarScreenType> screenConstraints() {
            return matcher;
        }
    }
}
