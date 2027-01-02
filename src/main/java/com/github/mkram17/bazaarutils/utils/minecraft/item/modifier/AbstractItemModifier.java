package com.github.mkram17.bazaarutils.utils.minecraft.item.modifier;

import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.Result;
import com.github.mkram17.bazaarutils.core.ScreenConstrained;
import com.github.mkram17.bazaarutils.core.ToggleableFeature;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerActionEvent;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;

import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

// Adapted from https://github.com/meowdding/SkyOcean/blob/main/src/main/kotlin/me/owdding/skyocean/features/item/modifier/ItemModifier.kt

/**
 * @see Result
 */
@NullMarked
public interface AbstractItemModifier extends ToggleableFeature, ScreenConstrained {
    /**
     * @see Priority
     */
    default int getPriority() {
        return Priority.NORMAL;
    }

    default Collection<SlotZone> getSlotZones() {
        return SlotZone.SLOTS;
    }

    boolean appliesTo(ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context);

    default Optional<Item> itemOverride(ItemStack stack, @Nullable Slot slot) {
        return Optional.empty();
    }

    default Optional<ItemStack> stackOverride(ItemStack stack, @Nullable Slot slot) {
        return Optional.empty();
    }

    default Optional<ItemStack> backgroundItem(ItemStack stack, @Nullable Slot slot) {
        return Optional.empty();
    }

    default Optional<Component> nameOverride(ItemStack stack, @Nullable Slot slot) {
        return Optional.empty();
    }

    default Optional<Component> itemCountOverride(ItemStack stack, @Nullable Slot slot) {
        return Optional.empty();
    }

    default OptionalInt borderColor(ItemStack stack, @Nullable Slot slot) {
        return OptionalInt.empty();
    }

    default OptionalInt backgroundColor(ItemStack stack, @Nullable Slot slot) {
        return OptionalInt.empty();
    }

    default OptionalInt foregroundColor(ItemStack stack, @Nullable Slot slot) {
        return OptionalInt.empty();
    }

    default Optional<DataComponentPatch> patchComponents(ItemStack stack, @Nullable Slot slot) {
        return Optional.empty();
    }

    default Result appendComponents(
            ItemStack stack,
            List<ClientTooltipComponent> components,
            @Nullable Slot slot,
            @Nullable ScreenContext context
    ) {
        return Result.UNMODIFIED;
    }

    default Result modifyLore(
            ItemStack stack,
            List<Component> lore,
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
    default ModifyIndicator.IndicatorPlacement indicatorPlacement() {
        return ModifyIndicator.IndicatorPlacement.LORE_LINE;
    }

    default Result onClick(ItemStack stack, ContainerActionEvent.Pre event) {
        return Result.UNMODIFIED;
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    /** Registers an {@link AbstractItemModifier} class, field, or factory method with {@code ItemModifiers}. */
    @BazaarUtilsBinding(contract = AbstractItemModifier.class)
    @Target({ElementType.TYPE, ElementType.FIELD, ElementType.METHOD})
    @Retention(RetentionPolicy.CLASS)
    @interface Modifier {
        int priority() default 0;
    }
}
