package com.github.mkram17.bazaarutils.mixins.accessors;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Exposes protected layout coordinates and {@code slotClicked} on {@link AbstractContainerScreen}
 * for {@code WidgetManager} positioning and programmatic clicks via {@code ContainerActionDispatcher}.
 */
@NullMarked
@Mixin(AbstractContainerScreen.class)
public interface AbstractContainerScreenAccessor {
    @Accessor("imageWidth")
    int bazaarutils$getImageWidth();

    @Accessor("leftPos")
    int bazaarutils$getLeftPos();

    @Accessor("topPos")
    int bazaarutils$getTopPos();

    @Accessor("hoveredSlot")
    @Nullable Slot bazaarutils$getHoveredSlot();

    @Invoker("slotClicked")
    void bazaarutils$invokeSlotClicked(@Nullable Slot slot, int slotId, int button, ContainerInput actionType);
}
