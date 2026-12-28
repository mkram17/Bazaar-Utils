package com.github.mkram17.bazaarutils.utils.minecraft.gui.container;

import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.OptionalInt;

/**
 * Pure immutable snapshot of a container interaction (target slot identity, {@link SlotZone},
 * {@link ContainerAction}, dispatch {@link InteractionSource}, and double-click-burst flag).
 *
 * <p>Decoupled from the event bus so layout matchers ({@code SlotTarget}, {@code SlotSpec},
 * {@code SlotRegion}) and domain helpers operate on pure interaction values with no
 * {@code events.*} dependency.
 */
public record ContainerInteraction(
        @Nullable Slot slot,
        int slotId,
        @NotNull SlotZone zone,
        @NotNull ContainerAction action,
        @NotNull InteractionSource source,
        boolean doubleClickBurst
) {
    public static @NotNull ContainerInteraction of(
            @Nullable Slot slot,
            int slotId,
            @NotNull ContainerAction action,
            @NotNull InteractionSource source,
            boolean doubleClickBurst) {
        return new ContainerInteraction(slot, slotId, SlotZone.of(slot, slotId), action, source, doubleClickBurst);
    }

    public @NotNull ItemStack item() {
        return slot != null ? slot.getItem() : ItemStack.EMPTY;
    }

    public @NotNull OptionalInt containerSlot() {
        return slot != null ? OptionalInt.of(slot.getContainerSlot()) : OptionalInt.empty();
    }

    public @NotNull Optional<ItemInfo> toItemInfo() {
        return slot != null ? Optional.of(new ItemInfo(slot.getContainerSlot(), slot.getItem())) : Optional.empty();
    }

    public @NotNull ContainerInteraction withAction(@NotNull ContainerAction newAction) {
        return new ContainerInteraction(slot, slotId, zone, newAction, source, doubleClickBurst);
    }

    public @NotNull ContainerInteraction withSlot(@Nullable Slot newSlot, int newSlotId) {
        return new ContainerInteraction(newSlot, newSlotId, SlotZone.of(newSlot, newSlotId), action, source, doubleClickBurst);
    }
}
