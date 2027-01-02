package com.github.mkram17.bazaarutils.config.util.api;

import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.NullMarked;

@NullMarked
@FunctionalInterface
public interface SlotProvider {
    default ItemStack getStack(int slotIndex) {
        return getStack(slotIndex, -1);
    }

    ItemStack getStack(int slotIndex, int selectedSlotIndex);
}
