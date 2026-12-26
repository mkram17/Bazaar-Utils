package com.github.mkram17.bazaarutils.features;

import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.features.ItemModifiersRegistryFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.components.CustomDataComponentsFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.VisualItemFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.modifier.DebugTooltipFixture;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.Result;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.components.CustomDataComponents;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.DebuggableItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.LoreModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ModifyIndicator;
import kotlin.Unit;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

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
    final CustomDataComponentsFixture customDataComponents = CustomDataComponentsFixture.extension();

    @RegisterExtension
    final DebugTooltipFixture debugTooltip = DebugTooltipFixture.extension();

    private Inventory playerInventory;

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void setUp() {
        playerInventory = StubContainer.stubPlayerInventory();
        LocalPlayer player = mock(LocalPlayer.class, Mockito.withSettings().stubOnly());
        when(player.getInventory()).thenReturn(playerInventory);
        profileSession.setLocalPlayer(player);
        eventBus.register(new ItemModifiers());
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Canonical stack and slot propagation")
    class CanonicalStackAndSlotPropagation {
        @Test
        @DisplayName("propagates canonical stack, exact slot, and ModifierSource across all three tooltip events")
        void resolvesCanonicalStackSlotAndSourceAcrossAllTooltipEvents() {
            AtomicReference<ObservedCall> loreCall = new AtomicReference<>();
            AtomicReference<ObservedCall> debugCall = new AtomicReference<>();
            AtomicReference<ObservedCall> componentCall = new AtomicReference<>();

            var probe = new RecordingProbeModifier(loreCall, debugCall, componentCall);
            registry.setStaticModifiers(probe);

            // 1. ContainerScreen container slot hovered via visual replacement.
            ItemStack containerOriginal = ItemInfoFixtures.itemStack("Container Item");
            ItemStack containerVisual = ItemInfoFixtures.itemStack("Container Visual");
            visualItems.setVisualItem(containerOriginal, containerVisual);

            ItemStack playerInContainerOriginal = ItemInfoFixtures.itemStack("Player In Container");
            ItemStack playerInContainerVisual = ItemInfoFixtures.itemStack("Player Visual");
            playerInventory.setItem(0, playerInContainerOriginal);
            visualItems.setVisualItem(playerInContainerOriginal, playerInContainerVisual);

            StubContainer container = StubContainer.chest(3).put(11, containerOriginal);
            ContainerScreen containerScreen = container.asContainerScreen(playerInventory);
            screenFixture.setCurrentScreen(containerScreen, BazaarScreenType.MAIN_PAGE);

            assertPropagated(containerVisual, containerOriginal, container.slot(containerScreen, 11),
                    AbstractItemModifier.ModifierSource.CONTAINER, probe, loreCall, debugCall, componentCall);

            // 2. ContainerScreen player slot (index 0 is still PLAYER_INVENTORY while container is open).
            assertPropagated(playerInContainerVisual, playerInContainerOriginal, container.playerSlot(containerScreen, 0),
                    AbstractItemModifier.ModifierSource.PLAYER_INVENTORY, probe, loreCall, debugCall, componentCall);

            // 3. InventoryScreen player slot hovered via visual replacement.
            InventoryScreen inventoryScreen = StubContainer.asInventoryScreen(playerInventory);
            screenFixture.setCurrentScreen(inventoryScreen, BazaarScreenType.MAIN_PAGE);
            assertPropagated(playerInContainerVisual, playerInContainerOriginal, StubContainer.inventorySlot(inventoryScreen, 0),
                    AbstractItemModifier.ModifierSource.PLAYER_INVENTORY, probe, loreCall, debugCall, componentCall);

            // 4. No open screen: hotbar slot 0 -> HOTBAR, main inventory slot 12 -> PLAYER_INVENTORY (slot == null).
            ItemStack mainInvOriginal = ItemInfoFixtures.itemStack("Main Inv Item");
            ItemStack mainInvVisual = ItemInfoFixtures.itemStack("Main Inv Visual");
            playerInventory.setItem(12, mainInvOriginal);
            visualItems.setVisualItem(mainInvOriginal, mainInvVisual);
            screenFixture.clearCurrentScreen();

            assertPropagated(playerInContainerVisual, playerInContainerOriginal, null,
                    AbstractItemModifier.ModifierSource.HOTBAR, probe, loreCall, debugCall, componentCall);
            assertPropagated(mainInvVisual, mainInvOriginal, null,
                    AbstractItemModifier.ModifierSource.PLAYER_INVENTORY, probe, loreCall, debugCall, componentCall);

            // 5. Unknown stack not in any slot -> original stack, null slot, PLAYER_INVENTORY.
            ItemStack unknown = ItemInfoFixtures.itemStack("Unknown");
            assertPropagated(unknown, unknown, null,
                    AbstractItemModifier.ModifierSource.PLAYER_INVENTORY, probe, loreCall, debugCall, componentCall);
        }

        private void assertPropagated(
                ItemStack hovered,
                ItemStack expectedCanonical,
                @Nullable Slot expectedSlot,
                AbstractItemModifier.ModifierSource expectedSource,
                RecordingProbeModifier probe,
                AtomicReference<ObservedCall> loreCall,
                AtomicReference<ObservedCall> debugCall,
                AtomicReference<ObservedCall> componentCall
        ) {
            probe.allowedSources = EnumSet.of(expectedSource);
            loreCall.set(null);
            debugCall.set(null);
            componentCall.set(null);

            eventBus.post(new ItemTooltipEvent(hovered, new ArrayList<>(List.of(Component.literal("Name")))));
            assertNotNull(loreCall.get(), "Expected modifyLore for source " + expectedSource);
            assertSame(expectedCanonical, loreCall.get().stack());
            assertSame(expectedSlot, loreCall.get().slot());

            eventBus.post(new ItemDebugTooltipEvent(hovered, new ArrayList<>(List.of(Component.literal("Name")))));
            assertNotNull(debugCall.get(), "Expected appendDebugTooltip for source " + expectedSource);
            assertSame(expectedCanonical, debugCall.get().stack());
            assertSame(expectedSlot, debugCall.get().slot());

            eventBus.post(new GatherItemTooltipComponentsEvent(hovered, new ArrayList<ClientTooltipComponent>()));
            assertNotNull(componentCall.get(), "Expected appendComponents for source " + expectedSource);
            assertSame(expectedCanonical, componentCall.get().stack());
            assertSame(expectedSlot, componentCall.get().slot());
        }
    }

    @Nested
    @DisplayName("Single-pass debug tooltip deduplication")
    class SinglePassDebugTooltipDeduplication {
        @Test
        @DisplayName("evaluates appliesToDebug zero times when off, once when either on, and once when both on")
        void evaluatesAppliesToDebugAtMostOnce() {
            AtomicInteger appliesToDebugCalls = new AtomicInteger();
            var debuggable = new CountingDebugModifier(appliesToDebugCalls, Priority.NORMAL);
            registry.setStaticModifiers(debuggable);

            ItemStack stack = ItemInfoFixtures.itemStack("Item");
            StubContainer container = StubContainer.chest(3).put(11, stack);
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);

            // Both off -> 0 calls.
            registry.setPipelineDebugEnabled(false);
            debuggable.debugEnabled = false;
            List<Component> bothOff = new ArrayList<>(List.of(Component.literal("Item")));
            eventBus.post(new ItemDebugTooltipEvent(stack, bothOff));
            assertEquals(0, appliesToDebugCalls.get());
            assertEquals(1, bothOff.size());

            // Pipeline on only -> 1 call, header added, modifier debug NOT appended.
            registry.setPipelineDebugEnabled(true);
            debuggable.debugEnabled = false;
            List<Component> pipelineOnly = new ArrayList<>(List.of(Component.literal("Item")));
            eventBus.post(new ItemDebugTooltipEvent(stack, pipelineOnly));
            assertEquals(1, appliesToDebugCalls.get());
            assertTrue(pipelineOnly.stream().anyMatch(component -> component.getString().startsWith("1 Item Modifier(s)")));
            assertFalse(pipelineOnly.stream().anyMatch(component -> component.getString().equals("debug-line")));

            // Modifier debug on only -> 1 call, modifier debug appended, no pipeline header.
            appliesToDebugCalls.set(0);
            registry.setPipelineDebugEnabled(false);
            debuggable.debugEnabled = true;
            List<Component> modifierOnly = new ArrayList<>(List.of(Component.literal("Item")));
            eventBus.post(new ItemDebugTooltipEvent(stack, modifierOnly));
            assertEquals(1, appliesToDebugCalls.get());
            assertFalse(modifierOnly.stream().anyMatch(component -> component.getString().contains("Item Modifier(s)")));
            assertTrue(modifierOnly.stream().anyMatch(component -> component.getString().equals("debug-line")));

            // Both on -> STILL 1 call (not 2!), both pipeline header (expanded) and modifier debug present.
            appliesToDebugCalls.set(0);
            registry.setPipelineDebugEnabled(true);
            debuggable.debugEnabled = true;
            debugTooltip.setAltDown(true);
            List<Component> bothOn = new ArrayList<>(List.of(Component.literal("Item")));
            eventBus.post(new ItemDebugTooltipEvent(stack, bothOn));
            assertEquals(1, appliesToDebugCalls.get());
            assertTrue(bothOn.stream().anyMatch(component -> component.getString().equals("1 Item Modifier(s) [ALT]")));
            assertTrue(bothOn.stream().anyMatch(component -> component.getString().contains("CountingDebugModifier: priority=" + Priority.NORMAL)));
            assertTrue(bothOn.stream().anyMatch(component -> component.getString().equals("debug-line")));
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
    }

    @Nested
    @DisplayName("tryModify priority, DataMarker merging, idempotency, and onClick chaining")
    class TryModifyPriorityAndClickChaining {
        @Test
        @DisplayName("merges DataMarkers first-wins by ascending priority across static and dynamic modifiers and swallows clicks")
        void mergesFirstWinsByPriorityAndHandlesClicks() {
            List<String> clickOrder = new ArrayList<>();
            var high = new VisualStubModifier(Priority.HIGH, 0xFF00FF00, "High Name", null, button -> {
                clickOrder.add("high:" + button);
                return Result.HANDLED;
            });
            var dynamicNormal = new VisualStubModifier(Priority.NORMAL, 0xFFFF0000, "Normal Name", "3", button -> {
                clickOrder.add("normal:" + button);
                return Result.CONSUMED;
            });
            var low = new VisualStubModifier(Priority.LOW, 0xFF0000FF, "Low Name", "9", button -> {
                clickOrder.add("low:" + button);
                return Result.HANDLED;
            });

            registry.setStaticModifiers(low, high).registerDynamic(dynamicNormal);

            ItemStack stack = ItemInfoFixtures.itemStack("Original");
            StubContainer container = StubContainer.chest(3).put(11, stack);
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            ScreenContext context = screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);
            Slot slot = container.slot(screen, 11);

            ItemModifiers.tryModify(stack, AbstractItemModifier.ModifierSource.CONTAINER, context, slot);

            var recorded = visualItems.replacement(stack).orElseThrow();
            assertNotSame(stack, recorded.visual());
            assertEquals(0xFF00FF00, recorded.builder().getBackgroundColor());
            Optional<?> customSize = recorded.componentPatch().entrySet().stream()
                    .filter(entry -> entry.getKey() == CustomDataComponents.CUSTOM_SIZE)
                    .map(Map.Entry::getValue)
                    .findFirst()
                    .orElse(Optional.empty());
            assertEquals(Optional.of("3"), customSize);

            // Second tryModify is idempotent until cleared.
            registry.setStaticModifiers(low);
            ItemModifiers.tryModify(stack, AbstractItemModifier.ModifierSource.CONTAINER, context, slot);
            assertSame(recorded.visual(), visualItems.visualOf(stack));

            // Click chaining: high (HANDLED) -> normal (CONSUMED) -> low skipped; returns Unit.INSTANCE.
            assertSame(Unit.INSTANCE, recorded.clickAction().accept(0));
            assertEquals(List.of("high:0", "normal:0"), clickOrder);

            // clear removes both original and visual from MODIFIED_ITEMS and clears visual mapping.
            ItemModifiers.clear(stack);
            assertNull(visualItems.visualOf(stack));
            assertTrue(ItemModifiers.MODIFIED_ITEMS.isEmpty());
        }

        @Test
        @DisplayName("returns null from click handler when all matching modifiers return UNMODIFIED")
        void clickHandlerReturnsNullWhenNoModifierActs() {
            var passive = new VisualStubModifier(Priority.NORMAL, 0xFF112233, null, null, button -> Result.UNMODIFIED);
            registry.setStaticModifiers(passive);

            ItemStack stack = ItemInfoFixtures.itemStack("Passive");
            StubContainer container = StubContainer.chest(3).put(11, stack);
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            ScreenContext context = screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);

            ItemModifiers.tryModify(stack, AbstractItemModifier.ModifierSource.CONTAINER, context, container.slot(screen, 11));
            var recorded = visualItems.replacement(stack).orElseThrow();
            assertNull(recorded.clickAction().accept(0));
        }
    }

    @Nested
    @DisplayName("Tooltip propagation and ModifyIndicator deduplication")
    class TooltipPropagationAndModifyIndicator {
        @Test
        @DisplayName("stops on CONSUMED and applies ModifyIndicator placement once across multiple modifiers")
        void stopsOnConsumedAndDeduplicatesModifyIndicator() {
            debugTooltip.setModifyIndicator(ModifyIndicator.LORE);
            var first = new LoreStubModifier(Priority.HIGH, "first", Result.HANDLED);
            var second = new LoreStubModifier(Priority.NORMAL, "second", Result.CONSUMED);
            var third = new LoreStubModifier(Priority.LOW, "third", Result.HANDLED);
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
            var first = new ComponentStubModifier(Priority.HIGH, Result.CONSUMED, new AtomicInteger());
            var second = new ComponentStubModifier(Priority.LOW, Result.HANDLED, secondCalls);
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
    @DisplayName("ContainerLoadedEvent reapply")
    class ContainerLoadedReapply {
        @Test
        @DisplayName("clears stale visuals and reapplies non-empty container and player slots")
        void clearsStaleVisualsAndReappliesNonEmptySlots() {
            var containerMod = new VisualStubModifier(Priority.NORMAL, 0xFF00AA00, null, null, button -> Result.UNMODIFIED);
            containerMod.sources = EnumSet.of(AbstractItemModifier.ModifierSource.CONTAINER);
            var playerMod = new VisualStubModifier(Priority.NORMAL, 0xFF0000AA, null, null, it -> Result.UNMODIFIED);
            playerMod.sources = EnumSet.of(AbstractItemModifier.ModifierSource.PLAYER_INVENTORY);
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

        private EnumSet<ModifierSource> allowedSources = ModifierSource.ALL;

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

        @Override public Collection<ModifierSource> getModifierSources() { return allowedSources; }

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

    private static final class VisualStubModifier implements AbstractItemModifier {
        private final int priority;
        private final Integer bgColor;
        private final @Nullable String name;
        private final @Nullable String customSize;
        private final java.util.function.IntFunction<Result> clickHandler;

        private EnumSet<ModifierSource> sources = ModifierSource.ALL;

        private VisualStubModifier(
                int priority,
                Integer bgColor,
                @Nullable String name,
                @Nullable String customSize,
                java.util.function.IntFunction<Result> clickHandler
        ) {
            this.priority = priority;
            this.bgColor = bgColor;
            this.name = name;
            this.customSize = customSize;
            this.clickHandler = clickHandler;
        }

        @Override public boolean isEnabled() { return true; }

        @Override public int getPriority() { return priority; }

        @Override public Collection<ModifierSource> getModifierSources() { return sources; }

        @Override public ScreenMatcher<BazaarScreenType> screenConstraints() { return BazaarScreenMatcher.any(); }

        @Override public boolean appliesToScreen(@Nullable ScreenContext context) { return true; }

        @Override public boolean appliesTo(@NotNull ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) { return true; }

        @Override public @NotNull Optional<Integer> backgroundColor(@NotNull ItemStack stack, @Nullable Slot slot) { return Optional.ofNullable(bgColor); }

        @Override public @NotNull Optional<Component> nameOverride(@NotNull ItemStack stack, @Nullable Slot slot) { return Optional.ofNullable(name).map(Component::literal); }

        @Override
        public @NotNull Optional<DataComponentPatch> patchComponents(@NotNull ItemStack stack, @Nullable Slot slot) {
            if (customSize == null) return Optional.empty();
            return Optional.of(DataComponentPatch.builder().set(CustomDataComponents.CUSTOM_SIZE, customSize).build());
        }

        @Override
        public @NotNull Result onClick(@NotNull ItemStack stack, int button, @Nullable Slot slot, @Nullable ScreenContext context) {
            return clickHandler.apply(button);
        }
    }

    private static final class LoreStubModifier implements LoreModifier {
        private final int priority;
        private final String line;
        private final Result result;

        private LoreStubModifier(int priority, String line, Result result) {
            this.priority = priority;
            this.line = line;
            this.result = result;
        }

        @Override public boolean isEnabled() { return true; }

        @Override public int getPriority() { return priority; }

        @Override public ScreenMatcher<BazaarScreenType> screenConstraints() { return BazaarScreenMatcher.any(); }

        @Override public boolean appliesToScreen(@Nullable ScreenContext context) { return true; }

        @Override public boolean appliesTo(@NotNull ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) { return true; }

        @Override
        public @NotNull Result modifyLore(@NotNull ItemStack stack, @NotNull List<Component> lore, @Nullable Result previous, @Nullable Slot slot, @Nullable ScreenContext context) {
            lore.add(Component.literal(line));
            return result;
        }
    }

    private static final class ComponentStubModifier implements AbstractItemModifier {
        private final int priority;
        private final Result result;
        private final AtomicInteger calls;

        private ComponentStubModifier(int priority, Result result, AtomicInteger calls) {
            this.priority = priority;
            this.result = result;
            this.calls = calls;
        }

        @Override public boolean isEnabled() { return true; }

        @Override public int getPriority() { return priority; }

        @Override public ScreenMatcher<BazaarScreenType> screenConstraints() { return BazaarScreenMatcher.any(); }

        @Override public boolean appliesToScreen(@Nullable ScreenContext context) { return true; }

        @Override public boolean appliesTo(@NotNull ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) { return true; }

        @Override
        public @NotNull Result appendComponents(@NotNull ItemStack stack, @NotNull List<ClientTooltipComponent> components, @Nullable Slot slot, @Nullable ScreenContext context) {
            calls.incrementAndGet();
            return result;
        }
    }
}
