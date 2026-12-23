package com.github.mkram17.bazaarutils.utils.bazaar;

import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.minecraft.SlotInteractionEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.events.predicates.OnlyWhenEnabled;
import com.github.mkram17.bazaarutils.features.ItemModifiers;
import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.DoubleRestrictionControl;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.RestrictionControl;
import com.github.mkram17.bazaarutils.utils.Result;
import com.github.mkram17.bazaarutils.utils.debug.DeveloperTool;
import com.github.mkram17.bazaarutils.utils.bazaar.components.SellableItemList;
import com.github.mkram17.bazaarutils.utils.minecraft.components.CustomDataComponents;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.DebuggableItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.LoreModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ModifyIndicator;
import lombok.Getter;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.api.events.screen.ScreenInitializedEvent;
import tech.thatgravyboat.skyblockapi.api.item.VisualItemAccessorKt;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugToggle;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;

public abstract class RestrictionHelper<T> extends BUListener implements LoreModifier, DebuggableItemModifier {
    private static final EnumSet<ModifierSource> CONTAINER_ONLY_SOURCES = EnumSet.of(ModifierSource.CONTAINER);

    @DeveloperTool
    public static final DebugToggle DEBUG_TOOLTIP = DeveloperTools.toggle(
            "tooltips/restrictions",
            "Shows sell restriction evaluation details on tooltips."
    );

    public static boolean isDebugTooltipEnabled() {
        return DEBUG_TOOLTIP.get();
    }

    @Getter
    protected String name;

    @Getter
    private transient Optional<T> state = Optional.empty();

    protected void resetState() {
        state = Optional.empty();
    }

    public RestrictionHelper(@NotNull String name) {
        super();
        this.name = name;
    }

    protected abstract int getClicksOverride();
    protected abstract String getMessagePrefix();
    protected abstract List<RestrictionControl<?>> getRestrictors();
    protected abstract Optional<T> makeState(@NotNull ContainerLoadedEvent event);
    protected abstract void onStateLoaded(@NotNull Optional<T> loaded);
    protected abstract void handleSlotClicked(@NotNull SlotInteractionEvent event);


    @Subscription(inherited = true)
    @OnlyWhenEnabled
    @OnlyOnSkyBlock
    public final void onScreenInitialized(@NotNull ScreenInitializedEvent event) {
        resetState();
    }

    // Subscribes to the local SlotInteractionEvent rather than SkyblockAPI's mouse-only
    // SlotClickEvent so keyboard-driven interactions (hotbar number keys, drop key, ...) are also
    // gated — the whole point of the restriction is to prevent accidental irreversible sells.
    @Subscription(inherited = true)
    @OnlyWhenEnabled
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(useConstraintsInterface = true)
    public final void onSlotClicked(@NotNull SlotInteractionEvent event) {
        // Restriction helpers only operate on container slots; player-inventory indices (0–35)
        // overlap container indices and are never restricted.
        if (event.isInPlayerInventory()) return;

        handleSlotClicked(event);
    }

    @Subscription(inherited = true)
    @OnlyWhenEnabled
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(useConstraintsInterface = true)
    public final void onContainerLoaded(@NotNull ContainerLoadedEvent event) {
        state = makeState(event);
        onStateLoaded(state);
    }

    // Bazaar restriction helpers only operate on container slots and never on player inventory.
    @Override
    public final EnumSet<ModifierSource> getModifierSources() {
        return CONTAINER_ONLY_SOURCES;
    }

    @Override
    public boolean isDebugEnabled() {
        return isDebugTooltipEnabled();
    }

    @Override
    public ModifyIndicator.IndicatorPlacement indicatorPlacement() {
        return ModifyIndicator.IndicatorPlacement.AT_MODIFICATION;
    }

    protected @NotNull Result applySafetyClicksLore(@NotNull List<Component> lore, int remaining) {
        if (remaining <= 0) return Result.UNMODIFIED;

        return withMerger(lore, merger -> {
            if (merger.canRead()) merger.copy(); // item name

            merger.add(withAtModificationIndicator(
                    Component.literal("Safety clicks remaining: " + remaining)
                            .withStyle(style -> style
                                    .withColor(ChatFormatting.YELLOW)
                                    .withItalic(false)
                                    .withBold(false))));
            merger.add(Component.literal(""));

            return Result.HANDLED;
        });
    }

    protected @NotNull Optional<DataComponentPatch> safetyClicksPatch(int remaining) {
        if (remaining <= 0) return Optional.empty();

        return Optional.of(DataComponentPatch.builder()
                .set(CustomDataComponents.CUSTOM_SIZE, String.valueOf(remaining))
                .build());
    }

    protected @NotNull Result appendRestrictionDebugTooltip(
            @NotNull List<Component> tooltip,
            boolean restricted,
            int clicks,
            @Nullable List<RestrictionControl<?>> triggeredRestrictors) {
        int threshold = getClicksOverride();
        boolean blocked = restricted && clicks < threshold;
        boolean overridden = restricted && clicks >= threshold;

        String status = blocked
                ? name + ": blocking (" + clicks + "/" + threshold + ")"
                : overridden
                ? name + ": overridden (" + clicks + "/" + threshold + ")"
                : name + ": clear";

        boolean expanded = DebuggableItemModifier.isAltDown();

        tooltip.add(Component.empty());
        tooltip.add(DebuggableItemModifier.debugHeader(status, expanded));

        if (expanded && triggeredRestrictors != null) {
            if (triggeredRestrictors.isEmpty()) {
                tooltip.add(DebuggableItemModifier.debugLine("Rules", "none"));
            } else {
                for (RestrictionControl<?> control : triggeredRestrictors) {
                    tooltip.add(DebuggableItemModifier.debugLine("Rule", control.describeRule()));
                }
            }
        }

        return Result.HANDLED;
    }

    protected @NotNull String formatMessage(@NotNull List<RestrictionControl<?>> triggeredRestrictors, int remaining) {
        StringBuilder message = new StringBuilder(getMessagePrefix());

        for (RestrictionControl<?> control : triggeredRestrictors) {
            message.append(" ").append(control.describeRule());
        }

        message.append(" (Safety Clicks Left: ").append(remaining).append(")");
        return message.toString();
    }

    protected @NotNull List<RestrictionControl<?>> collectOtherItemsTriggered(@NotNull SellableItemList.OtherItems otherItems) {
        return getRestrictors().stream()
                .filter(control -> control instanceof DoubleRestrictionControl doubleControl && switch (doubleControl.getRule()) {
                    case PRICE -> otherItems.totalValue() > doubleControl.getAmount();
                    case VOLUME -> otherItems.volume() > doubleControl.getAmount();
                })
                .toList();
    }

    protected @NotNull Optional<Slot> findContainerSlot(@NotNull ItemStack stack, @Nullable ScreenContext context) {
        var resolvedContext = context != null ? context : ScreenManager.getInstance().currentOrNull();
        if (resolvedContext == null) return Optional.empty();

        var screen = resolvedContext.as(AbstractContainerScreen.class);
        if (screen.isEmpty()) return Optional.empty();

        for (Slot slot : screen.get().getMenu().slots) {
            if (slot.container instanceof Inventory) continue;

            ItemStack original = slot.getItem();
            ItemStack visual = VisualItemAccessorKt.getVisualItem(original);

            if (original == stack || (visual != null && visual == stack)) {
                return Optional.of(slot);
            }
        }

        return Optional.empty();
    }

    protected void retriggerSlotModifier(@NotNull Slot slot) {
        // Restriction helpers only operate on container slots (never player inventory).
        if (slot.container instanceof Inventory) return;

        var context = ScreenManager.getInstance().currentOrNull();
        if (context == null) return;

        ItemStack stack = slot.getItem();
        if (stack == null || stack.isEmpty()) return;

        ItemModifiers.clear(stack);
        ItemModifiers.tryModify(stack, ModifierSource.CONTAINER, context, slot);
    }
}
