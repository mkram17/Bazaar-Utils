package com.github.mkram17.bazaarutils.utils.minecraft;

import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;

/**
 * Encapsulates lightweight UI metadata for an item shown in the Bazaar orders screen,
 * such as the originating slot index and the rendered {@link ItemStack}.
 */
public record ItemInfo(@NotNull Integer slotIndex, @NotNull ItemStack itemStack) {
    public static @NotNull ItemInfo empty(int slotIndex) {
        return new ItemInfo(slotIndex, ItemStack.EMPTY);
    }

    public boolean isEmpty() {
        return this.itemStack.isEmpty();
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof ItemInfo(Integer index, ItemStack stack))) {
            return false;
        }

        return this.slotIndex.equals(index) && ItemStack.matches(this.itemStack, stack);
    }

    @Override
    public int hashCode() {
        int stackHash = this.itemStack.isEmpty()
                ? 0
                : 31 * this.itemStack.getCount() + ItemStack.hashItemAndComponents(this.itemStack);
        return 31 * this.slotIndex.hashCode() + stackHash;
    }
}
