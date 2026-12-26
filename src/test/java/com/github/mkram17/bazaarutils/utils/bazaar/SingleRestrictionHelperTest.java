package com.github.mkram17.bazaarutils.utils.bazaar;

import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.minecraft.SlotInteractionEvent;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.RestrictionControl;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.assertions.RestrictionAssertions;
import com.github.mkram17.bazaarutils.testsupport.features.ItemModifiersFixture;
import com.github.mkram17.bazaarutils.testsupport.features.gui.inventory.restrictions.RestrictionFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.components.CustomDataComponentsFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.modifier.DebugTooltipFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.utils.Result;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import tech.thatgravyboat.skyblockapi.api.events.screen.ScreenInitializedEvent;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("SingleRestrictionHelper")
class SingleRestrictionHelperTest {
    private static final int TARGET_SLOT = 11;
    private static final int OTHER_SLOT = 12;
    private static final RestrictionControl<?> PRICE_RULE = RestrictionFixtures.priceAbove(100).build();
    private static final RestrictionControl<?> NAME_RULE = RestrictionFixtures.named("Mithril").build();

    @Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @Order(2)
    @RegisterExtension
    final BazaarScreenFixture screenFixture = BazaarScreenFixture.extension();

    @Order(3)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    @RegisterExtension
    final PlayerChatFixture playerChat = PlayerChatFixture.extension();

    @RegisterExtension
    final ItemModifiersFixture itemModifiers = ItemModifiersFixture.extension();

    @RegisterExtension
    final CustomDataComponentsFixture customDataComponents = CustomDataComponentsFixture.extension();

    @RegisterExtension
    final DebugTooltipFixture debugTooltip = DebugTooltipFixture.extension();

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Safety-click blocking lifecycle")
    class SafetyClickLifecycle {
        @ParameterizedTest(name = "safetyClicks={0}")
        @ValueSource(ints = {0, 1, 3})
        @DisplayName("cancels first N clicks, refreshes modifier after incrementing count, then lets next click proceed")
        void cancelsFirstNClicksThenAllowsNext(int safetyClicks) {
            FixtureScene scene = openScene(BazaarScreenType.MAIN_PAGE);
            TestSingleRestrictionHelper helper = eventBus.register(
                    new TestSingleRestrictionHelper("Test sell", safetyClicks, List.of(PRICE_RULE, NAME_RULE)));
            AtomicInteger hookInvocations = new AtomicInteger();
            itemModifiers.onTryModify(call -> {
                int count = hookInvocations.incrementAndGet();
                assertEquals(count, helper.getClicks(), "clicks must be incremented before retriggerSlotModifier runs");
                assertSame(scene.targetStack(), call.stack());
                assertSame(scene.targetSlot(), call.slot());
            });

            loadContainer(scene);

            for (int i = 0; i < safetyClicks; i++) {
                SlotInteractionEvent click = scene.container().clickSlot(scene.screen(), scene.targetSlot());
                eventBus.post(click);

                assertTrue(click.isCancelled());
                assertEquals(i + 1, helper.getClicks());
                int expectedRemaining = safetyClicks - (i + 1);
                assertEquals(
                        "Sell protected: PRICE > 100.0 NAME: Mithril (Safety Clicks Left: " + expectedRemaining + ")",
                        playerChat.infoMessages().get(i).text());
            }

            assertEquals(safetyClicks, hookInvocations.get());
            playerChat.clear();
            itemModifiers.clear();

            SlotInteractionEvent overrideClick = scene.container().clickSlot(scene.screen(), scene.targetSlot());
            eventBus.post(overrideClick);
            assertFalse(overrideClick.isCancelled());
            assertEquals(safetyClicks, helper.getClicks());
            playerChat.assertNoInfo();
            itemModifiers.assertNoInteractions();
        }

        @ParameterizedTest(name = "actionType={0}")
        @EnumSource(value = ContainerInput.class, names = {"PICKUP", "QUICK_MOVE", "SWAP", "THROW"})
        @DisplayName("gates both mouse and keyboard container actions on restricted slots")
        void gatesMouseAndKeyboardActions(ContainerInput actionType) {
            FixtureScene scene = openScene(BazaarScreenType.MAIN_PAGE);
            TestSingleRestrictionHelper helper = eventBus.register(
                    new TestSingleRestrictionHelper("Test sell", 2, List.of(PRICE_RULE)));
            loadContainer(scene);

            SlotInteractionEvent action = scene.container().clickSlot(scene.screen(), scene.targetSlot(), 0, actionType, false);
            eventBus.post(action);

            assertTrue(action.isCancelled());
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

            SlotInteractionEvent otherContainerClick = scene.container().clickSlot(scene.screen(), scene.otherSlot());
            SlotInteractionEvent playerClick = scene.container().clickSlot(scene.screen(), scene.overlappingPlayerSlot());
            eventBus.post(otherContainerClick);
            eventBus.post(playerClick);

            assertFalse(otherContainerClick.isCancelled());
            assertFalse(playerClick.isCancelled());
            assertEquals(0, helper.getClicks());
            playerChat.assertNoInfo();
            itemModifiers.assertNoInteractions();
        }

        @Test
        @DisplayName("allows unrestricted and unloaded states without blocking, chatting, or retriggering")
        void allowsUnrestrictedAndFailsSafeWhenStateEmpty() {
            FixtureScene scene = openScene(BazaarScreenType.MAIN_PAGE);

            TestSingleRestrictionHelper clearHelper = eventBus.register(
                    new TestSingleRestrictionHelper("Clear sell", 2, List.of()));
            loadContainer(scene);
            SlotInteractionEvent clearClick = scene.container().clickSlot(scene.screen(), scene.targetSlot());
            eventBus.post(clearClick);
            assertFalse(clearClick.isCancelled());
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

            SlotInteractionEvent emptyClick = scene.container().clickSlot(scene.screen(), scene.targetSlot());
            eventBus.post(emptyClick);
            assertFalse(emptyClick.isCancelled());
            assertEquals(0, emptyStateHelper.getClicks());
            playerChat.assertNoInfo();
            itemModifiers.assertNoInteractions();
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

            eventBus.post(scene.container().clickSlot(scene.screen(), scene.targetSlot()));
            assertEquals(1, helper.getClicks());

            eventBus.post(new ScreenInitializedEvent(scene.screen()));
            assertEquals(0, helper.getClicks());
            assertTrue(helper.getState().isEmpty());

            loadContainer(scene);
            SlotInteractionEvent clickAfterReload = scene.container().clickSlot(scene.screen(), scene.targetSlot());
            eventBus.post(clickAfterReload);
            assertTrue(clickAfterReload.isCancelled());
            assertEquals(1, helper.getClicks());
        }

        @Test
        @DisplayName("resets clicks and swaps between restricted and clear states on container reload")
        void resetsClicksAndUpdatesRestrictedStateOnReload() {
            FixtureScene scene = openScene(BazaarScreenType.MAIN_PAGE);
            TestSingleRestrictionHelper helper = eventBus.register(
                    new TestSingleRestrictionHelper("Test sell", 2, List.of(PRICE_RULE)));
            loadContainer(scene);

            eventBus.post(scene.container().clickSlot(scene.screen(), scene.targetSlot()));
            assertEquals(1, helper.getClicks());

            helper.rules = List.of();
            loadContainer(scene);
            assertEquals(0, helper.getClicks());
            assertFalse(helper.appliesTo(scene.targetStack(), scene.targetSlot(), scene.context()));
            SlotInteractionEvent clearClick = scene.container().clickSlot(scene.screen(), scene.targetSlot());
            eventBus.post(clearClick);
            assertFalse(clearClick.isCancelled());

            helper.rules = List.of(NAME_RULE);
            loadContainer(scene);
            assertEquals(0, helper.getClicks());
            assertTrue(helper.appliesTo(scene.targetStack(), scene.targetSlot(), scene.context()));
            SlotInteractionEvent restrictedClick = scene.container().clickSlot(scene.screen(), scene.targetSlot());
            eventBus.post(restrictedClick);
            assertTrue(restrictedClick.isCancelled());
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

            // Unloaded state: gated off by appliesTo / appliesToDebug (ItemModifiers skips modifyLore/patchComponents).
            assertFalse(helper.appliesTo(scene.targetStack(), scene.targetSlot(), scene.context()));
            assertFalse(appliesToDebugFor(helper, scene.targetStack(), scene.targetSlot(), scene.context()));

            // Loaded restricted: blocking (0/2), remaining = 2.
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

            // After click 1: blocking (1/2), remaining = 1.
            eventBus.post(scene.container().clickSlot(scene.screen(), scene.targetSlot()));
            assertTrue(helper.appliesTo(scene.targetStack(), scene.targetSlot(), scene.context()));
            List<Component> lore1 = RestrictionFixtures.mutableLore("Target Button", "Body");
            assertEquals(Result.HANDLED, modifyLoreFor(helper, scene.targetStack(), lore1, scene.targetSlot(), scene.context()));
            RestrictionAssertions.assertSafetyClicksLore(lore1, "Target Button", 1, true, List.of("Body"));
            RestrictionAssertions.assertSafetyClicksPatch(helper.patchComponents(scene.targetStack(), scene.targetSlot()), 1);

            // After click 2: overridden (2/2), remaining = 0.
            eventBus.post(scene.container().clickSlot(scene.screen(), scene.targetSlot()));
            assertFalse(helper.appliesTo(scene.targetStack(), scene.targetSlot(), scene.context()));
            assertEquals(Result.UNMODIFIED, modifyLoreFor(helper, scene.targetStack(), RestrictionFixtures.mutableLore("Target Button", "Body"), scene.targetSlot(), scene.context()));
            RestrictionAssertions.assertNoPatch(helper.patchComponents(scene.targetStack(), scene.targetSlot()));
            assertTrue(appliesToDebugFor(helper, scene.targetStack(), scene.targetSlot(), scene.context()));
            List<Component> debug2 = RestrictionFixtures.mutableLore("Target Button");
            assertEquals(Result.HANDLED, appendDebugFor(helper, scene.targetStack(), debug2, scene.targetSlot(), scene.context()));
            RestrictionAssertions.assertDebugTooltip(debug2, 1, "Test sell: overridden (2/2)", true, List.of("Rule: PRICE > 100.0"));

            // Reloaded clear: modifiers off, debug still active with clear + Rules: none.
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
        @Test
        @DisplayName("honors @OnlyWhenEnabled, @OnlyOnSkyBlock, and @OnlyBazaarScreen predicates")
        void honorsInheritedEventPredicates() {
            FixtureScene scene = openScene(BazaarScreenType.MAIN_PAGE);
            TestSingleRestrictionHelper helper = eventBus.register(
                    new TestSingleRestrictionHelper("Gated sell", 2, List.of(PRICE_RULE)));

            // Disabled feature skips ContainerLoadedEvent.
            helper.enabled = false;
            loadContainer(scene);
            assertTrue(helper.getState().isEmpty());

            // Off SkyBlock skips ContainerLoadedEvent.
            helper.enabled = true;
            eventBus.setOnSkyBlock(false);
            loadContainer(scene);
            assertTrue(helper.getState().isEmpty());

            // Wrong Bazaar screen skips ContainerLoadedEvent.
            eventBus.setOnSkyBlock(true);
            screenFixture.setCurrentScreen(scene.screen(), BazaarScreenType.ORDERS_PAGE);
            eventBus.post(scene.container().loadedEvent(scene.screen(), BazaarScreenType.ORDERS_PAGE, "Bazaar Orders"));
            assertTrue(helper.getState().isEmpty());

            // Matching context loads state and blocks clicks.
            screenFixture.setCurrentScreen(scene.screen(), BazaarScreenType.MAIN_PAGE);
            loadContainer(scene);
            assertTrue(helper.getState().isPresent());

            // Disabling feature mid-screen skips SlotInteractionEvent.
            helper.enabled = false;
            SlotInteractionEvent disabledClick = scene.container().clickSlot(scene.screen(), scene.targetSlot());
            eventBus.post(disabledClick);
            assertFalse(disabledClick.isCancelled());
            assertEquals(0, helper.getClicks());

            // Leaving SkyBlock skips SlotInteractionEvent.
            helper.enabled = true;
            eventBus.setOnSkyBlock(false);
            SlotInteractionEvent offSkyBlockClick = scene.container().clickSlot(scene.screen(), scene.targetSlot());
            eventBus.post(offSkyBlockClick);
            assertFalse(offSkyBlockClick.isCancelled());
            assertEquals(0, helper.getClicks());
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

            loadContainer(scene);
            assertTrue(mainOnlyEnabled.getState().isPresent());
            assertTrue(ordersOnlyDisabled.getState().isEmpty());

            SlotInteractionEvent mainClick = scene.container().clickSlot(scene.screen(), scene.targetSlot());
            eventBus.post(mainClick);
            assertTrue(mainClick.isCancelled());
            assertEquals(1, mainOnlyEnabled.getClicks());
            assertEquals(0, ordersOnlyDisabled.getClicks());

            // Switch to a distinct ORDERS_PAGE screen instance and enable the second listener only.
            ContainerScreen ordersScreen = scene.container().asContainerScreen();
            screenFixture.setCurrentScreen(ordersScreen, BazaarScreenType.ORDERS_PAGE);
            ordersOnlyDisabled.enabled = true;
            eventBus.post(scene.container().loadedEvent(ordersScreen, BazaarScreenType.ORDERS_PAGE, "Bazaar Orders"));
            assertTrue(ordersOnlyDisabled.getState().isPresent());

            // Click on ORDERS_PAGE should fire only ordersOnlyDisabled, leaving mainOnlyEnabled at 1.
            SlotInteractionEvent ordersClick = scene.container().clickSlot(ordersScreen, scene.container().slot(ordersScreen, TARGET_SLOT));
            eventBus.post(ordersClick);
            assertTrue(ordersClick.isCancelled());
            assertEquals(1, mainOnlyEnabled.getClicks());
            assertEquals(1, ordersOnlyDisabled.getClicks());
        }
    }

    @Nested
    @DisplayName("GenerationKeyed tracking")
    class GenerationTracking {
        @Test
        @DisplayName("bumps generation on load, init, and blocking clicks, but not on allowed or unrelated clicks")
        void bumpsGenerationOnlyOnStateChangingEvents() {
            FixtureScene scene = openScene(BazaarScreenType.MAIN_PAGE);
            TestSingleRestrictionHelper helper = eventBus.register(
                    new TestSingleRestrictionHelper("Tracked sell", 1, List.of(PRICE_RULE)));

            var g0 = helper.getGeneration();
            loadContainer(scene);
            var g1 = helper.getGeneration();
            assertNotSame(g0, g1);

            // Unrelated container slot and overlapping player slot must NOT bump generation.
            eventBus.post(scene.container().clickSlot(scene.screen(), scene.otherSlot()));
            eventBus.post(scene.container().clickSlot(scene.screen(), scene.overlappingPlayerSlot()));
            assertSame(g1, helper.getGeneration());

            // Blocking click bumps generation.
            eventBus.post(scene.container().clickSlot(scene.screen(), scene.targetSlot()));
            var g2 = helper.getGeneration();
            assertNotSame(g1, g2);

            // Override click (allowed) must NOT bump generation.
            eventBus.post(scene.container().clickSlot(scene.screen(), scene.targetSlot()));
            assertSame(g2, helper.getGeneration());

            // ScreenInitializedEvent resets state and bumps generation.
            eventBus.post(new ScreenInitializedEvent(scene.screen()));
            var g3 = helper.getGeneration();
            assertNotSame(g2, g3);

            // Unrestricted reload bumps on load, not on allowed click.
            helper.rules = List.of();
            loadContainer(scene);
            var g4 = helper.getGeneration();
            assertNotSame(g3, g4);
            eventBus.post(scene.container().clickSlot(scene.screen(), scene.targetSlot()));
            assertSame(g4, helper.getGeneration());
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

        private TestSingleRestrictionHelper(String name, int safetyClicks, List<RestrictionControl<?>> rules) {
            this(name, safetyClicks, rules, BazaarScreenMatcher.of(BazaarScreenType.MAIN_PAGE));
        }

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
