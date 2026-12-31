package com.github.mkram17.bazaarutils.utils.minecraft.item.modifier;

import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.Result;
import com.github.mkram17.bazaarutils.core.ScreenConstrained;
import com.github.mkram17.bazaarutils.core.ToggleableFeature;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerActionEvent;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

// Adapted from https://github.com/meowdding/SkyOcean/blob/main/src/main/kotlin/me/owdding/skyocean/features/item/modifier/ItemModifier.kt

/**
 * @see Result
 */
public interface AbstractItemModifier extends ToggleableFeature, ScreenConstrained {
    /**
     * @see Priority
     */
    default int getPriority() {
        return Priority.NORMAL;
    }

    default @NotNull Collection<SlotZone> getSlotZones() {
        return SlotZone.SLOTS;
    }

    boolean appliesTo(@NotNull ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context);

    default @NotNull Optional<Item> itemOverride(@NotNull ItemStack stack, @Nullable Slot slot) {
        return Optional.empty();
    }

    default @NotNull Optional<ItemStack> stackOverride(@NotNull ItemStack stack, @Nullable Slot slot) {
        return Optional.empty();
    }

    default @NotNull Optional<ItemStack> backgroundItem(@NotNull ItemStack stack, @Nullable Slot slot) {
        return Optional.empty();
    }

    default @NotNull Optional<Component> nameOverride(@NotNull ItemStack stack, @Nullable Slot slot) {
        return Optional.empty();
    }

    default @NotNull Optional<Component> itemCountOverride(@NotNull ItemStack stack, @Nullable Slot slot) {
        return Optional.empty();
    }

    default @NotNull OptionalInt borderColor(@NotNull ItemStack stack, @Nullable Slot slot) {
        return OptionalInt.empty();
    }

    default @NotNull OptionalInt backgroundColor(@NotNull ItemStack stack, @Nullable Slot slot) {
        return OptionalInt.empty();
    }

    default @NotNull OptionalInt foregroundColor(@NotNull ItemStack stack, @Nullable Slot slot) {
        return OptionalInt.empty();
    }

    default @NotNull Optional<DataComponentPatch> patchComponents(@NotNull ItemStack stack, @Nullable Slot slot) {
        return Optional.empty();
    }

    default @NotNull Result appendComponents(
            @NotNull ItemStack stack,
            @NotNull List<ClientTooltipComponent> components,
            @Nullable Slot slot,
            @Nullable ScreenContext context
    ) {
        return Result.UNMODIFIED;
    }

    default @NotNull Result modifyLore(
            @NotNull ItemStack stack,
            @NotNull List<Component> lore,
            @Nullable Result previous,
            @Nullable Slot slot,
            @Nullable ScreenContext context
    ) {
        return Result.UNMODIFIED;
    }

    /**
     * Declares where this modifier prefers the indicator to be stamped when the
     * global config is {@link ModifyIndicator#AT_MODIFICATION}.
     */
    default @NotNull ModifyIndicator.IndicatorPlacement indicatorPlacement() {
        return ModifyIndicator.IndicatorPlacement.LORE_LINE;
    }

    default @NotNull Result onClick(@NotNull ItemStack stack, @NotNull ContainerActionEvent.Pre event) {
        return Result.UNMODIFIED;
    }
}
