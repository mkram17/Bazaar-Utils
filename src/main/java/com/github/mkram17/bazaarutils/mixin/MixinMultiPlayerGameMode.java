package com.github.mkram17.bazaarutils.mixin;

import com.github.mkram17.bazaarutils.events.minecraft.ContainerActionDispatcher;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.jetbrains.annotations.NotNull;

@Mixin(MultiPlayerGameMode.class)
public abstract class MixinMultiPlayerGameMode {
    @Inject(
            method = "handleContainerInput(IIILnet/minecraft/world/inventory/ContainerInput;Lnet/minecraft/world/entity/player/Player;)V",
            at = @At("HEAD")
    )
    private void onHandleContainerInput(
            int containerId,
            int slotNum,
            int buttonNum,
            @NotNull ContainerInput containerInput,
            @NotNull Player player,
            @NotNull CallbackInfo ci) {
        ContainerActionDispatcher.handleContainerInput(containerId, slotNum, buttonNum, containerInput, player);
    }
}
