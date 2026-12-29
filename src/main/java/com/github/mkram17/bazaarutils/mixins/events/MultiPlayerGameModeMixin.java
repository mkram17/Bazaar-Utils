package com.github.mkram17.bazaarutils.mixins.events;

import com.github.mkram17.bazaarutils.events.minecraft.ContainerActionDispatcher;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Observes {@link MultiPlayerGameMode#handleContainerInput} right before vanilla mutates slots
 * and sends the click packet, firing read-only {@code ContainerActionEvent.Post}.
 *
 * <p>Pairs with {@link AbstractContainerScreenMixin}: clicks that bypass
 * {@code AbstractContainerScreen#slotClicked} (e.g. external mods or fallback programmatic
 * dispatches) are still observed here and tagged with their {@code InteractionSource}.
 */
@Mixin(MultiPlayerGameMode.class)
public abstract class MultiPlayerGameModeMixin {

    @Inject(
            method = "handleContainerInput(IIILnet/minecraft/world/inventory/ContainerInput;Lnet/minecraft/world/entity/player/Player;)V",
            at = @At("HEAD")
    )
    private void bazaarutils$onHandleContainerInput(
            int containerId,
            int slotNum,
            int buttonNum,
            @NotNull ContainerInput containerInput,
            @NotNull Player player,
            @NotNull CallbackInfo ci) {
        ContainerActionDispatcher.handleContainerInput(containerId, slotNum, buttonNum, containerInput, player);
    }
}
