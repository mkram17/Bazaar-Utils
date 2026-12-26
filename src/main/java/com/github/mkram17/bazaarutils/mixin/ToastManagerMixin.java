package com.github.mkram17.bazaarutils.mixin;

import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastBanner;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.gui.components.toasts.ToastManager;
import net.minecraft.client.sounds.SoundManager;
import org.apache.commons.lang3.mutable.MutableBoolean;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.jetbrains.annotations.NotNull;

@Mixin(ToastManager.class)
public abstract class ToastManagerMixin {

    @WrapWithCondition(
            method = "lambda$update$0",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/components/toasts/Toast$Visibility;playSound(Lnet/minecraft/client/sounds/SoundManager;)V"
            )
    )
    private boolean bazaarutils$shouldPlayToastSound(
            @NotNull Toast.Visibility visibility,
            @NotNull SoundManager soundManager,
            @NotNull MutableBoolean soundPlayed,
            @Coerce @NotNull Object instance
    ) {
        if (instance instanceof AccessorToastInstance accessor
                && accessor.bazaarutils$getToast() instanceof ToastBanner banner) {
            return banner.playVanillaSound();
        }
        return true;
    }
}
