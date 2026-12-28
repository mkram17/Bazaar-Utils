package com.github.mkram17.bazaarutils.utils.minecraft.item.modifier;

import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.Result;
import com.github.mkram17.bazaarutils.utils.ScreenConstrained;
import com.github.mkram17.bazaarutils.utils.ToggleableFeature;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.NotNull;

import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;

// Adapted from https://github.com/meowdding/SkyOcean/blob/main/src/main/kotlin/me/owdding/skyocean/features/item/modifier/ItemModifier.kt

/**
 * @see Result
 */
public interface AbstractItemModifier extends ToggleableFeature, ScreenConstrained {
    enum ModifierSource {
        CONTAINER,
        PLAYER_INVENTORY,
        EQUIPMENT,
        HOTBAR;

        public static final EnumSet<ModifierSource> ALL = EnumSet.allOf(ModifierSource.class);
    }

    /**
     * @see Priority
     */
    default int getPriority() {
        return Priority.NORMAL;
    }

    default @NotNull Collection<ModifierSource> getModifierSources() {
        return ModifierSource.ALL;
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

    default @NotNull Optional<Integer> borderColor(@NotNull ItemStack stack, @Nullable Slot slot) {
        return Optional.empty();
    }

    default @NotNull Optional<Integer> backgroundColor(@NotNull ItemStack stack, @Nullable Slot slot) {
        return Optional.empty();
    }

    default @NotNull Optional<Integer> foregroundColor(@NotNull ItemStack stack, @Nullable Slot slot) {
        return Optional.empty();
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

    default @NotNull Result onClick(@NotNull ItemStack stack, int button, @Nullable Slot slot, @Nullable ScreenContext context) {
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
}