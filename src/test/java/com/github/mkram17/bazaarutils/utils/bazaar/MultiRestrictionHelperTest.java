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
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import tech.thatgravyboat.skyblockapi.api.events.screen.ScreenInitializedEvent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("MultiRestrictionHelper")
class MultiRestrictionHelperTest {
    private static final int SLOT_A = 10;
    private static final int SLOT_B = 11;
    private static final int CLEAR_SLOT = 12;
    private static final int UNTRACKED_SLOT = 13;
    private static final RestrictionControl<?> PRICE_RULE = RestrictionFixtures.priceAbove(100).build();
    private static final RestrictionControl<?> VOLUME_RULE = RestrictionFixtures.volumeAbove(10).build();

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
    @DisplayName("Per-slot click isolation and hooks")
    class MultiSlotClickIsolation {
        @Test
        @DisplayName("tracks independent click counters per slot across all getClicks overloads")
        void tracksIndependentCountersPerSlot() {
            MultiScene scene = openScene();
            TestMultiRestrictionHelper helper = eventBus.register(new TestMultiRestrictionHelper("Multi sell", 2));
            helper.restrictionsToCompute = Map.of(
                    scene.infoA(), List.of(PRICE_RULE),
                    scene.infoB(), List.of(VOLUME_RULE),
                    scene.clearInfo(), List.of());
            loadContainer(scene);

            // Exhaust slot A (2 blocked clicks -> 3rd proceeds).
            eventBus.post(scene.container().clickSlot(scene.screen(), scene.slotA()));
            eventBus.post(scene.container().clickSlot(scene.screen(), scene.slotA()));
            assertEquals(2, helper.getClicks(SLOT_A));
            assertEquals(2, helper.getClicks(scene.infoA()));
            assertEquals(2, helper.getClicks(scene.slotA()));
            assertEquals(0, helper.getClicks(SLOT_B));
            assertEquals(0, helper.getClicks(scene.infoB()));
            assertEquals(0, helper.getClicks(scene.slotB()));
            assertEquals(0, helper.getClicks(UNTRACKED_SLOT));

            SlotInteractionEvent thirdA = scene.container().clickSlot(scene.screen(), scene.slotA());
            eventBus.post(thirdA);
            assertFalse(thirdA.isCancelled());

            // Slot B must still be completely untouched with full safety clicks remaining.
            assertTrue(helper.appliesTo(scene.infoB().itemStack(), scene.slotB(), scene.context()));
            RestrictionAssertions.assertSafetyClicksPatch(helper.patchComponents(scene.infoB().itemStack(), scene.slotB()), 2);
            List<Component> loreB = RestrictionFixtures.mutableLore("Slot B", "Body B");
            assertEquals(Result.HANDLED, modifyLoreFor(helper, scene.infoB().itemStack(), loreB, scene.slotB(), scene.context()));
            RestrictionAssertions.assertSafetyClicksLore(loreB, "Slot B", 2, true, List.of("Body B"));

            // Tracked-but-clear and untracked slots proceed immediately.
            SlotInteractionEvent clearClick = scene.container().clickSlot(scene.screen(), scene.clearSlot());
            SlotInteractionEvent untrackedClick = scene.container().clickSlot(scene.screen(), scene.untrackedSlot());
            eventBus.post(clearClick);
            eventBus.post(untrackedClick);
            assertFalse(clearClick.isCancelled());
            assertFalse(untrackedClick.isCancelled());
        }

        @ParameterizedTest(name = "actionType={0}")
        @EnumSource(value = ContainerInput.class, names = {"PICKUP", "QUICK_MOVE", "SWAP", "THROW"})
        @DisplayName("gates mouse and keyboard ContainerInput actions per restricted slot")
        void gatesMouseAndKeyboardActions(ContainerInput actionType) {
            MultiScene scene = openScene();
            TestMultiRestrictionHelper helper = eventBus.register(new TestMultiRestrictionHelper("Multi sell", 2));
            helper.restrictionsToCompute = Map.of(scene.infoA(), List.of(PRICE_RULE));
            loadContainer(scene);

            SlotInteractionEvent action = scene.container().clickSlot(scene.screen(), scene.slotA(), 0, actionType, false);
            eventBus.post(action);

            assertTrue(action.isCancelled());
            assertEquals(1, helper.getClicks(SLOT_A));
            assertEquals(0, helper.getClicks(SLOT_B));
        }

        @Test
        @DisplayName("never blocks when threshold is zero and renders overridden (0/0)")
        void zeroThresholdNeverBlocksAndShowsOverridden() {
            MultiScene scene = openScene();
            TestMultiRestrictionHelper helper = eventBus.register(new TestMultiRestrictionHelper("Multi sell", 0));
            helper.restrictionsToCompute = Map.of(scene.infoA(), List.of(PRICE_RULE));
            loadContainer(scene);

            SlotInteractionEvent click = scene.container().clickSlot(scene.screen(), scene.slotA());
            eventBus.post(click);
            assertFalse(click.isCancelled());
            assertEquals(0, helper.getClicks(SLOT_A));
            assertFalse(helper.appliesTo(scene.infoA().itemStack(), scene.slotA(), scene.context()));

            List<Component> tooltip = RestrictionFixtures.mutableLore("Slot A");
            assertEquals(Result.HANDLED, appendDebugFor(helper, scene.infoA().itemStack(), tooltip, scene.slotA(), scene.context()));
            RestrictionAssertions.assertDebugTooltip(tooltip, 1, "Multi sell: overridden (0/0)", false, List.of());
        }

        @Test
        @DisplayName("increments tracked clicks before retriggerSlotModifier and invokes custom getMessage hook")
        void incrementsBeforeRetriggerAndPassesHookArguments() {
            MultiScene scene = openScene();
            TestMultiRestrictionHelper helper = eventBus.register(new TestMultiRestrictionHelper("Multi sell", 2));
            helper.stateValue = "loaded-state";
            helper.restrictionsToCompute = Map.of(scene.infoA(), List.of(PRICE_RULE, VOLUME_RULE));
            record MessageCapture(String state, ItemInfo item, List<RestrictionControl<?>> rules, int remaining) {}
            AtomicReference<MessageCapture> lastMessage = new AtomicReference<>();
            helper.messageHook = (state, item, rules, remaining) -> {
                lastMessage.set(new MessageCapture(state, item, rules, remaining));
                return "custom-" + item.slotIndex() + "-" + remaining;
            };

            AtomicInteger hookCalls = new AtomicInteger();
            itemModifiers.onTryModify(call -> {
                int callNumber = hookCalls.incrementAndGet();
                assertEquals(callNumber, helper.getClicks(SLOT_A));
                assertEquals(callNumber < 2, helper.appliesTo(scene.infoA().itemStack(), scene.slotA(), scene.context()));
            });

            loadContainer(scene);
            eventBus.post(scene.container().clickSlot(scene.screen(), scene.slotA()));
            assertEquals(new MessageCapture("loaded-state", scene.infoA(), List.of(PRICE_RULE, VOLUME_RULE), 1), lastMessage.get());
            assertEquals("custom-10-1", playerChat.infoMessages().getFirst().text());

            eventBus.post(scene.container().clickSlot(scene.screen(), scene.slotA()));
            assertEquals(new MessageCapture("loaded-state", scene.infoA(), List.of(PRICE_RULE, VOLUME_RULE), 0), lastMessage.get());
            assertEquals("custom-10-0", playerChat.infoMessages().get(1).text());
            assertEquals(2, hookCalls.get());
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Defensive state loading and immutability")
    class DefensiveStateLoadingAndImmutability {
        @ParameterizedTest(name = "{0}")
        @MethodSource("defensiveLoadCases")
        @DisplayName("handles empty state, null maps, null keys, and null rule lists safely")
        void handlesDefensiveInputsSafely(LoadCase testCase) {
            MultiScene scene = openScene();
            TestMultiRestrictionHelper helper = eventBus.register(new TestMultiRestrictionHelper("Multi sell", 2));
            helper.stateValue = testCase.stateValue();
            helper.restrictionsToCompute = testCase.computedMap();

            loadContainer(scene);
            assertEquals(testCase.expectedSize(), helper.getComputedRestrictions().size());

            if (testCase.expectSlotATrackedClear()) {
                assertEquals(List.of(), helper.getComputedRestrictions().get(scene.infoA()));
                assertFalse(helper.appliesTo(scene.infoA().itemStack(), scene.slotA(), scene.context()));
                assertTrue(appliesToDebugFor(helper, scene.infoA().itemStack(), scene.slotA(), scene.context()));
            } else {
                assertFalse(appliesToDebugFor(helper, scene.infoA().itemStack(), scene.slotA(), scene.context()));
            }
        }

        @Test
        @DisplayName("insulates computedRestrictions from caller mutations and rejects direct mutation")
        void insulatesComputedRestrictionsFromMutation() {
            MultiScene scene = openScene();
            TestMultiRestrictionHelper helper = eventBus.register(new TestMultiRestrictionHelper("Multi sell", 2));
            List<RestrictionControl<?>> mutableRules = new ArrayList<>(List.of(PRICE_RULE));
            Map<ItemInfo, List<RestrictionControl<?>>> mutableMap = new LinkedHashMap<>();
            mutableMap.put(scene.infoA(), mutableRules);
            helper.restrictionsToCompute = mutableMap;

            loadContainer(scene);

            // Mutate caller-owned structures after load.
            mutableRules.clear();
            mutableMap.clear();

            Map<ItemInfo, List<RestrictionControl<?>>> exposed = helper.getComputedRestrictions();
            assertEquals(1, exposed.size());
            assertEquals(List.of(PRICE_RULE), exposed.get(scene.infoA()));
            assertThrows(UnsupportedOperationException.class, () -> exposed.put(scene.infoB(), List.of()));
            assertThrows(UnsupportedOperationException.class, () -> exposed.get(scene.infoA()).add(VOLUME_RULE));

            SlotInteractionEvent click = scene.container().clickSlot(scene.screen(), scene.slotA());
            eventBus.post(click);
            assertTrue(click.isCancelled());
        }

        @Test
        @DisplayName("wipes tracked restrictions and per-slot counts on screen init and reload")
        void wipesStateOnScreenInitAndReload() {
            MultiScene scene = openScene();
            TestMultiRestrictionHelper helper = eventBus.register(new TestMultiRestrictionHelper("Multi sell", 2));
            helper.restrictionsToCompute = Map.of(scene.infoA(), List.of(PRICE_RULE));
            loadContainer(scene);

            eventBus.post(scene.container().clickSlot(scene.screen(), scene.slotA()));
            assertEquals(1, helper.getClicks(SLOT_A));
            assertEquals(1, helper.getComputedRestrictions().size());

            eventBus.post(new ScreenInitializedEvent(scene.screen()));
            assertEquals(0, helper.getClicks(SLOT_A));
            assertTrue(helper.getComputedRestrictions().isEmpty());

            loadContainer(scene);
            eventBus.post(scene.container().clickSlot(scene.screen(), scene.slotA()));
            assertEquals(1, helper.getClicks(SLOT_A));

            helper.restrictionsToCompute = Map.of(scene.infoB(), List.of(VOLUME_RULE));
            loadContainer(scene);
            assertEquals(0, helper.getClicks(SLOT_A));
            assertEquals(0, helper.getClicks(SLOT_B));
            assertFalse(helper.getComputedRestrictions().containsKey(scene.infoA()));
            assertTrue(helper.getComputedRestrictions().containsKey(scene.infoB()));
        }

        Stream<LoadCase> defensiveLoadCases() {
            ItemInfo infoA = new ItemInfo(SLOT_A, ItemInfoFixtures.itemStack("Slot A", "Body A"));
            Map<ItemInfo, List<RestrictionControl<?>>> nullKeyAndValueMap = new LinkedHashMap<>();
            nullKeyAndValueMap.put(null, List.of(PRICE_RULE));
            nullKeyAndValueMap.put(infoA, null);

            return Stream.of(
                    new LoadCase("Optional.empty state clears restrictions", null, Map.of(infoA, List.of(PRICE_RULE)), 0, false),
                    new LoadCase("null computed map clears restrictions", "state", null, 0, false),
                    new LoadCase("empty computed map clears restrictions", "state", Map.of(), 0, false),
                    new LoadCase("null key skipped and null rule list normalized to empty list", "state", nullKeyAndValueMap, 1, true));
        }

        record LoadCase(
                String label,
                @Nullable String stateValue,
                @Nullable Map<ItemInfo, List<RestrictionControl<?>>> computedMap,
                int expectedSize,
                boolean expectSlotATrackedClear
        ) {
            @Override
            public String toString() {
                return label;
            }
        }
    }

    @Nested
    @DisplayName("Player-inventory index overlap isolation (0-35)")
    class PlayerInventoryOverlapIsolation {
        @Test
        @DisplayName("ignores player inventory slot sharing container slot index across all six boundaries")
        void ignoresOverlappingPlayerInventorySlotAcrossAllBoundaries() {
            MultiScene scene = openScene();
            // Place the exact same ItemStack reference into the overlapping player slot too.
            scene.playerInventory().setItem(SLOT_A, scene.infoA().itemStack());

            TestMultiRestrictionHelper helper = eventBus.register(new TestMultiRestrictionHelper("Multi sell", 2));
            helper.restrictionsToCompute = Map.of(scene.infoA(), List.of(PRICE_RULE));
            loadContainer(scene);

            // 1. onSlotClicked on player slot never cancels or increments.
            SlotInteractionEvent playerClick = scene.container().clickSlot(scene.screen(), scene.playerOverlapSlotA());
            eventBus.post(playerClick);
            assertFalse(playerClick.isCancelled());
            assertEquals(0, helper.getClicks(SLOT_A));

            // Advance container slot 10 to clicks == 1.
            eventBus.post(scene.container().clickSlot(scene.screen(), scene.slotA()));
            assertEquals(1, helper.getClicks(SLOT_A));

            // 2. getClicks(playerSlot) remains 0 even though container slot 10 has clicks == 1.
            assertEquals(0, helper.getClicks(scene.playerOverlapSlotA()));

            // 3. appliesTo(stack, playerSlot, ctx) is false.
            assertFalse(helper.appliesTo(scene.infoA().itemStack(), scene.playerOverlapSlotA(), scene.context()));

            // 4. patchComponents(stack, playerSlot) is empty.
            RestrictionAssertions.assertNoPatch(helper.patchComponents(scene.infoA().itemStack(), scene.playerOverlapSlotA()));

            // 5. Debug and lore modification ignore the player slot even when holding the same reference.
            assertFalse(appliesToDebugFor(helper, scene.infoA().itemStack(), scene.playerOverlapSlotA(), scene.context()));
            assertEquals(
                    Result.UNMODIFIED,
                    modifyLoreFor(
                            helper,
                            scene.infoA().itemStack(),
                            RestrictionFixtures.mutableLore("Slot A", "Body A"),
                            scene.playerOverlapSlotA(),
                            scene.context()));
            List<Component> playerDebug = RestrictionFixtures.mutableLore("Slot A");
            assertEquals(Result.UNMODIFIED, appendDebugFor(helper, scene.infoA().itemStack(), playerDebug, scene.playerOverlapSlotA(), scene.context()));
            assertEquals(1, playerDebug.size());

            // 6. retriggerSlotModifier on player slot produces zero ItemModifiers calls.
            itemModifiers.clear();
            helper.retriggerSlotModifier(scene.playerOverlapSlotA());
            itemModifiers.assertNoInteractions();
        }
    }

    @Nested
    @DisplayName("Tracked-but-clear vs restricted vs untracked")
    class TrackedClearVsUntrackedModifiersAndDebug {
        @Test
        @DisplayName("distinguishes restricted, tracked-but-clear, and untracked slots across modifiers and debug tooltips")
        void distinguishesRestrictedClearAndUntrackedSlots() {
            MultiScene scene = openScene();
            TestMultiRestrictionHelper helper = eventBus.register(new TestMultiRestrictionHelper("Multi sell", 2));
            helper.restrictionsToCompute = Map.of(
                    scene.infoA(), List.of(PRICE_RULE),
                    scene.clearInfo(), List.of());
            loadContainer(scene);
            debugTooltip.setAltDown(true);

            // Restricted slot A: modifiers active + debug blocking.
            assertTrue(helper.appliesTo(scene.infoA().itemStack(), scene.slotA(), scene.context()));
            RestrictionAssertions.assertSafetyClicksPatch(helper.patchComponents(scene.infoA().itemStack(), scene.slotA()), 2);
            List<Component> loreA = RestrictionFixtures.mutableLore("Slot A", "Body A");
            assertEquals(Result.HANDLED, modifyLoreFor(helper, scene.infoA().itemStack(), loreA, scene.slotA(), scene.context()));
            RestrictionAssertions.assertSafetyClicksLore(loreA, "Slot A", 2, true, List.of("Body A"));
            assertTrue(appliesToDebugFor(helper, scene.infoA().itemStack(), scene.slotA(), scene.context()));
            List<Component> debugA = RestrictionFixtures.mutableLore("Slot A");
            assertEquals(Result.HANDLED, appendDebugFor(helper, scene.infoA().itemStack(), debugA, scene.slotA(), scene.context()));
            RestrictionAssertions.assertDebugTooltip(debugA, 1, "Multi sell: blocking (0/2)", true, List.of("Rule: PRICE > 100.0"));

            // Tracked-but-clear slot: modifiers off, debug ON showing clear + Rules: none.
            assertFalse(helper.appliesTo(scene.clearInfo().itemStack(), scene.clearSlot(), scene.context()));
            RestrictionAssertions.assertNoPatch(helper.patchComponents(scene.clearInfo().itemStack(), scene.clearSlot()));
            assertEquals(Result.UNMODIFIED, modifyLoreFor(helper, scene.clearInfo().itemStack(), RestrictionFixtures.mutableLore("Clear Slot", "Body C"), scene.clearSlot(), scene.context()));
            assertTrue(appliesToDebugFor(helper, scene.clearInfo().itemStack(), scene.clearSlot(), scene.context()));
            List<Component> debugClear = RestrictionFixtures.mutableLore("Clear Slot");
            assertEquals(Result.HANDLED, appendDebugFor(helper, scene.clearInfo().itemStack(), debugClear, scene.clearSlot(), scene.context()));
            RestrictionAssertions.assertDebugTooltip(debugClear, 1, "Multi sell: clear", true, List.of("Rules: none"));

            // Untracked slot: modifiers off AND debug off (Result.UNMODIFIED).
            assertFalse(helper.appliesTo(scene.untrackedStack(), scene.untrackedSlot(), scene.context()));
            RestrictionAssertions.assertNoPatch(helper.patchComponents(scene.untrackedStack(), scene.untrackedSlot()));
            assertEquals(Result.UNMODIFIED, modifyLoreFor(helper, scene.untrackedStack(), RestrictionFixtures.mutableLore("Untracked Slot", "Body U"), scene.untrackedSlot(), scene.context()));
            assertFalse(appliesToDebugFor(helper, scene.untrackedStack(), scene.untrackedSlot(), scene.context()));
            List<Component> debugUntracked = RestrictionFixtures.mutableLore("Untracked Slot");
            assertEquals(Result.UNMODIFIED, appendDebugFor(helper, scene.untrackedStack(), debugUntracked, scene.untrackedSlot(), scene.context()));
            assertEquals(1, debugUntracked.size());
        }
    }

    @Nested
    @DisplayName("Null slot rejection")
    class NullSlotRejection {
        @Test
        @DisplayName("returns inactive results across all modifier and debug hooks when slot is null")
        void returnsInactiveWhenSlotNull() {
            MultiScene scene = openScene();
            TestMultiRestrictionHelper helper = eventBus.register(new TestMultiRestrictionHelper("Multi sell", 2));
            helper.restrictionsToCompute = Map.of(
                    scene.infoA(), List.of(PRICE_RULE),
                    scene.clearInfo(), List.of());
            loadContainer(scene);

            assertFalse(helper.appliesTo(scene.infoA().itemStack(), null, scene.context()));
            assertFalse(appliesToDebugFor(helper, scene.infoA().itemStack(), null, scene.context()));
            assertEquals(
                    Result.UNMODIFIED,
                    modifyLoreFor(
                            helper,
                            scene.infoA().itemStack(),
                            RestrictionFixtures.mutableLore("Slot A", "Body A"),
                            null,
                            scene.context()));
            List<Component> tooltip = RestrictionFixtures.mutableLore("Slot A");
            assertEquals(Result.UNMODIFIED, appendDebugFor(helper, scene.infoA().itemStack(), tooltip, null, scene.context()));
            assertEquals(1, tooltip.size());
            RestrictionAssertions.assertNoPatch(helper.patchComponents(scene.infoA().itemStack(), null));

            assertFalse(helper.appliesTo(scene.clearInfo().itemStack(), null, scene.context()));
            assertFalse(appliesToDebugFor(helper, scene.clearInfo().itemStack(), null, scene.context()));
            RestrictionAssertions.assertNoPatch(helper.patchComponents(scene.clearInfo().itemStack(), null));
            RestrictionAssertions.assertNoPatch(helper.patchComponents(scene.untrackedStack(), null));
        }
    }

    @Nested
    @DisplayName("GenerationKeyed tracking")
    class GenerationTracking {
        @Test
        @DisplayName("bumps generation on load, init, and blocking clicks, but not on allowed or unrelated clicks")
        void bumpsGenerationOnlyOnStateChangingEvents() {
            MultiScene scene = openScene();
            TestMultiRestrictionHelper helper = eventBus.register(new TestMultiRestrictionHelper("Tracked multi", 1));
            helper.restrictionsToCompute = Map.of(
                    scene.infoA(), List.of(PRICE_RULE),
                    scene.clearInfo(), List.of());

            var g0 = helper.getGeneration();
            loadContainer(scene);
            var g1 = helper.getGeneration();
            assertNotSame(g0, g1);

            // Clear, untracked, and overlapping player clicks must NOT bump generation.
            eventBus.post(scene.container().clickSlot(scene.screen(), scene.clearSlot()));
            eventBus.post(scene.container().clickSlot(scene.screen(), scene.untrackedSlot()));
            eventBus.post(scene.container().clickSlot(scene.screen(), scene.playerOverlapSlotA()));
            assertSame(g1, helper.getGeneration());

            // Blocking click bumps generation.
            eventBus.post(scene.container().clickSlot(scene.screen(), scene.slotA()));
            var g2 = helper.getGeneration();
            assertNotSame(g1, g2);

            // Override click (allowed) must NOT bump generation.
            eventBus.post(scene.container().clickSlot(scene.screen(), scene.slotA()));
            assertSame(g2, helper.getGeneration());

            // ScreenInitializedEvent resets state and bumps generation.
            eventBus.post(new ScreenInitializedEvent(scene.screen()));
            assertNotSame(g2, helper.getGeneration());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private MultiScene openScene() {
        ItemStack stackA = ItemInfoFixtures.itemStack("Slot A", "Body A");
        ItemStack stackB = ItemInfoFixtures.itemStack("Slot B", "Body B");
        ItemStack clearStack = ItemInfoFixtures.itemStack("Clear Slot", "Body C");
        ItemStack untrackedStack = ItemInfoFixtures.itemStack("Untracked Slot", "Body U");
        ItemStack playerStack = ItemInfoFixtures.itemStack("Player Overlap", "Body P");

        Inventory playerInventory = StubContainer.stubPlayerInventory(SLOT_A, playerStack);
        StubContainer container = StubContainer.chest(3)
                .put(SLOT_A, stackA)
                .put(SLOT_B, stackB)
                .put(CLEAR_SLOT, clearStack)
                .put(UNTRACKED_SLOT, untrackedStack);
        ContainerScreen screen = container.asContainerScreen(playerInventory);
        ScreenContext context = screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);

        return new MultiScene(
                container,
                playerInventory,
                screen,
                context,
                container.slot(screen, SLOT_A),
                container.slot(screen, SLOT_B),
                container.slot(screen, CLEAR_SLOT),
                container.slot(screen, UNTRACKED_SLOT),
                container.playerSlot(screen, SLOT_A),
                new ItemInfo(SLOT_A, stackA),
                new ItemInfo(SLOT_B, stackB),
                new ItemInfo(CLEAR_SLOT, clearStack),
                untrackedStack,
                playerStack);
    }

    private void loadContainer(MultiScene scene) {
        eventBus.post(scene.container().loadedEvent(scene.screen(), BazaarScreenType.MAIN_PAGE, "Bazaar ➜ Multi"));
    }

    private Result modifyLoreFor(
            TestMultiRestrictionHelper helper,
            ItemStack stack,
            List<Component> lore,
            @Nullable Slot slot,
            ScreenContext context
    ) {
        return helper.modifyLore(stack, lore, null, slot, context);
    }

    private boolean appliesToDebugFor(
            TestMultiRestrictionHelper helper,
            ItemStack stack,
            @Nullable Slot slot,
            ScreenContext context
    ) {
        return helper.appliesToDebug(stack, slot, context);
    }

    private Result appendDebugFor(
            TestMultiRestrictionHelper helper,
            ItemStack stack,
            List<Component> tooltip,
            @Nullable Slot slot,
            ScreenContext context
    ) {
        return helper.appendDebugTooltip(stack, tooltip, slot, context);
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private record MultiScene(
            StubContainer container,
            Inventory playerInventory,
            ContainerScreen screen,
            ScreenContext context,
            Slot slotA,
            Slot slotB,
            Slot clearSlot,
            Slot untrackedSlot,
            Slot playerOverlapSlotA,
            ItemInfo infoA,
            ItemInfo infoB,
            ItemInfo clearInfo,
            ItemStack untrackedStack,
            ItemStack playerStack
    ) {}

    @FunctionalInterface
    private interface MessageHook {
        String format(
                @Nullable String state,
                @NotNull ItemInfo item,
                @NotNull List<RestrictionControl<?>> rules,
                int remainingClicks);
    }

    private static final class TestMultiRestrictionHelper extends MultiRestrictionHelper<String> {
        private final int safetyClicks;

        private @Nullable String stateValue = "active";
        private @Nullable Map<ItemInfo, List<RestrictionControl<?>>> restrictionsToCompute = Map.of();
        private @Nullable MessageHook messageHook;

        private TestMultiRestrictionHelper(String name, int safetyClicks) {
            super(name);
            this.safetyClicks = safetyClicks;
        }

        @Override
        protected int getClicksOverride() {
            return safetyClicks;
        }

        @Override
        protected String getMessagePrefix() {
            return "Blocked:";
        }

        @Override
        protected List<RestrictionControl<?>> getRestrictors() {
            return List.of(PRICE_RULE, VOLUME_RULE);
        }

        @Override
        protected Optional<String> makeState(@NotNull ContainerLoadedEvent event) {
            return Optional.ofNullable(stateValue);
        }

        @Override
        protected Map<ItemInfo, List<RestrictionControl<?>>> computeRestrictions(@NotNull String state) {
            return restrictionsToCompute;
        }

        @Override
        protected @NotNull String getMessage(
                @Nullable String state,
                @NotNull ItemInfo item,
                @NotNull List<RestrictionControl<?>> triggeredRestrictors,
                int remainingClicks
        ) {
            if (messageHook != null) {
                return messageHook.format(state, item, triggeredRestrictors, remainingClicks);
            }
            return super.getMessage(state, item, triggeredRestrictors, remainingClicks);
        }

        @Override
        public boolean isEnabled() {
            return true;
        }

        @Override
        public ScreenMatcher<BazaarScreenType> screenConstraints() {
            return BazaarScreenMatcher.of(BazaarScreenType.MAIN_PAGE);
        }
    }
}
