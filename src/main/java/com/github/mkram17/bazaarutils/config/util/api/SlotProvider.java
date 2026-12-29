package com.github.mkram17.bazaarutils.config.util.api;

import net.minecraft.world.item.ItemStackTemplate;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@FunctionalInterface
public interface SlotProvider {
    default @Nullable ItemStackTemplate getTemplate(int slotIndex) {
        return getTemplate(slotIndex, -1);
    }

    @Nullable ItemStackTemplate getTemplate(int slotIndex, int selectedSlotIndex);
}
