package com.github.mkram17.bazaarutils.mixins.events;

import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedHandler;

import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * Observes S2C-only menu mutations ({@code initializeContents} and {@code setItem}, called
 * exclusively by {@code ClientPacketListener} on the render thread) so {@link ContainerLoadedHandler}
 * maintains server-authoritative state per {@link ChestMenu} instance immune to all local client
 * {@code ContainerAction} mutations ({@code AbstractContainerMenu#doClick}).
 */
@NullMarked
@Mixin(AbstractContainerMenu.class)
public abstract class AbstractContainerMenuMixin {

    @Inject(method = "initializeContents", at = @At("TAIL"))
    private void bazaarutils$onInitializeContents(
            int stateId,
            List<ItemStack> items,
            ItemStack carried,
            CallbackInfo ci) {
        if ((Object) this instanceof ChestMenu chest) {
            ContainerLoadedHandler.onServerContents(chest, stateId, items);
        }
    }

    @Inject(method = "setItem", at = @At("TAIL"))
    private void bazaarutils$onSetItem(
            int slot,
            int stateId,
            ItemStack itemStack,
            CallbackInfo ci) {
        if ((Object) this instanceof ChestMenu chest) {
            ContainerLoadedHandler.onServerSlot(chest, slot, stateId, itemStack);
        }
    }
}
