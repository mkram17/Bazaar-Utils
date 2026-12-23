package com.github.mkram17.bazaarutils.features;

import com.github.mkram17.bazaarutils.config.BUConfig;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.generated.BazaarUtilsItemModifiers;
import com.github.mkram17.bazaarutils.generated.BazaarUtilsModules;
import com.github.mkram17.bazaarutils.generated.BazaarUtilsPreInitModules;
import com.github.mkram17.bazaarutils.utils.Result;
import com.github.mkram17.bazaarutils.utils.ToggleableFeature;
import com.github.mkram17.bazaarutils.utils.minecraft.TickScheduler;
import com.github.mkram17.bazaarutils.utils.debug.DeveloperTool;
import com.github.mkram17.bazaarutils.utils.annotations.modules.LateInitModule;
import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.DebuggableItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ModifyIndicator;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.MapMaker;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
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
import tech.thatgravyboat.skyblockapi.api.events.screen.*;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugToggle;
import tech.thatgravyboat.skyblockapi.api.item.VisualItemAccessorKt;
import tech.thatgravyboat.skyblockapi.utils.builders.ItemBuilder;

import java.util.*;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Consumer;
import java.util.stream.Stream;

@LateInitModule
public class ItemModifiers extends BUListener {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(ItemModifiers.class);

    @DeveloperTool
    public static final DebugToggle DEBUG_TOOLTIP = DeveloperTools.toggle(
            "tooltips/item_modifiers",
            "Shows item modifier pipeline diagnostics on modified item tooltips."
    );

    public static boolean isDebugTooltipEnabled() {
        return DEBUG_TOOLTIP.get();
    }

    public static List<AbstractItemModifier> MODIFIERS = List.of();
    public static final ConcurrentMap<ItemStack, List<AbstractItemModifier>> MODIFIED_ITEMS = new MapMaker().weakKeys().concurrencyLevel(1).makeMap();

    public ItemModifiers() {
        MODIFIERS = ImmutableList.sortedCopyOf(
                Comparator.comparingInt(AbstractItemModifier::getPriority),
                Stream.of(
                                BazaarUtilsPreInitModules.collected,
                                BazaarUtilsModules.collected,
                                BazaarUtilsItemModifiers.collected
                        ).flatMap(List::stream)
                        .filter(AbstractItemModifier.class::isInstance)
                        .map(AbstractItemModifier.class::cast)
                        .toList());

        LOG.info("ItemModifiers initialized — {} modifiers registered", MODIFIERS.size());
    }

    private static final Set<AbstractItemModifier> DYNAMIC_MODIFIERS = Collections.newSetFromMap(new MapMaker().weakKeys().concurrencyLevel(1).makeMap());

    public static void registerDynamic(@NotNull AbstractItemModifier modifier) {
        DYNAMIC_MODIFIERS.add(modifier);
    }

    public static void unregisterDynamic(@NotNull AbstractItemModifier modifier) {
        DYNAMIC_MODIFIERS.remove(modifier);
    }

    private static @NotNull List<AbstractItemModifier> allModifiers() {
        if (DYNAMIC_MODIFIERS.isEmpty()) return MODIFIERS;

        List<AbstractItemModifier> combined = new ArrayList<>(MODIFIERS.size() + DYNAMIC_MODIFIERS.size());
        combined.addAll(MODIFIERS);
        combined.addAll(DYNAMIC_MODIFIERS);
        combined.sort(Comparator.comparingInt(AbstractItemModifier::getPriority));
        return combined;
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

        @SuppressWarnings("unchecked")
        static <T> @NotNull Optional<T> get(@NotNull Map<DataMarker<?>, Object> map, @NotNull DataMarker<T> key, @NotNull Class<T> type) {
            Object v = map.get(key);

            return type.isInstance(v) ? Optional.of((T) v) : Optional.empty();
        }
    }


    @Subscription
    @OnlyOnSkyBlock
    @MustBeContainer
    private void onContainerChange(@NotNull InventoryChangeEvent event) {
        var context = ScreenManager.getInstance().currentOrNull();
        tryModify(event.getItem(), AbstractItemModifier.ModifierSource.CONTAINER, context, event.getSlot());
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onPlayerInventoryChange(@NotNull PlayerInventoryChangeEvent event) {
        var context = ScreenManager.getInstance().currentOrNull();
        tryModify(event.getItem(), playerSlotToSource(event.getSlotIndex(), PlayerHotbarChangeEvent.FIRST_HOTBAR_SLOT, context), context, event.getInventorySlot());
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onHotbarChange(@NotNull PlayerHotbarChangeEvent event) {
        var context = ScreenManager.getInstance().currentOrNull();
        tryModify(event.getItem(), playerSlotToSource(event.getSlotIndex(), 0, context), context, event.getInventorySlot());
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onEquipmentChange(@NotNull PlayerEquipmentChangeEvent event) {
        var context = ScreenManager.getInstance().currentOrNull();
        tryModify(event.getItem(), AbstractItemModifier.ModifierSource.EQUIPMENT, context, null);
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onScreenInitialized(@NotNull ScreenInitializedEvent event) {
        Screen screen = event.getScreen();
        if (!(screen instanceof ContainerScreen) && !(screen instanceof InventoryScreen)) return;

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
        reapplySlots(event.getContainerSlots(), AbstractItemModifier.ModifierSource.CONTAINER, event.asContext());
        reapplySlots(event.getPlayerSlots(), AbstractItemModifier.ModifierSource.PLAYER_INVENTORY, event.asContext());
    }

    private static void reapplySlots(@NotNull List<Slot> slots, @NotNull AbstractItemModifier.ModifierSource source, @Nullable ScreenContext context) {
        for (Slot slot : slots) {
            if (!slot.hasItem()) continue;

            ItemStack stack = slot.getItem();

            clear(stack);
            tryModify(stack, source, context, slot);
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

    public static void clear(@NotNull ItemStack stack) {
        MODIFIED_ITEMS.remove(stack);

        ItemStack visual = VisualItemAccessorKt.getVisualItem(stack);
        if (visual != null) MODIFIED_ITEMS.remove(visual);

        VisualItemAccessorKt.replaceVisually(stack, (ItemStack) null);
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

    private static void reapplyInventory(@NotNull LocalPlayer player, @Nullable ScreenContext context) {
        var menu = (context != null && context.screen() instanceof ContainerScreen container)
                ? container.getMenu()
                : player.inventoryMenu;

        IdentityHashMap<ItemStack, Slot> slotByStack = new IdentityHashMap<>();
        for (Slot slot : menu.slots) {
            if (slot.container instanceof Inventory && slot.hasItem()) {
                slotByStack.put(slot.getItem(), slot);
            }
        }

        var inventory = player.getInventory();

        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            if (stack.isEmpty()) continue;

            clear(stack);
            tryModify(stack, playerSlotToSource(i, context), context, slotByStack.get(stack));
        }

        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack stack = player.getItemBySlot(slot);
            if (stack.isEmpty()) continue;

            clear(stack);
            tryModify(stack, AbstractItemModifier.ModifierSource.EQUIPMENT, context, null);
        }

        ItemStack offhand = player.getItemInHand(InteractionHand.OFF_HAND);
        if (!offhand.isEmpty()) {
            clear(offhand);
            tryModify(offhand, AbstractItemModifier.ModifierSource.PLAYER_INVENTORY, context, null);
        }
    }

    public static void tryModify(@NotNull ItemStack stack, @NotNull AbstractItemModifier.ModifierSource source, @Nullable ScreenContext context, @Nullable Slot slot) {
        if (stack.isEmpty() || isModified(stack)) return;

        List<AbstractItemModifier> matching = allModifiers().stream()
                .filter(ToggleableFeature::isEnabled)
                .filter(modifier -> modifier.getModifierSources().contains(source))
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
            DataMarker.put(props, DataMarker.BORDER_COLOR, modifier.borderColor(stack, slot).orElse(null));
            DataMarker.put(props, DataMarker.BG_COLOR, modifier.backgroundColor(stack, slot).orElse(null));
            DataMarker.put(props, DataMarker.FG_COLOR, modifier.foregroundColor(stack, slot).orElse(null));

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

            builder.onClick(button -> {
                boolean acted = false;

                for (AbstractItemModifier modifier : matching) {
                    Result result = modifier.onClick(stack, button, slot, context);
                    acted |= result.acted();

                    if (!result.propagate()) break;
                }

                // Any handler acting has to swallow the click, otherwise an earlier
                // modifier's action is lost and the click still reaches the server.
                return acted ? kotlin.Unit.INSTANCE : null;
            });
        });

        ItemStack updated = VisualItemAccessorKt.getVisualItem(stack);
        MODIFIED_ITEMS.put(updated != null ? updated : stack, applied);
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
            if (!modifier.isEnabled() || !modifier.getModifierSources().contains(target.source())) continue;
            if (!modifier.appliesToScreen(context)) continue;
            if (!modifier.appliesTo(target.canonicalStack(), target.slot(), context)) continue;

            result = modifier.modifyLore(target.canonicalStack(), lines, result, target.slot(), context);
            if (result.acted()) applied.add(modifier);
            if (!result.propagate()) break;
        }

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
            if (!modifier.getModifierSources().contains(target.source())) continue;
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
            if (!modifier.isEnabled() || !modifier.getModifierSources().contains(target.source())) continue;
            if (!modifier.appliesToScreen(context)) continue;
            if (!modifier.appliesTo(target.canonicalStack(), target.slot(), context)) continue;

            Result result = modifier.appendComponents(target.canonicalStack(), event.getComponents(), target.slot(), context);
            if (!result.propagate()) break;
        }
    }

    private record TooltipTarget(
            @NotNull AbstractItemModifier.ModifierSource source,
            @Nullable Slot slot,
            @NotNull ItemStack canonicalStack
    ) {}

    private static @NotNull TooltipTarget resolveTooltipTarget(@NotNull ItemStack stack, @Nullable ScreenContext context) {
        if (context != null) {
            Optional<ContainerScreen> containerScreen = context.as(ContainerScreen.class);
            if (containerScreen.isPresent()) {
                for (Slot slot : containerScreen.get().getMenu().slots) {
                    if (!slot.hasItem()) continue;

                    ItemStack item = slot.getItem();
                    if (item != stack && VisualItemAccessorKt.getVisualItem(item) != stack) continue;

                    AbstractItemModifier.ModifierSource source = slot.container instanceof Inventory
                            ? playerSlotToSource(slot.getContainerSlot(), context)
                            : AbstractItemModifier.ModifierSource.CONTAINER;
                    return new TooltipTarget(source, slot, item);
                }
            } else {
                Optional<InventoryScreen> inventoryScreen = context.as(InventoryScreen.class);
                if (inventoryScreen.isPresent()) {
                    for (Slot slot : inventoryScreen.get().getMenu().slots) {
                        if (!(slot.container instanceof Inventory) || !slot.hasItem()) continue;

                        ItemStack item = slot.getItem();
                        if (item != stack && VisualItemAccessorKt.getVisualItem(item) != stack) continue;

                        return new TooltipTarget(playerSlotToSource(slot.getContainerSlot(), context), slot, item);
                    }
                }
            }
        }

        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) {
            var inventory = player.getInventory();
            for (int i = 0; i < inventory.getContainerSize(); i++) {
                ItemStack item = inventory.getItem(i);

                if (item == stack || VisualItemAccessorKt.getVisualItem(item) == stack) {
                    return new TooltipTarget(playerSlotToSource(i, context), null, item);
                }
            }
        }

        return new TooltipTarget(AbstractItemModifier.ModifierSource.PLAYER_INVENTORY, null, stack);
    }

    private static @NotNull AbstractItemModifier.ModifierSource playerSlotToSource(int slot, @Nullable ScreenContext context) {
        return playerSlotToSource(slot, 0, context);
    }

    private static @NotNull AbstractItemModifier.ModifierSource playerSlotToSource(int slot, int start, @Nullable ScreenContext context) {
        boolean isInventoryOpen = context != null && (context.screen() instanceof ContainerScreen || context.screen() instanceof InventoryScreen);

        return (slot >= start && slot <= start + 8 && !isInventoryOpen)
                ? AbstractItemModifier.ModifierSource.HOTBAR
                : AbstractItemModifier.ModifierSource.PLAYER_INVENTORY;
    }
}
