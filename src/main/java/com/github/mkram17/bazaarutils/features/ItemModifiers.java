package com.github.mkram17.bazaarutils.features;

import com.github.mkram17.bazaarutils.config.BUConfig;
import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.Result;
import com.github.mkram17.bazaarutils.core.ToggleableFeature;
import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerActionEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.mixins.accessors.AbstractContainerScreenAccessor;
import com.github.mkram17.bazaarutils.utils.debug.DeveloperTool;
import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.TickScheduler;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.InteractionSource;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotAddress;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.DebuggableItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ItemModifierSource;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ModifyIndicator;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.MapMaker;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.TooltipDisplay;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.MustBeContainer;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.api.events.minecraft.ui.GatherItemTooltipComponentsEvent;
import tech.thatgravyboat.skyblockapi.api.events.screen.InventoryChangeEvent;
import tech.thatgravyboat.skyblockapi.api.events.screen.ItemDebugTooltipEvent;
import tech.thatgravyboat.skyblockapi.api.events.screen.ItemTooltipEvent;
import tech.thatgravyboat.skyblockapi.api.events.screen.PlayerEquipmentChangeEvent;
import tech.thatgravyboat.skyblockapi.api.events.screen.PlayerHotbarChangeEvent;
import tech.thatgravyboat.skyblockapi.api.events.screen.PlayerInventoryChangeEvent;
import tech.thatgravyboat.skyblockapi.api.events.screen.ScreenInitializedEvent;
import tech.thatgravyboat.skyblockapi.api.item.VisualItemAccessorKt;
import tech.thatgravyboat.skyblockapi.utils.builders.ItemBuilder;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugToggle;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Consumer;
import java.util.stream.Stream;

@BazaarUtilsModule
public class ItemModifiers implements OnModuleInit {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(ItemModifiers.class);

    @DeveloperTool
    public static final DebugToggle DEBUG_TOOLTIP = DeveloperTools.toggle(
            "tooltips/item_modifiers",
            "Shows item modifier pipeline diagnostics on modified item tooltips."
    );

    public static final ConcurrentMap<ItemStack, List<AbstractItemModifier>> MODIFIED_ITEMS =
            new MapMaker().weakKeys().concurrencyLevel(1).makeMap();

    private static volatile ImmutableList<AbstractItemModifier> MODIFIERS = ImmutableList.of();
    private static volatile ImmutableList<ItemModifierSource> DYNAMIC_SOURCES = ImmutableList.of();
    private static volatile ModifierSnapshot SNAPSHOT = ModifierSnapshot.EMPTY;

    private final List<AbstractItemModifier> injectedModifiers;
    private final List<ItemModifierSource> injectedSources;

    public ItemModifiers(
            @NotNull List<AbstractItemModifier> modifiers,
            @NotNull List<ItemModifierSource> dynamicSources
    ) {
        this.injectedModifiers = List.copyOf(modifiers);
        this.injectedSources = List.copyOf(dynamicSources);
    }

    public @NotNull List<AbstractItemModifier> modifiers() {
        return injectedModifiers;
    }

    @Override
    public void onModuleInit() {
        MODIFIERS = ImmutableList.sortedCopyOf(
                Comparator.comparingInt(AbstractItemModifier::getPriority),
                injectedModifiers);
        DYNAMIC_SOURCES = ImmutableList.copyOf(injectedSources);
        SNAPSHOT = ModifierSnapshot.build(MODIFIERS, DYNAMIC_SOURCES);

        LOG.info("ItemModifiers initialized — {} modifiers, {} dynamic sources registered",
                MODIFIERS.size(), DYNAMIC_SOURCES.size());
    }

    @Subscription
    @OnlyOnSkyBlock
    @MustBeContainer
    private void onContainerChange(@NotNull InventoryChangeEvent event) {
        var context = ScreenManager.getInstance().currentOrNull();
        tryModify(event.getItem(), SlotZone.TOP_CONTAINER, context, event.getSlot());
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onPlayerInventoryChange(@NotNull PlayerInventoryChangeEvent event) {
        var context = ScreenManager.getInstance().currentOrNull();
        Slot slot = event.getInventorySlot();
        SlotZone zone = slot != null
                ? SlotZone.of(slot, slot.index)
                : (event.getSlotIndex() >= PlayerHotbarChangeEvent.FIRST_HOTBAR_SLOT
                        && event.getSlotIndex() < PlayerHotbarChangeEvent.FIRST_HOTBAR_SLOT + 9
                        ? SlotZone.PLAYER_HOTBAR
                        : SlotZone.PLAYER_MAIN);
        tryModify(event.getItem(), zone, context, slot);
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onHotbarChange(@NotNull PlayerHotbarChangeEvent event) {
        var context = ScreenManager.getInstance().currentOrNull();
        tryModify(event.getItem(), SlotZone.PLAYER_HOTBAR, context, event.getInventorySlot());
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onEquipmentChange(@NotNull PlayerEquipmentChangeEvent event) {
        var context = ScreenManager.getInstance().currentOrNull();
        tryModify(event.getItem(), SlotZone.PLAYER_ARMOR, context, null);
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onScreenInitialized(@NotNull ScreenInitializedEvent event) {
        Screen screen = event.getScreen();
        if (!(screen instanceof AbstractContainerScreen<?>)) return;

        Minecraft client = Minecraft.getInstance();
        if (client.player == null) return;

        var context = ScreenManager.getInstance().currentOrNull();
        reapplyInventory(client.player, context);

        ScreenEvents.remove(screen).register(removedScreen -> {
            LocalPlayer player = client.player;
            if (player == null) return;

            TickScheduler.schedule(1, () -> {
                var currentContext = ScreenManager.getInstance().currentOrNull();

                reapplyInventory(player, currentContext);
            });
        });
    }

    // Some DataTypes/ItemModifiers depend on the ChestLoadedEvent to have fired before they
    // can assert their data. InventoryChangeEvent fires before ChestLoadedEvent, so those
    // modifiers are skipped on first pass — including on stacks a broader modifier already
    // claimed. This clears and re-runs every slot at LOWEST priority, after all parsers
    // have stamped their components.
    @Subscription(priority = Subscription.LOWEST)
    @OnlyOnSkyBlock
    private void onContainerLoaded(@NotNull ContainerLoadedEvent event) {
        ScreenContext context = event.asContext();
        reapplySlots(event.getContainerSlots(), context);
        reapplySlots(event.getPlayerSlots(), context);
    }

    @Subscription(priority = Priority.HIGH)
    @OnlyOnSkyBlock
    private void onContainerActionPre(@NotNull ContainerActionEvent.Pre event) {
        dispatchClick(event, allModifiers());
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onTooltip(@NotNull ItemTooltipEvent event) {
        ItemStack stack = event.getItem();
        List<Component> lines = event.getTooltip();
        if (lines.isEmpty()) return;

        var context = ScreenManager.getInstance().currentOrNull();
        TooltipTarget target = resolveTooltipTarget(stack, context);

        List<AbstractItemModifier> applied = new ArrayList<>();
        Result result = Result.UNMODIFIED;

        for (AbstractItemModifier modifier : allModifiers()) {
            if (!modifier.isEnabled() || !modifier.getSlotZones().contains(target.zone())) continue;
            if (!modifier.appliesToScreen(context)) continue;
            if (!modifier.appliesTo(target.canonicalStack(), target.slot(), context)) continue;

            result = modifier.modifyLore(target.canonicalStack(), lines, result, target.slot(), context);
            if (result.acted()) applied.add(modifier);
            if (!result.propagate()) break;
        }

        if (BUConfig.MODIFY_INDICATOR == ModifyIndicator.DISABLED) return;

        List<AbstractItemModifier> standardModifiers = modifiersFor(stack);
        if (applied.isEmpty() && standardModifiers.isEmpty()) return;

        Stream.concat(applied.stream(), standardModifiers.stream())
                .map(modifier -> BUConfig.MODIFY_INDICATOR.resolve(modifier))
                .filter(placement -> !(placement instanceof ModifyIndicator.IndicatorPlacement.AtModification))
                .filter(placement -> !(placement instanceof ModifyIndicator.IndicatorPlacement.Disabled))
                .distinct()
                .forEach(placement -> ModifyIndicator.applyPlacement(lines, placement));
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onDebugTooltip(@NotNull ItemDebugTooltipEvent event) {
        ItemStack stack = event.getItem();
        List<Component> lines = event.getTooltip();
        if (lines.isEmpty()) return;

        ScreenContext context = ScreenManager.getInstance().currentOrNull();
        TooltipTarget target = resolveTooltipTarget(stack, context);
        List<AbstractItemModifier> modifiers = allModifiers();

        boolean showPipeline = isDebugTooltipEnabled();
        Set<AbstractItemModifier> active = showPipeline ? new LinkedHashSet<>(modifiersFor(stack)) : null;
        List<DebuggableItemModifier> matchingDebuggables = new ArrayList<>();

        for (AbstractItemModifier modifier : modifiers) {
            if (!modifier.isEnabled()) continue;
            if (!modifier.getSlotZones().contains(target.zone())) continue;
            if (!modifier.appliesToScreen(context)) continue;

            if (modifier instanceof DebuggableItemModifier debuggable) {
                boolean wantDebug = debuggable.isDebugEnabled();
                if ((showPipeline || wantDebug) && debuggable.appliesToDebug(target.canonicalStack(), target.slot(), context)) {
                    if (showPipeline) active.add(modifier);
                    if (wantDebug) matchingDebuggables.add(debuggable);
                }
            } else if (showPipeline && modifier.appliesTo(target.canonicalStack(), target.slot(), context)) {
                active.add(modifier);
            }
        }

        if (showPipeline && !active.isEmpty()) {
            boolean expanded = DebuggableItemModifier.isAltDown();

            lines.add(Component.empty());
            lines.add(DebuggableItemModifier.debugHeader(active.size() + " Item Modifier(s)", expanded));

            if (expanded) {
                for (AbstractItemModifier modifier : active) {
                    lines.add(DebuggableItemModifier.debugLine(
                            modifier.getClass().getSimpleName(),
                            "priority=" + modifier.getPriority()));
                }
            }
        }

        for (DebuggableItemModifier debuggable : matchingDebuggables) {
            Result result = debuggable.appendDebugTooltip(target.canonicalStack(), lines, target.slot(), context);
            if (!result.propagate()) break;
        }
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onGatherTooltipComponents(@NotNull GatherItemTooltipComponentsEvent event) {
        ItemStack stack = event.getItem();

        var context = ScreenManager.getInstance().currentOrNull();
        TooltipTarget target = resolveTooltipTarget(stack, context);

        for (AbstractItemModifier modifier : allModifiers()) {
            if (!modifier.isEnabled() || !modifier.getSlotZones().contains(target.zone())) continue;
            if (!modifier.appliesToScreen(context)) continue;
            if (!modifier.appliesTo(target.canonicalStack(), target.slot(), context)) continue;

            Result result = modifier.appendComponents(target.canonicalStack(), event.getComponents(), target.slot(), context);
            if (!result.propagate()) break;
        }
    }

    public static boolean isDebugTooltipEnabled() {
        return DEBUG_TOOLTIP.get();
    }

    public static void clear(@NotNull ItemStack stack) {
        MODIFIED_ITEMS.remove(stack);

        ItemStack visual = VisualItemAccessorKt.getVisualItem(stack);
        if (visual != null) MODIFIED_ITEMS.remove(visual);

        VisualItemAccessorKt.replaceVisually(stack, (ItemStack) null);
    }

    /** Clears and re-applies all matching modifiers for {@code slot} in the current screen context. */
    public static void retrigger(@NotNull Slot slot) {
        retrigger(slot, ScreenManager.getInstance().currentOrNull());
    }

    /** Clears and re-applies modifiers on top-container slots matching {@code address}. */
    public static void retrigger(@Nullable ScreenContext context, @NotNull SlotAddress address) {
        if (context == null || !(context.screen() instanceof AbstractContainerScreen<?> screen)) return;

        for (Slot slot : screen.getMenu().slots) {
            if (!SlotZone.of(slot, slot.index).isTopContainer()) continue;
            if (!address.contains(slot.getContainerSlot(), slot.container.getContainerSize())) continue;
            retrigger(slot, context);
        }
    }

    private static void retrigger(@NotNull Slot slot, @Nullable ScreenContext context) {
        SlotZone zone = SlotZone.of(slot, slot.index);
        if (!zone.isSlot()) return;

        ItemStack stack = slot.getItem();
        if (stack.isEmpty()) return;

        clear(stack);
        tryModify(stack, zone, context, slot);
    }

    public static void replace(@NotNull ItemStack stack, @NotNull Consumer<ItemBuilder> init) {
        VisualItemAccessorKt.replaceVisually(stack, builder -> {
            builder.copyFrom(stack);

            TooltipDisplay existing = stack.get(DataComponents.TOOLTIP_DISPLAY);
            if (existing != null) builder.set(DataComponents.TOOLTIP_DISPLAY, new TooltipDisplay(false, existing.hiddenComponents()));

            init.accept(builder);

            return kotlin.Unit.INSTANCE;
        });
    }

    public static void tryModify(@NotNull ItemStack stack, @NotNull SlotZone zone, @Nullable ScreenContext context, @Nullable Slot slot) {
        if (stack.isEmpty() || !zone.isSlot() || isModified(stack)) return;

        List<AbstractItemModifier> matching = allModifiers().stream()
                .filter(ToggleableFeature::isEnabled)
                .filter(modifier -> modifier.getSlotZones().contains(zone))
                .filter(modifier -> modifier.appliesToScreen(context))
                .filter(modifier -> modifier.appliesTo(stack, slot, context))
                .toList();

        if (matching.isEmpty()) return;

        Map<DataMarker<?>, Object> props = new LinkedHashMap<>();
        List<AbstractItemModifier> applied = new ArrayList<>();

        for (AbstractItemModifier modifier : matching) {
            int sizeBefore = props.size();

            DataMarker.put(props, DataMarker.STACK, modifier.stackOverride(stack, slot).orElse(null));
            DataMarker.put(props, DataMarker.ITEM, modifier.itemOverride(stack, slot).orElse(null));
            DataMarker.put(props, DataMarker.BACKGROUND, modifier.backgroundItem(stack, slot).orElse(null));
            DataMarker.put(props, DataMarker.NAME, modifier.nameOverride(stack, slot).orElse(null));
            DataMarker.put(props, DataMarker.COUNT, modifier.itemCountOverride(stack, slot).orElse(null));
            DataMarker.put(props, DataMarker.BORDER_COLOR, modifier.borderColor(stack, slot));
            DataMarker.put(props, DataMarker.BG_COLOR, modifier.backgroundColor(stack, slot));
            DataMarker.put(props, DataMarker.FG_COLOR, modifier.foregroundColor(stack, slot));

            modifier.patchComponents(stack, slot).ifPresent(patch ->
                    patch.entrySet().forEach(entry -> entry.getValue().ifPresent(value -> {
                        @SuppressWarnings("unchecked")
                        DataComponentType<Object> type = (DataComponentType<Object>) entry.getKey();

                        DataMarker.put(props, new DataMarker.ForComponent<>(type), value);
                    }))
            );

            if (props.size() > sizeBefore) applied.add(modifier);
        }

        replace(stack, builder -> {
            DataMarker.get(props, DataMarker.STACK, ItemStack.class).ifPresent(builder::applyFrom);
            DataMarker.get(props, DataMarker.ITEM, Item.class).ifPresent(item -> builder.item = item);
            DataMarker.get(props, DataMarker.BACKGROUND, ItemStack.class).ifPresent(builder::setBackgroundItem);
            DataMarker.get(props, DataMarker.NAME, Component.class).ifPresent(builder::name);
            DataMarker.get(props, DataMarker.COUNT, Component.class).ifPresent(builder::setCustomSlotComponent);
            DataMarker.get(props, DataMarker.BORDER_COLOR, Integer.class).ifPresent(builder::setBorderColor);
            DataMarker.get(props, DataMarker.BG_COLOR, Integer.class).ifPresent(builder::setBackgroundColor);
            DataMarker.get(props, DataMarker.FG_COLOR, Integer.class).ifPresent(builder::setForegroundColor);

            // Apply all DataComponent patch entries.
            props.forEach((marker, value) -> {
                if (marker instanceof DataMarker.ForComponent<?>(DataComponentType<?> data)) {
                    @SuppressWarnings("unchecked")
                    DataComponentType<Object> type = (DataComponentType<Object>) data;

                    builder.set(type, value);
                }
            });
        });

        ItemStack updated = VisualItemAccessorKt.getVisualItem(stack);
        MODIFIED_ITEMS.put(updated != null ? updated : stack, applied);
    }

    static void dispatchClick(@NotNull ContainerActionEvent.Pre event, @NotNull List<AbstractItemModifier> modifiers) {
        if (event.getSource() != InteractionSource.USER || event.isDoubleClickBurst()) {
            return;
        }

        ScreenContext context = event.getScreenContext();

        for (AbstractItemModifier modifier : modifiers) {
            Slot slot = event.getSlot();
            SlotZone zone = event.getZone();
            ItemStack canonicalStack = event.getItem();
            if (slot == null || !zone.isSlot() || canonicalStack.isEmpty()) {
                return;
            }

            if (!modifier.isEnabled() || !modifier.getSlotZones().contains(zone)) continue;
            if (!modifier.appliesToScreen(context)) continue;
            if (!modifier.appliesTo(canonicalStack, slot, context)) continue;

            Result result = modifier.onClick(canonicalStack, event);
            if (!result.propagate()) {
                event.cancel();
                return;
            }
            if (event.isCancelled()) {
                return;
            }
        }
    }

    private static @NotNull List<AbstractItemModifier> allModifiers() {
        ImmutableList<ItemModifierSource> sources = DYNAMIC_SOURCES;
        if (sources.isEmpty()) return MODIFIERS;

        ModifierSnapshot current = SNAPSHOT;
        if (current.matches(sources)) return current.sorted();

        ModifierSnapshot rebuilt = ModifierSnapshot.build(MODIFIERS, sources);
        SNAPSHOT = rebuilt;
        return rebuilt.sorted();
    }

    private record ModifierSnapshot(
            @NotNull GenerationKeyed.Token[] tokens,
            @NotNull ImmutableList<AbstractItemModifier> sorted
    ) {
        static final ModifierSnapshot EMPTY = new ModifierSnapshot(new GenerationKeyed.Token[0], ImmutableList.of());

        boolean matches(@NotNull List<ItemModifierSource> sources) {
            if (tokens.length != sources.size()) return false;
            for (int i = 0; i < tokens.length; i++) {
                if (tokens[i] != sources.get(i).getGeneration()) return false;
            }
            return true;
        }

        static @NotNull ModifierSnapshot build(
                @NotNull ImmutableList<AbstractItemModifier> staticModifiers,
                @NotNull List<ItemModifierSource> sources
        ) {
            GenerationKeyed.Token[] captured = new GenerationKeyed.Token[sources.size()];
            List<AbstractItemModifier> combined = new ArrayList<>(staticModifiers);
            for (int i = 0; i < sources.size(); i++) {
                ItemModifierSource source = sources.get(i);
                captured[i] = source.getGeneration();
                combined.addAll(source.activeModifiers());
            }
            combined.sort(Comparator.comparingInt(AbstractItemModifier::getPriority));
            return new ModifierSnapshot(captured, ImmutableList.copyOf(combined));
        }
    }

    private static void reapplySlots(@NotNull List<Slot> slots, @Nullable ScreenContext context) {
        for (Slot slot : slots) {
            if (!slot.hasItem()) continue;

            SlotZone zone = SlotZone.of(slot, slot.index);
            if (!zone.isSlot()) continue;

            ItemStack stack = slot.getItem();

            clear(stack);
            tryModify(stack, zone, context, slot);
        }
    }

    private static void reapplyInventory(@NotNull LocalPlayer player, @Nullable ScreenContext context) {
        var menu = (context != null && context.screen() instanceof AbstractContainerScreen<?> container)
                ? container.getMenu()
                : player.inventoryMenu;

        IdentityHashMap<ItemStack, Slot> slotByStack = new IdentityHashMap<>();
        for (Slot slot : menu.slots) {
            if (SlotZone.of(slot, slot.index).isPlayerInventory() && slot.hasItem()) {
                slotByStack.put(slot.getItem(), slot);
            }
        }

        var inventory = player.getInventory();

        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            if (stack.isEmpty()) continue;

            Slot slot = slotByStack.get(stack);
            SlotZone zone = slot != null
                    ? SlotZone.of(slot, slot.index)
                    : SlotZone.ofPlayerInventoryIndex(i);
            if (!zone.isSlot()) continue;

            clear(stack);
            tryModify(stack, zone, context, slot);
        }

        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack stack = player.getItemBySlot(slot);
            if (stack.isEmpty()) continue;

            clear(stack);
            tryModify(stack, SlotZone.PLAYER_ARMOR, context, null);
        }

        ItemStack offhand = player.getItemInHand(InteractionHand.OFF_HAND);
        if (!offhand.isEmpty()) {
            clear(offhand);
            tryModify(offhand, SlotZone.PLAYER_OFFHAND, context, null);
        }
    }

    // MODIFIED_ITEMS is keyed by the visual stack tryModify produced, so a lookup that
    // starts from the original has to resolve through the accessor first.
    private static @NotNull ItemStack modifiedKey(@NotNull ItemStack stack) {
        if (MODIFIED_ITEMS.containsKey(stack)) return stack;

        ItemStack visual = VisualItemAccessorKt.getVisualItem(stack);

        return visual != null ? visual : stack;
    }

    private static boolean isModified(@NotNull ItemStack stack) {
        return MODIFIED_ITEMS.containsKey(modifiedKey(stack));
    }

    private static @NotNull List<AbstractItemModifier> modifiersFor(@NotNull ItemStack stack) {
        return MODIFIED_ITEMS.getOrDefault(modifiedKey(stack), List.of());
    }

    private static @NotNull TooltipTarget resolveTooltipTarget(@NotNull ItemStack stack, @Nullable ScreenContext context) {
        if (context != null && context.screen() instanceof AbstractContainerScreen<?> containerScreen) {
            if (containerScreen instanceof AbstractContainerScreenAccessor accessor) {
                Slot hovered = accessor.bazaarutils$getHoveredSlot();
                if (hovered != null && hovered.hasItem()) {
                    ItemStack item = hovered.getItem();
                    if (item == stack || VisualItemAccessorKt.getVisualItem(item) == stack) {
                        SlotZone zone = SlotZone.of(hovered, hovered.index);
                        if (zone.isSlot()) {
                            return new TooltipTarget(zone, hovered, item);
                        }
                    }
                }
            }

            for (Slot slot : containerScreen.getMenu().slots) {
                if (!slot.hasItem()) continue;

                ItemStack item = slot.getItem();
                if (item != stack && VisualItemAccessorKt.getVisualItem(item) != stack) continue;

                SlotZone zone = SlotZone.of(slot, slot.index);
                if (zone.isSlot()) {
                    return new TooltipTarget(zone, slot, item);
                }
            }
        }

        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) {
            var inventory = player.getInventory();
            for (int i = 0; i < inventory.getContainerSize(); i++) {
                ItemStack item = inventory.getItem(i);

                if (item == stack || VisualItemAccessorKt.getVisualItem(item) == stack) {
                    SlotZone zone = SlotZone.ofPlayerInventoryIndex(i);
                    return new TooltipTarget(zone.isSlot() ? zone : SlotZone.PLAYER_MAIN, null, item);
                }
            }
        }

        return new TooltipTarget(SlotZone.PLAYER_MAIN, null, stack);
    }

    private sealed interface DataMarker<T> permits DataMarker.Default, DataMarker.ForComponent {
        Default<ItemStack> STACK = new Default<>();
        Default<Item> ITEM = new Default<>();
        Default<ItemStack> BACKGROUND = new Default<>();
        Default<Component> NAME = new Default<>();
        Default<Component> COUNT = new Default<>();
        Default<Integer> BORDER_COLOR = new Default<>();
        Default<Integer> BG_COLOR = new Default<>();
        Default<Integer> FG_COLOR = new Default<>();

        final class Default<T> implements DataMarker<T> {}

        record ForComponent<T>(@NotNull DataComponentType<T> type) implements DataMarker<T> {}

        static <T> boolean put(@NotNull Map<DataMarker<?>, Object> map, @NotNull DataMarker<T> key, @Nullable T value) {
            if (value == null || map.containsKey(key)) return false;

            map.put(key, value);

            return true;
        }

        static boolean put(@NotNull Map<DataMarker<?>, Object> map, @NotNull DataMarker<Integer> key, @NotNull OptionalInt value) {
            if (value.isEmpty() || map.containsKey(key)) return false;

            map.put(key, value.getAsInt());

            return true;
        }

        @SuppressWarnings("unchecked")
        static <T> @NotNull Optional<T> get(@NotNull Map<DataMarker<?>, Object> map, @NotNull DataMarker<T> key, @NotNull Class<T> type) {
            Object v = map.get(key);

            return type.isInstance(v) ? Optional.of((T) v) : Optional.empty();
        }
    }

    private record TooltipTarget(
            @NotNull SlotZone zone,
            @Nullable Slot slot,
            @NotNull ItemStack canonicalStack
    ) {}
}
