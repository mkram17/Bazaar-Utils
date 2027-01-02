package com.github.mkram17.bazaarutils.mixins.events;

import com.github.mkram17.bazaarutils.events.minecraft.ContainerActionDispatcher;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Intercepts screen-level container clicks on {@link AbstractContainerScreen} and routes them
 * through {@link ContainerActionDispatcher} for {@code ContainerActionEvent.Pre} cancellation
 * and action remapping.
 *
 * <p>The {@code ordinal = 0} {@code slotClicked} call inside {@code mouseReleased} is vanilla's
 * shift-double-click burst loop; wrapping it tags those synthetic clicks so listeners can
 * distinguish burst moves from direct user clicks.
 *
 * @see MultiPlayerGameModeMixin
 */
@NullMarked
@Mixin(AbstractContainerScreen.class)
public abstract class AbstractContainerScreenMixin {

    @WrapOperation(
            method = "mouseReleased(Lnet/minecraft/client/input/MouseButtonEvent;)Z",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/inventory/AbstractContainerScreen;slotClicked(Lnet/minecraft/world/inventory/Slot;IILnet/minecraft/world/inventory/ContainerInput;)V",
                    ordinal = 0
            )
    )
    private void bazaarutils$onShiftDoubleClickBurst(
            AbstractContainerScreen<?> instance,
            @Nullable Slot slot,
            int slotId,
            int buttonNum,
            ContainerInput containerInput,
            Operation<@Nullable Void> original) {
        ContainerActionDispatcher.inDoubleClickBurst(() -> original.call(instance, slot, slotId, buttonNum, containerInput));
    }

    @WrapMethod(method = "slotClicked(Lnet/minecraft/world/inventory/Slot;IILnet/minecraft/world/inventory/ContainerInput;)V")
    private void bazaarutils$onSlotClicked(
            @Nullable Slot slot,
            int slotId,
            int buttonNum,
            ContainerInput containerInput,
            Operation<@Nullable Void> original) {
        AbstractContainerScreen<?> screen = (AbstractContainerScreen<?>) (Object) this;

        ContainerActionDispatcher.handleScreenClick(screen, slot, slotId, buttonNum, containerInput, interaction ->
                original.call(
                        interaction.slot(),
                        interaction.slotId(),
                        interaction.action().buttonNum(),
                        interaction.action().containerInput()));
    }
}
