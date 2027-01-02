package com.github.mkram17.bazaarutils.utils.minecraft.gui.container;

import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;

import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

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
@NullMarked
public record ContainerInteraction(
        @Nullable Slot slot,
        int slotId,
        SlotZone zone,
        ContainerAction action,
        InteractionSource source,
        boolean doubleClickBurst
) {
    public static ContainerInteraction of(
            @Nullable Slot slot,
            int slotId,
            ContainerAction action,
            InteractionSource source,
            boolean doubleClickBurst) {
        return new ContainerInteraction(slot, slotId, SlotZone.of(slot, slotId), action, source, doubleClickBurst);
    }

    public ItemStack item() {
        return slot != null ? slot.getItem() : ItemStack.EMPTY;
    }

    public OptionalInt containerSlot() {
        return slot != null ? OptionalInt.of(slot.getContainerSlot()) : OptionalInt.empty();
    }

    public Optional<ItemInfo> toItemInfo() {
        return slot != null ? Optional.of(new ItemInfo(slot.getContainerSlot(), slot.getItem())) : Optional.empty();
    }

    public ContainerInteraction withAction(ContainerAction newAction) {
        return new ContainerInteraction(slot, slotId, zone, newAction, source, doubleClickBurst);
    }

    public ContainerInteraction withSlot(@Nullable Slot newSlot, int newSlotId) {
        return new ContainerInteraction(newSlot, newSlotId, SlotZone.of(newSlot, newSlotId), action, source, doubleClickBurst);
    }
}
