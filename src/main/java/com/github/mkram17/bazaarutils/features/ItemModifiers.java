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
import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.mixins.accessors.AbstractContainerScreenAccessor;
import com.github.mkram17.bazaarutils.utils.debug.DeveloperTool;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.TickScheduler;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.InteractionSource;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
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
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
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
import java.util.Collection;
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

@NullMarked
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

    private static final ItemModifiers EMPTY = new ItemModifiers(List.of(), List.of());

    private static volatile ItemModifiers active = EMPTY;

    private final ImmutableList<AbstractItemModifier> modifiers;
    private final ImmutableList<ItemModifierSource> dynamicSources;

    private volatile ModifierSnapshot snapshot = ModifierSnapshot.EMPTY;

    public ItemModifiers(
            List<AbstractItemModifier> modifiers,
            List<ItemModifierSource> dynamicSources
    ) {
        this.modifiers = ImmutableList.sortedCopyOf(
                Comparator.comparingInt(AbstractItemModifier::getPriority),
                modifiers);

        this.dynamicSources = ImmutableList.copyOf(dynamicSources);
    }

    public List<AbstractItemModifier> modifiers() {
        return modifiers;
    }

    @Override
    public void onModuleInit() {
        snapshot = ModifierSnapshot.build(modifiers, dynamicSources);

        active = this;

        LOG.info("ItemModifiers initialized — {} modifiers, {} dynamic sources registered",
                modifiers.size(), dynamicSources.size());
    }

    @Subscription
    @OnlyOnSkyBlock
    @MustBeContainer
    private void onContainerChange(InventoryChangeEvent event) {
        var context = ScreenManager.getInstance().currentOrNull();
        tryModify(event.getItem(), SlotZone.TOP_CONTAINER, context, event.getSlot());
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onPlayerInventoryChange(PlayerInventoryChangeEvent event) {
        Slot slot = event.getInventorySlot();
        SlotZone zone = SlotZone.of(slot, slot.index);

        tryModify(event.getItem(), zone, ScreenManager.getInstance().currentOrNull(), slot);
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onHotbarChange(PlayerHotbarChangeEvent event) {
        var context = ScreenManager.getInstance().currentOrNull();
        tryModify(event.getItem(), SlotZone.PLAYER_HOTBAR, context, event.getInventorySlot());
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onEquipmentChange(PlayerEquipmentChangeEvent event) {
        var context = ScreenManager.getInstance().currentOrNull();
        tryModify(event.getItem(), SlotZone.PLAYER_ARMOR, context, null);
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onScreenInitialized(ScreenInitializedEvent event) {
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
    // claimed. Reapplying here at LOWEST priority runs after all parsers have stamped their
    // components.
    @Subscription(priority = Subscription.LOWEST)
    @OnlyOnSkyBlock
    private void onContainerLoaded(ContainerLoadedEvent event) {
        ScreenContext context = event.asContext();
        reapplySlots(event.getContainerSlots(), context);
        reapplySlots(event.getPlayerSlots(), context);
    }

    @Subscription(priority = Priority.HIGH)
    @OnlyOnSkyBlock
    private void onContainerActionPre(ContainerActionEvent.Pre event) {
        dispatchClick(event, allModifiers());
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onTooltip(ItemTooltipEvent event) {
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
            if (result.acted()) {
                applied.add(modifier);
            }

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
    private void onDebugTooltip(ItemDebugTooltipEvent event) {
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
                    if (showPipeline) {
                        active.add(modifier);
                    }

                    if (wantDebug) {
                        matchingDebuggables.add(debuggable);
                    }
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
    private void onGatherTooltipComponents(GatherItemTooltipComponentsEvent event) {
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

    public static void clear(ItemStack stack) {
        MODIFIED_ITEMS.remove(stack);

        ItemStack visual = VisualItemAccessorKt.getVisualItem(stack);
        if (visual != null) {
            MODIFIED_ITEMS.remove(visual);
        }

        VisualItemAccessorKt.replaceVisually(stack, (ItemStack) null);
    }

    /** Re-evaluates only slots currently claimed by or newly matching {@code modifier} on the open container screen. */
    public static void refresh(AbstractItemModifier modifier) {
        if (active.modifiers.isEmpty() && active.dynamicSources.isEmpty() && MODIFIED_ITEMS.isEmpty()) return;

        ScreenContext context = ScreenManager.getInstance().currentOrNull();
        if (context == null || !(context.screen() instanceof AbstractContainerScreen<?> containerScreen)) return;

        Collection<SlotZone> zones = modifier.getSlotZones();
        boolean matchesScreen = modifier.isEnabled() && modifier.appliesToScreen(context);

        for (Slot slot : containerScreen.getMenu().slots) {
            if (!slot.hasItem()) continue;

            SlotZone zone = SlotZone.of(slot, slot.index);
            if (!zone.isSlot() || !zones.contains(zone)) continue;

            ItemStack stack = slot.getItem();
            boolean wasApplied = modifiersFor(stack).contains(modifier);
            boolean appliesNow = matchesScreen && modifier.appliesTo(stack, slot, context);
            if (!wasApplied && !appliesNow) continue;

            clear(stack);
            tryModify(stack, zone, context, slot);
        }
    }

    /** Clears and re-applies all active modifiers on every occupied slot of the open container screen. */
    public static void refreshAll() {
        if (active.modifiers.isEmpty() && active.dynamicSources.isEmpty() && MODIFIED_ITEMS.isEmpty()) return;

        ScreenContext context = ScreenManager.getInstance().currentOrNull();
        if (context == null || !(context.screen() instanceof AbstractContainerScreen<?> containerScreen)) return;

        reapplySlots(containerScreen.getMenu().slots, context);
    }

    private static void reapplySlots(List<Slot> slots, @Nullable ScreenContext context) {
        for (Slot slot : slots) {
            if (!slot.hasItem()) continue;

            SlotZone zone = SlotZone.of(slot, slot.index);
            if (!zone.isSlot()) continue;

            ItemStack stack = slot.getItem();

            clear(stack);
            tryModify(stack, zone, context, slot);
        }
    }

    public static void replace(ItemStack stack, Consumer<ItemBuilder> init) {
        VisualItemAccessorKt.replaceVisually(stack, builder -> {
            builder.copyFrom(stack);

            TooltipDisplay existing = stack.get(DataComponents.TOOLTIP_DISPLAY);
            if (existing != null) {
                builder.set(DataComponents.TOOLTIP_DISPLAY, new TooltipDisplay(false, existing.hiddenComponents()));
            }

            init.accept(builder);

            return kotlin.Unit.INSTANCE;
        });
    }

    public static void tryModify(ItemStack stack, SlotZone zone, @Nullable ScreenContext context, @Nullable Slot slot) {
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

            if (props.size() > sizeBefore) {
                applied.add(modifier);
            }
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

    static void dispatchClick(ContainerActionEvent.Pre event, List<AbstractItemModifier> modifiers) {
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

    private static List<AbstractItemModifier> allModifiers() {
        return active.resolveModifiers();
    }

    private List<AbstractItemModifier> resolveModifiers() {
        if (dynamicSources.isEmpty()) return modifiers;

        ModifierSnapshot current = snapshot;
        if (current.matches(dynamicSources)) return current.sorted();

        ModifierSnapshot rebuilt = ModifierSnapshot.build(modifiers, dynamicSources);
        snapshot = rebuilt;

        return rebuilt.sorted();
    }

    private record ModifierSnapshot(
            GenerationKeyed.Token[] tokens,
            ImmutableList<AbstractItemModifier> sorted
    ) {
        static final ModifierSnapshot EMPTY = new ModifierSnapshot(new GenerationKeyed.Token[0], ImmutableList.of());

        boolean matches(List<ItemModifierSource> sources) {
            if (tokens.length != sources.size()) return false;
            for (int i = 0; i < tokens.length; i++) {
                if (tokens[i] != sources.get(i).getGeneration()) return false;
            }

            return true;
        }

        static ModifierSnapshot build(
                ImmutableList<AbstractItemModifier> staticModifiers,
                List<ItemModifierSource> sources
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

    private static void reapplyInventory(LocalPlayer player, @Nullable ScreenContext context) {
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
    private static ItemStack modifiedKey(ItemStack stack) {
        if (MODIFIED_ITEMS.containsKey(stack)) return stack;

        ItemStack visual = VisualItemAccessorKt.getVisualItem(stack);

        return visual != null ? visual : stack;
    }

    private static boolean isModified(ItemStack stack) {
        return MODIFIED_ITEMS.containsKey(modifiedKey(stack));
    }

    private static List<AbstractItemModifier> modifiersFor(ItemStack stack) {
        return MODIFIED_ITEMS.getOrDefault(modifiedKey(stack), List.of());
    }

    private static TooltipTarget resolveTooltipTarget(ItemStack stack, @Nullable ScreenContext context) {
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

        record ForComponent<T>(DataComponentType<T> type) implements DataMarker<T> {}

        static <T> boolean put(Map<DataMarker<?>, Object> map, DataMarker<T> key, @Nullable T value) {
            if (value == null || map.containsKey(key)) return false;

            map.put(key, value);

            return true;
        }

        static boolean put(Map<DataMarker<?>, Object> map, DataMarker<Integer> key, OptionalInt value) {
            if (value.isEmpty() || map.containsKey(key)) return false;

            map.put(key, value.getAsInt());

            return true;
        }

        @SuppressWarnings("unchecked")
        static <T> Optional<T> get(Map<DataMarker<?>, Object> map, DataMarker<T> key, Class<T> type) {
            Object v = map.get(key);

            return type.isInstance(v) ? Optional.of((T) v) : Optional.empty();
        }
    }

    private record TooltipTarget(
            SlotZone zone,
            @Nullable Slot slot,
            ItemStack canonicalStack
    ) {}
}
