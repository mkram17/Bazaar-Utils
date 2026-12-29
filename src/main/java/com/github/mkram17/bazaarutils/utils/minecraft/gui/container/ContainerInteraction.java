package com.github.mkram17.bazaarutils.utils.minecraft.gui.container;

import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;

import net.minecraft.world.Container;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Optional;
import java.util.OptionalInt;

/**
 * Pure immutable snapshot of a container interaction (target slot identity, {@link SlotZone},
 * {@link ContainerAction}, dispatch {@link InteractionSource}, double-click-burst flag, and
 * snapshotted {@link ItemStack}).
 *
 * <p>When constructed with a {@link ChestMenu} for a {@link SlotZone#TOP_CONTAINER} slot,
 * {@link #item()} is resolved from {@link ContainerManager#authoritative(ChestMenu)} so rapid
 * interactions before a server reply still match against server-authoritative items rather than
 * locally mutated {@link Slot#getItem()}.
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
        boolean doubleClickBurst,
        ItemStack item
) {
    public ContainerInteraction(
            @Nullable Slot slot,
            int slotId,
            SlotZone zone,
            ContainerAction action,
            InteractionSource source,
            boolean doubleClickBurst) {
        this(slot, slotId, zone, action, source, doubleClickBurst, resolveItem(null, slot, zone));
    }

    public static ContainerInteraction of(
            @Nullable Slot slot,
            int slotId,
            ContainerAction action,
            InteractionSource source,
            boolean doubleClickBurst) {
        return of(null, slot, slotId, action, source, doubleClickBurst);
    }

    public static ContainerInteraction of(
            @Nullable AbstractContainerMenu menu,
            @Nullable Slot slot,
            int slotId,
            ContainerAction action,
            InteractionSource source,
            boolean doubleClickBurst) {
        SlotZone zone = SlotZone.of(slot, slotId);
        return new ContainerInteraction(slot, slotId, zone, action, source, doubleClickBurst, resolveItem(menu, slot, zone));
    }

    public OptionalInt containerSlot() {
        return slot != null ? OptionalInt.of(slot.getContainerSlot()) : OptionalInt.empty();
    }

    public Optional<ItemInfo> toItemInfo() {
        return slot != null ? Optional.of(new ItemInfo(slot.getContainerSlot(), item)) : Optional.empty();
    }

    public ContainerInteraction withAction(ContainerAction newAction) {
        return new ContainerInteraction(slot, slotId, zone, newAction, source, doubleClickBurst, item);
    }

    public ContainerInteraction withSlot(@Nullable Slot newSlot, int newSlotId) {
        return withSlot(null, newSlot, newSlotId);
    }

    public ContainerInteraction withSlot(
            @Nullable AbstractContainerMenu menu,
            @Nullable Slot newSlot,
            int newSlotId) {
        SlotZone newZone = SlotZone.of(newSlot, newSlotId);
        return new ContainerInteraction(newSlot, newSlotId, newZone, action, source, doubleClickBurst, resolveItem(menu, newSlot, newZone));
    }

    private static ItemStack resolveItem(
            @Nullable AbstractContainerMenu menu,
            @Nullable Slot slot,
            SlotZone zone) {
        if (slot == null) return ItemStack.EMPTY;

        if (zone == SlotZone.TOP_CONTAINER && menu instanceof ChestMenu chest) {
            Container authoritative = ContainerManager.authoritative(chest);

            int containerSlot = slot.getContainerSlot();
            if (containerSlot >= 0 && containerSlot < authoritative.getContainerSize()) {
                return authoritative.getItem(containerSlot);
            }
        }

        return slot.getItem();
    }
}
