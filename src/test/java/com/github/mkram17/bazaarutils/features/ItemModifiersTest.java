package com.github.mkram17.bazaarutils.features;

import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.Result;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerActionEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.DoubleRestrictionControl;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.NumericRestrictBy;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.RestrictionControl;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.features.ItemModifiersRegistryFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.VisualItemFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.modifier.DebugTooltipFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.modifier.StubModifier;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.MultiRestrictionHelper;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OrdersPageLayout;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.components.CustomDataComponents;
import com.github.mkram17.bazaarutils.utils.minecraft.components.CustomSize;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerInteraction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.InteractionSource;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.DebuggableItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.LoreModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ModifyIndicator;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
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
import tech.thatgravyboat.skyblockapi.api.events.minecraft.ui.GatherItemTooltipComponentsEvent;
import tech.thatgravyboat.skyblockapi.api.events.screen.ItemDebugTooltipEvent;
import tech.thatgravyboat.skyblockapi.api.events.screen.ItemTooltipEvent;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("ItemModifiers")
class ItemModifiersTest {
    @Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @Order(2)
    @RegisterExtension
    final ProfileSessionFixture profileSession = ProfileSessionFixture.extension();

    @Order(3)
    @RegisterExtension
    final BazaarScreenFixture screenFixture = BazaarScreenFixture.extension();

    @Order(4)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    @RegisterExtension
    final VisualItemFixture visualItems = VisualItemFixture.extension();

    @RegisterExtension
    final ItemModifiersRegistryFixture registry = ItemModifiersRegistryFixture.extension();

    @RegisterExtension
    final DebugTooltipFixture debugTooltip = DebugTooltipFixture.extension();

    @RegisterExtension
    final PlayerChatFixture playerChat = PlayerChatFixture.extension();

    private Inventory playerInventory;

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void setUp() {
        playerInventory = StubContainer.stubPlayerInventory();
        LocalPlayer player = mock(LocalPlayer.class, Mockito.withSettings().stubOnly());
        when(player.getInventory()).thenReturn(playerInventory);
        profileSession.setLocalPlayer(player);
        eventBus.register(new ItemModifiers(List.of(), List.of()));
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Canonical stack and slot propagation")
    class CanonicalStackAndSlotPropagation {
        @Test
        @DisplayName("propagates canonical stack and exact slot for top-container and player slots on ContainerScreen")
        void resolvesContainerScreenTopAndPlayerSlots() {
            AtomicReference<ObservedCall> loreCall = new AtomicReference<>();
            AtomicReference<ObservedCall> debugCall = new AtomicReference<>();
            AtomicReference<ObservedCall> componentCall = new AtomicReference<>();
            var probe = new RecordingProbeModifier(loreCall, debugCall, componentCall);
            registry.setStaticModifiers(probe);

            ItemStack containerOriginal = ItemInfoFixtures.itemStack("Container Item");
            ItemStack containerVisual = ItemInfoFixtures.itemStack("Container Visual");
            visualItems.setVisualItem(containerOriginal, containerVisual);

            ItemStack playerOriginal = ItemInfoFixtures.itemStack("Player In Container");
            ItemStack playerVisual = ItemInfoFixtures.itemStack("Player Visual");
            playerInventory.setItem(0, playerOriginal);
            visualItems.setVisualItem(playerOriginal, playerVisual);

            StubContainer container = StubContainer.chest(3).put(11, containerOriginal);
            ContainerScreen containerScreen = container.asContainerScreen(playerInventory);
            screenFixture.setCurrentScreen(containerScreen, BazaarScreenType.MAIN_PAGE);

            assertPropagated(containerVisual, containerOriginal, container.slot(containerScreen, 11),
                    SlotZone.TOP_CONTAINER, probe, loreCall, debugCall, componentCall);
            assertPropagated(playerVisual, playerOriginal, container.playerSlot(containerScreen, 0),
                    SlotZone.PLAYER_HOTBAR, probe, loreCall, debugCall, componentCall);
        }

        @Test
        @DisplayName("propagates canonical stack on InventoryScreen and openless hotbar/main inventory")
        void resolvesInventoryScreenAndOpenlessPlayerSlots() {
            AtomicReference<ObservedCall> loreCall = new AtomicReference<>();
            AtomicReference<ObservedCall> debugCall = new AtomicReference<>();
            AtomicReference<ObservedCall> componentCall = new AtomicReference<>();
            var probe = new RecordingProbeModifier(loreCall, debugCall, componentCall);
            registry.setStaticModifiers(probe);

            ItemStack hotbarOriginal = ItemInfoFixtures.itemStack("Hotbar Item");
            ItemStack hotbarVisual = ItemInfoFixtures.itemStack("Hotbar Visual");
            playerInventory.setItem(0, hotbarOriginal);
            visualItems.setVisualItem(hotbarOriginal, hotbarVisual);

            InventoryScreen inventoryScreen = StubContainer.asInventoryScreen(playerInventory);
            screenFixture.setCurrentScreen(inventoryScreen, BazaarScreenType.MAIN_PAGE);
            assertPropagated(hotbarVisual, hotbarOriginal, StubContainer.inventorySlot(inventoryScreen, 0),
                    SlotZone.PLAYER_HOTBAR, probe, loreCall, debugCall, componentCall);

            ItemStack mainOriginal = ItemInfoFixtures.itemStack("Main Inv Item");
            ItemStack mainVisual = ItemInfoFixtures.itemStack("Main Inv Visual");
            playerInventory.setItem(12, mainOriginal);
            visualItems.setVisualItem(mainOriginal, mainVisual);
            screenFixture.clearCurrentScreen();

            assertPropagated(hotbarVisual, hotbarOriginal, null,
                    SlotZone.PLAYER_HOTBAR, probe, loreCall, debugCall, componentCall);
            assertPropagated(mainVisual, mainOriginal, null,
                    SlotZone.PLAYER_MAIN, probe, loreCall, debugCall, componentCall);
        }

        @Test
        @DisplayName("falls back to original stack, null slot, and PLAYER_MAIN for unknown stacks")
        void fallsBackToOriginalStackWhenUnknown() {
            AtomicReference<ObservedCall> loreCall = new AtomicReference<>();
            AtomicReference<ObservedCall> debugCall = new AtomicReference<>();
            AtomicReference<ObservedCall> componentCall = new AtomicReference<>();
            var probe = new RecordingProbeModifier(loreCall, debugCall, componentCall);
            registry.setStaticModifiers(probe);

            screenFixture.clearCurrentScreen();
            ItemStack unknown = ItemInfoFixtures.itemStack("Unknown");
            assertPropagated(unknown, unknown, null,
                    SlotZone.PLAYER_MAIN, probe, loreCall, debugCall, componentCall);
        }

        private void assertPropagated(
                ItemStack hovered,
                ItemStack expectedCanonical,
                @Nullable Slot expectedSlot,
                SlotZone expectedZone,
                RecordingProbeModifier probe,
                AtomicReference<ObservedCall> loreCall,
                AtomicReference<ObservedCall> debugCall,
                AtomicReference<ObservedCall> componentCall
        ) {
            probe.allowedZones = EnumSet.of(expectedZone);
            loreCall.set(null);
            debugCall.set(null);
            componentCall.set(null);

            eventBus.post(new ItemTooltipEvent(hovered, new ArrayList<>(List.of(Component.literal("Name")))));
            assertNotNull(loreCall.get(), "Expected modifyLore for zone " + expectedZone);
            assertSame(expectedCanonical, loreCall.get().stack());
            assertSame(expectedSlot, loreCall.get().slot());

            eventBus.post(new ItemDebugTooltipEvent(hovered, new ArrayList<>(List.of(Component.literal("Name")))));
            assertNotNull(debugCall.get(), "Expected appendDebugTooltip for zone " + expectedZone);
            assertSame(expectedCanonical, debugCall.get().stack());
            assertSame(expectedSlot, debugCall.get().slot());

            eventBus.post(new GatherItemTooltipComponentsEvent(hovered, new ArrayList<ClientTooltipComponent>()));
            assertNotNull(componentCall.get(), "Expected appendComponents for zone " + expectedZone);
            assertSame(expectedCanonical, componentCall.get().stack());
            assertSame(expectedSlot, componentCall.get().slot());
        }
    }

    @Nested
    @DisplayName("Single-pass debug tooltip deduplication")
    class SinglePassDebugTooltipDeduplication {
        @ParameterizedTest(name = "{0}")
        @MethodSource("debugMatrixCases")
        @DisplayName("evaluates appliesToDebug at most once across pipeline/modifier debug toggle combinations")
        void evaluatesAppliesToDebugAtMostOnce(DebugMatrixCase testCase) {
            AtomicInteger appliesToDebugCalls = new AtomicInteger();
            var debuggable = new CountingDebugModifier(appliesToDebugCalls, Priority.NORMAL);
            registry.setStaticModifiers(debuggable);
            registry.setPipelineDebugEnabled(testCase.pipelineDebug());
            debuggable.debugEnabled = testCase.modifierDebug();
            debugTooltip.setAltDown(testCase.altDown());

            ItemStack stack = ItemInfoFixtures.itemStack("Item");
            StubContainer container = StubContainer.chest(3).put(11, stack);
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);

            List<Component> tooltip = new ArrayList<>(List.of(Component.literal("Item")));
            eventBus.post(new ItemDebugTooltipEvent(stack, tooltip));

            assertEquals(testCase.expectedAppliesCalls(), appliesToDebugCalls.get());
            assertEquals(
                    testCase.expectPipelineHeader(),
                    tooltip.stream().anyMatch(component -> component.getString().startsWith("1 Item Modifier(s)")));
            assertEquals(
                    testCase.expectExpandedDetails(),
                    tooltip.stream().anyMatch(component -> component.getString().contains("CountingDebugModifier: priority=" + Priority.NORMAL)));
            assertEquals(
                    testCase.expectModifierLine(),
                    tooltip.stream().anyMatch(component -> component.getString().equals("debug-line")));
        }

        @Test
        @DisplayName("halts subsequent debuggable modifiers when an earlier one returns CONSUMED")
        void haltsOnConsumedDebugTooltip() {
            var first = new CountingDebugModifier(new AtomicInteger(), Priority.HIGH);
            first.debugEnabled = true;
            first.debugResult = Result.CONSUMED;
            var second = new CountingDebugModifier(new AtomicInteger(), Priority.LOW);
            second.debugEnabled = true;
            registry.setStaticModifiers(first, second);

            ItemStack stack = ItemInfoFixtures.itemStack("Item");
            StubContainer container = StubContainer.chest(3).put(11, stack);
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);

            List<Component> tooltip = new ArrayList<>(List.of(Component.literal("Item")));
            eventBus.post(new ItemDebugTooltipEvent(stack, tooltip));

            assertEquals(1, first.appendCalls.get());
            assertEquals(0, second.appendCalls.get());
        }

        static Stream<DebugMatrixCase> debugMatrixCases() {
            return Stream.of(
                    new DebugMatrixCase("both off -> 0 calls", false, false, false, 0, false, false, false),
                    new DebugMatrixCase("pipeline only -> 1 call, header only", true, false, false, 1, true, false, false),
                    new DebugMatrixCase("modifier only -> 1 call, debug line only", false, true, false, 1, false, false, true),
                    new DebugMatrixCase("both on with ALT -> 1 call, expanded header and debug line", true, true, true, 1, true, true, true));
        }

        record DebugMatrixCase(
                String label,
                boolean pipelineDebug,
                boolean modifierDebug,
                boolean altDown,
                int expectedAppliesCalls,
                boolean expectPipelineHeader,
                boolean expectExpandedDetails,
                boolean expectModifierLine
        ) {
            @Override
            public String toString() {
                return label;
            }
        }
    }

    @Nested
    @DisplayName("tryModify priority, DataMarker merging, idempotency, and onClick chaining")
    class TryModifyPriorityAndClickChaining {
        @Test
        @DisplayName("merges DataMarkers first-wins by ascending priority across static and dynamic modifiers")
        void mergesDataMarkersFirstWinsByPriority() {
            var high = StubModifier.builder()
                    .priority(Priority.HIGH)
                    .backgroundColor(0xFF00FF00)
                    .nameOverride(Component.literal("High Name"))
                    .build();
            var dynamicNormal = StubModifier.builder()
                    .priority(Priority.NORMAL)
                    .backgroundColor(0xFFFF0000)
                    .nameOverride(Component.literal("Normal Name"))
                    .patchComponents(customSizePatch("3"))
                    .build();
            var low = StubModifier.builder()
                    .priority(Priority.LOW)
                    .backgroundColor(0xFF0000FF)
                    .nameOverride(Component.literal("Low Name"))
                    .patchComponents(customSizePatch("9"))
                    .build();

            registry.setStaticModifiers(low, high).registerDynamic(dynamicNormal);

            ItemStack stack = ItemInfoFixtures.itemStack("Original");
            StubContainer container = StubContainer.chest(3).put(11, stack);
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            ScreenContext context = screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);

            ItemModifiers.tryModify(stack, SlotZone.TOP_CONTAINER, context, container.slot(screen, 11));

            var recorded = visualItems.replacement(stack).orElseThrow();
            assertNotSame(stack, recorded.visual());
            assertEquals(0xFF00FF00, recorded.builder().getBackgroundColor());
            assertEquals(Optional.of(CustomSize.literal("3")), customSizeOf(recorded));
        }

        @Test
        @DisplayName("keeps tryModify idempotent until ItemModifiers.clear removes original and visual")
        void tryModifyIsIdempotentUntilCleared() {
            var high = StubModifier.builder().priority(Priority.HIGH).backgroundColor(0xFF00FF00).build();
            var low = StubModifier.builder().priority(Priority.LOW).backgroundColor(0xFF0000FF).build();
            registry.setStaticModifiers(high);

            ItemStack stack = ItemInfoFixtures.itemStack("Original");
            StubContainer container = StubContainer.chest(3).put(11, stack);
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            ScreenContext context = screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);
            Slot slot = container.slot(screen, 11);

            ItemModifiers.tryModify(stack, SlotZone.TOP_CONTAINER, context, slot);
            var recorded = visualItems.replacement(stack).orElseThrow();

            registry.setStaticModifiers(low);
            ItemModifiers.tryModify(stack, SlotZone.TOP_CONTAINER, context, slot);
            assertSame(recorded.visual(), visualItems.visualOf(stack));

            ItemModifiers.clear(stack);
            assertNull(visualItems.visualOf(stack));
            assertTrue(ItemModifiers.MODIFIED_ITEMS.isEmpty());
        }

        @Test
        @DisplayName("chains click handlers by priority across static and dynamic modifiers and stops on CONSUMED")
        void chainsClickHandlersByPriorityAndStopsOnConsumed() {
            List<String> clickOrder = new ArrayList<>();
            var high = StubModifier.builder()
                    .priority(Priority.HIGH)
                    .backgroundColor(0xFF00FF00)
                    .onClick(event -> {
                        clickOrder.add("high:" + event.getAction().buttonNum());
                        return Result.HANDLED;
                    })
                    .build();
            var dynamicNormal = StubModifier.builder()
                    .priority(Priority.NORMAL)
                    .onClick(event -> {
                        clickOrder.add("normal:" + event.getAction().buttonNum());
                        return Result.CONSUMED;
                    })
                    .build();
            var low = StubModifier.builder()
                    .priority(Priority.LOW)
                    .onClick(event -> {
                        clickOrder.add("low:" + event.getAction().buttonNum());
                        return Result.HANDLED;
                    })
                    .build();

            registry.setStaticModifiers(low, high).registerDynamic(dynamicNormal);

            ItemStack stack = ItemInfoFixtures.itemStack("Original");
            StubContainer container = StubContainer.chest(3).put(11, stack);
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            ScreenContext context = screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);
            Slot slot = container.slot(screen, 11);

            ItemModifiers.tryModify(stack, SlotZone.TOP_CONTAINER, context, slot);
            ContainerActionEvent.Pre pre = container.preClick(screen, context, slot);
            eventBus.post(pre);

            assertTrue(pre.isCancelled());
            assertEquals(List.of("high:0", "normal:0"), clickOrder);
        }

        @Test
        @DisplayName("leaves ContainerActionEvent.Pre uncanceled when all matching modifiers return UNMODIFIED")
        void clickHandlerLeavesUncanceledWhenNoModifierActs() {
            var passive = StubModifier.builder()
                    .priority(Priority.NORMAL)
                    .backgroundColor(0xFF112233)
                    .onClick(event -> Result.UNMODIFIED)
                    .build();
            registry.setStaticModifiers(passive);

            ItemStack stack = ItemInfoFixtures.itemStack("Passive");
            StubContainer container = StubContainer.chest(3).put(11, stack);
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            ScreenContext context = screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);

            Slot slot = container.slot(screen, 11);
            ItemModifiers.tryModify(stack, SlotZone.TOP_CONTAINER, context, slot);
            ContainerActionEvent.Pre pre = container.preClick(screen, context, slot);
            eventBus.post(pre);
            assertFalse(pre.isCancelled());
        }
    }

    @Nested
    @DisplayName("Tooltip propagation and ModifyIndicator deduplication")
    class TooltipPropagationAndModifyIndicator {
        @Test
        @DisplayName("stops on CONSUMED and applies ModifyIndicator placement once across multiple modifiers")
        void stopsOnConsumedAndDeduplicatesModifyIndicator() {
            debugTooltip.setModifyIndicator(ModifyIndicator.LORE);
            var first = StubModifier.builder()
                    .priority(Priority.HIGH)
                    .modifyLore(lore -> {
                        lore.add(Component.literal("first"));
                        return Result.HANDLED;
                    })
                    .build();
            var second = StubModifier.builder()
                    .priority(Priority.NORMAL)
                    .modifyLore(lore -> {
                        lore.add(Component.literal("second"));
                        return Result.CONSUMED;
                    })
                    .build();
            var third = StubModifier.builder()
                    .priority(Priority.LOW)
                    .modifyLore(lore -> {
                        lore.add(Component.literal("third"));
                        return Result.HANDLED;
                    })
                    .build();
            registry.setStaticModifiers(first, second, third);

            ItemStack stack = ItemInfoFixtures.itemStack("Item");
            StubContainer container = StubContainer.chest(3).put(11, stack);
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);

            List<Component> lines = new ArrayList<>(List.of(Component.literal("Item")));
            eventBus.post(new ItemTooltipEvent(stack, lines));

            List<String> text = lines.stream().map(Component::getString).toList();
            assertTrue(text.contains("first"));
            assertTrue(text.contains("second"));
            assertFalse(text.contains("third"));
            assertEquals(1, text.stream().filter(line -> line.equals(ModifyIndicator.INDICATOR_LABEL_LINE.getString())).count());
        }

        @Test
        @DisplayName("stops GatherItemTooltipComponentsEvent on CONSUMED")
        void stopsGatherComponentsOnConsumed() {
            AtomicInteger secondCalls = new AtomicInteger();
            var first = StubModifier.builder()
                    .priority(Priority.HIGH)
                    .appendComponents(components -> Result.CONSUMED)
                    .build();
            var second = StubModifier.builder()
                    .priority(Priority.LOW)
                    .appendComponents(components -> {
                        secondCalls.incrementAndGet();
                        return Result.HANDLED;
                    })
                    .build();
            registry.setStaticModifiers(first, second);

            ItemStack stack = ItemInfoFixtures.itemStack("Item");
            StubContainer container = StubContainer.chest(3).put(11, stack);
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);

            eventBus.post(new GatherItemTooltipComponentsEvent(stack, new ArrayList<>()));
            assertEquals(0, secondCalls.get());
        }
    }

    @Nested
    @DisplayName("Click pipeline dispatch, remapping, and burst/source filtering")
    class ClickPipelineDispatchAndRemapping {
        @Test
        @DisplayName("propagates HANDLED action remap to subsequent modifiers without cancelling")
        void propagatesHandledActionRemapWithoutCancelling() {
            ItemStack stack = ItemInfoFixtures.itemStack("Order");
            StubContainer container = StubContainer.chest(3).put(5, stack);
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            ScreenContext context = screenFixture.setCurrentScreen(screen, BazaarScreenType.ORDERS_PAGE);
            Slot slot = container.slot(screen, 5);

            AtomicReference<ContainerAction> seenBySecond = new AtomicReference<>();
            AbstractItemModifier remapper = StubModifier.builder()
                    .priority(Priority.NORMAL)
                    .onClick(event -> {
                        event.remap(ContainerAction.SHIFT_LEFT);
                        return Result.HANDLED;
                    })
                    .build();
            AbstractItemModifier observer = StubModifier.builder()
                    .priority(Priority.NORMAL)
                    .onClick(event -> {
                        seenBySecond.set(event.getAction());
                        return Result.UNMODIFIED;
                    })
                    .build();

            ContainerActionEvent.Pre remapEvent = container.preClick(screen, context, slot);
            ItemModifiers.dispatchClick(remapEvent, List.of(remapper, observer));

            assertFalse(remapEvent.isCancelled());
            assertEquals(ContainerAction.SHIFT_LEFT, seenBySecond.get());
            assertEquals(ContainerAction.SHIFT_LEFT, remapEvent.getAction());
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("haltingClickCases")
        @DisplayName("cancels event and skips trailing modifiers on CONSUMED, CANCELLED, or explicit event.cancel()")
        void haltsOnConsumedCancelledOrExplicitCancel(HaltingClickCase testCase) {
            ItemStack stack = ItemInfoFixtures.itemStack("Order");
            StubContainer container = StubContainer.chest(3).put(5, stack);
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            ScreenContext context = screenFixture.setCurrentScreen(screen, BazaarScreenType.ORDERS_PAGE);
            Slot slot = container.slot(screen, 5);

            AtomicInteger trailingCalls = new AtomicInteger();
            AbstractItemModifier halter = StubModifier.builder()
                    .priority(Priority.HIGH)
                    .onClick(event -> {
                        if (testCase.cancelEvent()) {
                            event.cancel();
                        }

                        return testCase.result();
                    })
                    .build();
            AbstractItemModifier trailing = StubModifier.builder()
                    .priority(Priority.LOW)
                    .onClick(event -> {
                        trailingCalls.incrementAndGet();
                        return Result.UNMODIFIED;
                    })
                    .build();

            ContainerActionEvent.Pre event = container.preClick(screen, context, slot);
            ItemModifiers.dispatchClick(event, List.of(halter, trailing));

            assertTrue(event.isCancelled());
            assertEquals(0, trailingCalls.get());
        }

        @Test
        @DisplayName("refreshes slot, zone, and canonical stack for subsequent modifiers after remapSlot")
        void remapSlotRefreshesTargetSlotZoneAndStack() {
            ItemStack topItem = ItemInfoFixtures.itemStack("Top");
            ItemStack hotbarItem = ItemInfoFixtures.itemStack("Hotbar");
            playerInventory.setItem(0, hotbarItem);
            StubContainer container = StubContainer.chest(3).put(0, topItem);
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            ScreenContext context = screenFixture.setCurrentScreen(screen, BazaarScreenType.ORDERS_PAGE);
            Slot topSlot = container.slot(screen, 0);
            Slot hotbarSlot = container.playerSlot(screen, 0);

            AtomicReference<Slot> seenSlot = new AtomicReference<>();
            AtomicReference<SlotZone> seenZone = new AtomicReference<>();
            AtomicReference<ItemStack> seenStack = new AtomicReference<>();
            AbstractItemModifier remapToHotbar = StubModifier.builder()
                    .priority(Priority.HIGH)
                    .onClick(event -> {
                        event.remapSlot(hotbarSlot.index);
                        return Result.HANDLED;
                    })
                    .build();
            AbstractItemModifier observer = StubModifier.builder()
                    .priority(Priority.NORMAL)
                    .onApply(seenStack::set)
                    .onClick(event -> {
                        seenSlot.set(event.getSlot());
                        seenZone.set(event.getZone());

                        return Result.UNMODIFIED;
                    })
                    .build();

            ContainerActionEvent.Pre remapEvent = container.preClick(screen, context, topSlot);
            ItemModifiers.dispatchClick(remapEvent, List.of(remapToHotbar, observer));

            assertSame(hotbarSlot, seenSlot.get());
            assertEquals(SlotZone.PLAYER_HOTBAR, seenZone.get());
            assertSame(hotbarItem, seenStack.get());
        }

        @Test
        @DisplayName("stops click dispatch immediately when a modifier remaps slot to OUTSIDE")
        void remapSlotToOutsideStopsDispatchImmediately() {
            ItemStack topItem = ItemInfoFixtures.itemStack("Top");
            StubContainer container = StubContainer.chest(3).put(0, topItem);
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            ScreenContext context = screenFixture.setCurrentScreen(screen, BazaarScreenType.ORDERS_PAGE);
            Slot topSlot = container.slot(screen, 0);

            AtomicInteger afterOutside = new AtomicInteger();
            AbstractItemModifier remapOutside = StubModifier.builder()
                    .priority(Priority.HIGH)
                    .onClick(event -> {
                        event.remapSlot(AbstractContainerMenu.SLOT_CLICKED_OUTSIDE);
                        return Result.HANDLED;
                    })
                    .build();
            AbstractItemModifier trailing = StubModifier.builder()
                    .priority(Priority.NORMAL)
                    .onClick(event -> {
                        afterOutside.incrementAndGet();
                        return Result.UNMODIFIED;
                    })
                    .build();

            ContainerActionEvent.Pre outsideEvent = container.preClick(screen, context, topSlot);
            ItemModifiers.dispatchClick(outsideEvent, List.of(remapOutside, trailing));

            assertEquals(0, afterOutside.get());
            assertEquals(SlotZone.OUTSIDE, outsideEvent.getZone());
        }

        @ParameterizedTest(name = "source={0}")
        @EnumSource(value = InteractionSource.class, names = {"PROGRAMMATIC", "EXTERNAL"})
        @DisplayName("skips non-USER interaction sources and shift-double-click bursts")
        void skipsNonUserSourcesAndDoubleClickBursts(InteractionSource source) {
            ItemStack stack = ItemInfoFixtures.itemStack("Item");
            StubContainer container = StubContainer.chest(3).put(5, stack);
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            ScreenContext context = screenFixture.setCurrentScreen(screen, BazaarScreenType.ORDERS_PAGE);
            Slot slot = container.slot(screen, 5);

            AtomicInteger calls = new AtomicInteger();
            AbstractItemModifier modifier = StubModifier.builder()
                    .priority(Priority.NORMAL)
                    .onClick(event -> {
                        calls.incrementAndGet();
                        return Result.CONSUMED;
                    })
                    .build();

            ContainerActionEvent.Pre nonUser = new ContainerActionEvent.Pre(
                    screen, context, ContainerInteraction.of(slot, slot.index, ContainerAction.LEFT, source, false));
            ItemModifiers.dispatchClick(nonUser, List.of(modifier));
            assertEquals(0, calls.get());
            assertFalse(nonUser.isCancelled());

            ContainerActionEvent.Pre burst = container.action(slot).screen(screen).context(context).click(ContainerAction.LEFT).doubleClickBurst().pre();
            ItemModifiers.dispatchClick(burst, List.of(modifier));
            assertEquals(0, calls.get());
            assertFalse(burst.isCancelled());
        }

        @Test
        @DisplayName("runs higher-priority consuming modifier before Priority.LOW restrictions through real ItemModifiers dispatch")
        void higherPriorityConsumerProtectsRestrictionSafetyClicks() {
            ItemStack orderStack = ItemInfoFixtures.itemStack("SELL Mithril");
            StubContainer container = StubContainer.chest(4).put(11, orderStack);
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            ScreenContext context = screenFixture.setCurrentScreen(screen, BazaarScreenType.ORDERS_PAGE);
            Slot orderSlot = container.slot(screen, 11);

            MultiRestrictionHelper<ItemInfo> restriction = eventBus.register(new MultiRestrictionHelper<>("Test coop restriction") {
                @Override protected int getClicksOverride() { return 3; }

                @Override protected String getMessagePrefix() { return "Protected:"; }

                @Override protected List<RestrictionControl<?>> getRestrictors() { return List.of(); }

                @Override protected boolean isActionGated(@NotNull ContainerAction action) {
                    return OrdersPageLayout.ORDER_GRID.acceptsAction(action);
                }

                @Override protected Optional<ItemInfo> makeState(ContainerLoadedEvent event) {
                    return Optional.of(new ItemInfo(11, orderStack));
                }

                @Override protected Map<ItemInfo, List<RestrictionControl<?>>> computeRestrictions(@NotNull ItemInfo state) {
                    return Map.of(state, List.of(new DoubleRestrictionControl(NumericRestrictBy.PRICE, 100)));
                }

                @Override public boolean isEnabled() { return true; }

                @Override public ScreenMatcher<BazaarScreenType> screenConstraints() {
                    return BazaarScreenMatcher.of(BazaarScreenType.ORDERS_PAGE);
                }
            });
            AbstractItemModifier priceChartLike = StubModifier.builder()
                    .priority(Priority.NORMAL)
                    .onClick(clickEvent -> Result.CONSUMED)
                    .build();
            registry.setStaticModifiers(restriction, priceChartLike);

            eventBus.post(container.loadedEvent(screen, BazaarScreenType.ORDERS_PAGE, "Bazaar Orders"));
            assertEquals(Priority.LOW, restriction.getPriority());

            ContainerActionEvent.Pre event = container.action(orderSlot).screen(screen).context(context).click(ContainerAction.SHIFT_LEFT).pre();
            eventBus.post(event);

            assertTrue(event.isCancelled());
            assertEquals(0, restriction.getClicks(11));
        }

        static Stream<HaltingClickCase> haltingClickCases() {
            return Stream.of(
                    new HaltingClickCase("Result.CONSUMED", Result.CONSUMED, false),
                    new HaltingClickCase("Result.CANCELLED", Result.CANCELLED, false),
                    new HaltingClickCase("event.cancel() with HANDLED", Result.HANDLED, true));
        }

        record HaltingClickCase(String label, Result result, boolean cancelEvent) {
            @Override
            public String toString() {
                return label;
            }
        }
    }

    @Nested
    @DisplayName("Direct modifier refresh")
    class DirectModifierRefresh {
        @Test
        @DisplayName("re-stamps only affected slots on refresh(modifier), clears unmatched slots, no-ops without screen, and refreshes all")
        void refreshesAffectedSlotsClearsUnmatchedAndSupportsRefreshAll() {
            AtomicInteger color = new AtomicInteger(0xFF123456);
            AtomicBoolean matchTarget = new AtomicBoolean(true);
            AtomicInteger colorCalls = new AtomicInteger();
            AbstractItemModifier tracked = new AbstractItemModifier() {
                @Override public boolean isEnabled() { return true; }

                @Override public ScreenMatcher<BazaarScreenType> screenConstraints() { return BazaarScreenMatcher.any(); }

                @Override public boolean appliesTo(@NotNull ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) {
                    return slot != null && slot.getContainerSlot() == 11 && matchTarget.get();
                }

                @Override public @NotNull OptionalInt backgroundColor(@NotNull ItemStack stack, @Nullable Slot slot) {
                    colorCalls.incrementAndGet();
                    return OptionalInt.of(color.get());
                }
            };
            registry.setStaticModifiers(tracked);

            ItemStack targetStack = ItemInfoFixtures.itemStack("Target");
            ItemStack untouchedStack = ItemInfoFixtures.itemStack("Untouched");
            StubContainer container = StubContainer.chest(3).put(11, targetStack).put(12, untouchedStack);
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);

            eventBus.post(container.loadedEvent(screen, BazaarScreenType.MAIN_PAGE, "Bazaar ➜ Test"));
            assertEquals(1, colorCalls.get());
            assertEquals(0xFF123456, visualItems.replacement(targetStack).orElseThrow().builder().getBackgroundColor());
            assertTrue(visualItems.replacement(untouchedStack).isEmpty());

            // Refresh re-stamps only the matching slot.
            color.set(0xFF654321);
            ItemModifiers.refresh(tracked);
            assertEquals(2, colorCalls.get());
            assertEquals(0xFF654321, visualItems.replacement(targetStack).orElseThrow().builder().getBackgroundColor());
            assertTrue(visualItems.replacement(untouchedStack).isEmpty());

            // Previously applied slot is cleared when appliesTo flips to false.
            matchTarget.set(false);
            ItemModifiers.refresh(tracked);
            assertTrue(visualItems.replacement(targetStack).isEmpty());
            assertEquals(2, colorCalls.get());

            // refreshAll re-evaluates all occupied slots.
            matchTarget.set(true);
            color.set(0xFFABCDEF);
            ItemModifiers.refreshAll();
            assertEquals(3, colorCalls.get());
            assertEquals(0xFFABCDEF, visualItems.replacement(targetStack).orElseThrow().builder().getBackgroundColor());

            // Without an open screen, refresh is a safe no-op.
            screenFixture.clearCurrentScreen();
            color.set(0xFF000000);
            ItemModifiers.refresh(tracked);
            ItemModifiers.refreshAll();
            assertEquals(3, colorCalls.get());
        }

        @Test
        @DisplayName("stamps newly matching slots, preserves co-modifiers and untouched slots, honors zones/enabled, and no-ops on non-container screen")
        void handlesNewMatchesCoModifiersZonesDisabledAndNonContainerScreen() {
            AtomicBoolean trackedEnabled = new AtomicBoolean(true);
            AtomicBoolean matchSlot12 = new AtomicBoolean(false);
            AbstractItemModifier tracked = new AbstractItemModifier() {
                @Override public boolean isEnabled() { return trackedEnabled.get(); }

                @Override public int getPriority() { return Priority.HIGH; }

                @Override public Collection<SlotZone> getSlotZones() { return EnumSet.of(SlotZone.TOP_CONTAINER); }

                @Override public ScreenMatcher<BazaarScreenType> screenConstraints() { return BazaarScreenMatcher.any(); }

                @Override public boolean appliesTo(@NotNull ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) {
                    return slot != null && (slot.getContainerSlot() == 11 || (matchSlot12.get() && slot.getContainerSlot() == 12));
                }

                @Override public @NotNull OptionalInt backgroundColor(@NotNull ItemStack stack, @Nullable Slot slot) {
                    return OptionalInt.of(0xFF111111);
                }
            };
            AbstractItemModifier coModifier = StubModifier.builder()
                    .priority(Priority.LOW)
                    .slotZones(EnumSet.of(SlotZone.TOP_CONTAINER))
                    .patchComponents(customSizePatch("co"))
                    .build();
            AbstractItemModifier otherSlotOnly = StubModifier.builder()
                    .priority(Priority.NORMAL)
                    .slotZones(EnumSet.of(SlotZone.TOP_CONTAINER))
                    .backgroundColor(0xFF222222)
                    .build();
            registry.setStaticModifiers(tracked, coModifier);

            ItemStack slot11 = ItemInfoFixtures.itemStack("Slot11");
            ItemStack slot12 = ItemInfoFixtures.itemStack("Slot12");
            ItemStack hotbar = ItemInfoFixtures.itemStack("Hotbar");
            playerInventory.setItem(0, hotbar);
            StubContainer container = StubContainer.chest(3).put(11, slot11).put(12, slot12);
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            ScreenContext context = screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);

            eventBus.post(container.loadedEvent(screen, BazaarScreenType.MAIN_PAGE, "Bazaar ➜ Test"));
            assertEquals(0xFF111111, visualItems.replacement(slot11).orElseThrow().builder().getBackgroundColor());
            assertEquals(Optional.of(CustomSize.literal("co")), customSizeOf(visualItems.replacement(slot11).orElseThrow()));
            assertTrue(visualItems.replacement(hotbar).isEmpty());

            // Newly matching slot 12 is stamped on refresh(tracked) while hotbar stays ignored by zone filter.
            matchSlot12.set(true);
            ItemModifiers.refresh(tracked);
            assertEquals(0xFF111111, visualItems.replacement(slot12).orElseThrow().builder().getBackgroundColor());
            assertTrue(visualItems.replacement(hotbar).isEmpty());

            // Untouched slot belonging only to another modifier stays intact when tracked refreshes.
            matchSlot12.set(false);
            ItemModifiers.clear(slot12);
            registry.setStaticModifiers(tracked, coModifier, otherSlotOnly);
            ItemModifiers.tryModify(slot12, SlotZone.TOP_CONTAINER, context, container.slot(screen, 12));
            ItemStack untouchedVisual = visualItems.visualOf(slot12);
            int bgBefore = visualItems.replacement(slot12).orElseThrow().builder().getBackgroundColor();
            assertEquals(0xFF222222, bgBefore);
            ItemModifiers.refresh(tracked);
            assertSame(untouchedVisual, visualItems.visualOf(slot12));
            assertEquals(bgBefore, visualItems.replacement(slot12).orElseThrow().builder().getBackgroundColor());

            // Disabling tracked clears its background while co-modifier survives on slot 11.
            trackedEnabled.set(false);
            ItemModifiers.refresh(tracked);
            var afterDisable = visualItems.replacement(slot11).orElseThrow();
            assertEquals(0xFF222222, afterDisable.builder().getBackgroundColor());
            assertEquals(Optional.of(CustomSize.literal("co")), customSizeOf(afterDisable));

            // Non-container screen is a safe no-op.
            screenFixture.setCurrentScreen(mock(Screen.class, Mockito.withSettings().stubOnly()), BazaarScreenType.MAIN_PAGE);
            assertDoesNotThrow(() -> ItemModifiers.refresh(tracked));
        }
    }

    @Nested
    @DisplayName("ContainerLoadedEvent reapply")
    class ContainerLoadedReapply {
        @Test
        @DisplayName("clears stale visuals and reapplies non-empty container and player slots")
        void clearsStaleVisualsAndReappliesNonEmptySlots() {
            var containerMod = StubModifier.builder()
                    .priority(Priority.NORMAL)
                    .slotZones(EnumSet.of(SlotZone.TOP_CONTAINER))
                    .backgroundColor(0xFF00AA00)
                    .build();
            var playerMod = StubModifier.builder()
                    .priority(Priority.NORMAL)
                    .slotZones(EnumSet.of(SlotZone.PLAYER_HOTBAR))
                    .backgroundColor(0xFF0000AA)
                    .build();
            registry.setStaticModifiers(containerMod, playerMod);

            ItemStack containerStack = ItemInfoFixtures.itemStack("Container");
            ItemStack playerStack = ItemInfoFixtures.itemStack("Player");
            ItemStack staleVisual = ItemInfoFixtures.itemStack("Stale");
            visualItems.setVisualItem(containerStack, staleVisual);
            ItemModifiers.MODIFIED_ITEMS.put(staleVisual, List.of(containerMod));

            playerInventory.setItem(2, playerStack);
            StubContainer container = StubContainer.chest(3).put(10, containerStack);
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);

            eventBus.post(container.loadedEvent(screen, BazaarScreenType.MAIN_PAGE, "Bazaar ➜ Test"));

            assertEquals(0xFF00AA00, visualItems.replacement(containerStack).orElseThrow().builder().getBackgroundColor());
            assertEquals(0xFF0000AA, visualItems.replacement(playerStack).orElseThrow().builder().getBackgroundColor());
        }
    }

    @Nested
    @DisplayName("Registry activation and priority ordering")
    class RegistryActivation {
        @Test
        @DisplayName("modifiers() returns priority-sorted list and onModuleInit() publishes active instance")
        void sortsModifiersAndActivatesOnModuleInit() {
            var low = StubModifier.builder().priority(Priority.LOW).backgroundColor(0xFF000011).build();
            var high = StubModifier.builder().priority(Priority.HIGH).backgroundColor(0xFF000022).build();
            var normal = StubModifier.builder().priority(Priority.NORMAL).backgroundColor(0xFF000033).build();

            ItemModifiers module = new ItemModifiers(List.of(low, high, normal), List.of());
            assertEquals(List.of(high, normal, low), module.modifiers());

            module.onModuleInit();

            ItemStack stack = ItemInfoFixtures.itemStack("Activated");
            StubContainer container = StubContainer.chest(3).put(10, stack);
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            ScreenContext context = screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);
            ItemModifiers.tryModify(stack, SlotZone.TOP_CONTAINER, context, container.slot(screen, 10));
            assertEquals(0xFF000022, visualItems.replacement(stack).orElseThrow().builder().getBackgroundColor());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static DataComponentPatch customSizePatch(String value) {
        return DataComponentPatch.builder().set(CustomDataComponents.CUSTOM_SIZE, CustomSize.literal(value)).build();
    }

    private static Optional<?> customSizeOf(VisualItemFixture.RecordedReplacement replacement) {
        return replacement.componentPatch().entrySet().stream()
                .filter(entry -> entry.getKey() == CustomDataComponents.CUSTOM_SIZE)
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(Optional.empty());
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private record ObservedCall(
            @NotNull ItemStack stack,
            @Nullable Slot slot,
            @Nullable ScreenContext context
    ) {}

    private static final class RecordingProbeModifier implements LoreModifier, DebuggableItemModifier {
        private final AtomicReference<ObservedCall> loreCall;
        private final AtomicReference<ObservedCall> debugCall;
        private final AtomicReference<ObservedCall> componentCall;

        private EnumSet<SlotZone> allowedZones = SlotZone.SLOTS;

        private RecordingProbeModifier(
                AtomicReference<ObservedCall> loreCall,
                AtomicReference<ObservedCall> debugCall,
                AtomicReference<ObservedCall> componentCall
        ) {
            this.loreCall = loreCall;
            this.debugCall = debugCall;
            this.componentCall = componentCall;
        }

        @Override public boolean isEnabled() { return true; }

        @Override public boolean isDebugEnabled() { return true; }

        @Override public ScreenMatcher<BazaarScreenType> screenConstraints() { return BazaarScreenMatcher.any(); }

        @Override public boolean appliesToScreen(@Nullable ScreenContext context) { return true; }

        @Override public Collection<SlotZone> getSlotZones() { return allowedZones; }

        @Override public boolean appliesTo(@NotNull ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) { return true; }

        @Override
        public @NotNull Result modifyLore(@NotNull ItemStack stack, @NotNull List<Component> lore, @Nullable Result previous, @Nullable Slot slot, @Nullable ScreenContext context) {
            loreCall.set(new ObservedCall(stack, slot, context));
            return Result.HANDLED;
        }

        @Override
        public Result appendDebugTooltip(@NotNull ItemStack stack, @NotNull List<Component> tooltip, @Nullable Slot slot, @Nullable ScreenContext context) {
            debugCall.set(new ObservedCall(stack, slot, context));
            return Result.HANDLED;
        }

        @Override
        public @NotNull Result appendComponents(@NotNull ItemStack stack, @NotNull List<ClientTooltipComponent> components, @Nullable Slot slot, @Nullable ScreenContext context) {
            componentCall.set(new ObservedCall(stack, slot, context));
            return Result.HANDLED;
        }
    }

    private static final class CountingDebugModifier implements DebuggableItemModifier {
        private final AtomicInteger appliesToDebugCalls;
        private final AtomicInteger appendCalls = new AtomicInteger();
        private final int priority;

        private boolean debugEnabled;
        private Result debugResult = Result.HANDLED;

        private CountingDebugModifier(AtomicInteger appliesToDebugCalls, int priority) {
            this.appliesToDebugCalls = appliesToDebugCalls;
            this.priority = priority;
        }

        @Override public boolean isEnabled() { return true; }

        @Override public int getPriority() { return priority; }

        @Override public boolean isDebugEnabled() { return debugEnabled; }

        @Override public ScreenMatcher<BazaarScreenType> screenConstraints() { return BazaarScreenMatcher.any(); }

        @Override public boolean appliesToScreen(@Nullable ScreenContext context) { return true; }

        @Override public boolean appliesTo(@NotNull ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) { return true; }

        @Override
        public boolean appliesToDebug(@NotNull ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) {
            appliesToDebugCalls.incrementAndGet();
            return true;
        }

        @Override
        public Result appendDebugTooltip(@NotNull ItemStack stack, @NotNull List<Component> tooltip, @Nullable Slot slot, @Nullable ScreenContext context) {
            appendCalls.incrementAndGet();
            tooltip.add(Component.literal("debug-line"));

            return debugResult;
        }
    }
}
