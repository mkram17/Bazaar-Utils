package com.github.mkram17.bazaarutils.mixins.features;

import com.github.mkram17.bazaarutils.mixins.accessors.ToastInstanceAccessor;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastBanner;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.gui.components.toasts.ToastManager;
import net.minecraft.client.sounds.SoundManager;
import org.apache.commons.lang3.mutable.MutableBoolean;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

/**
 * Suppresses vanilla toast slide-in/out sounds for {@link ToastBanner} instances that opt out via
 * {@link ToastBanner#playVanillaSound()}.
 *
 * <p>Targets the synthetic {@code removeIf} lambda {@code lambda$update$0} inside
 * {@link ToastManager#update()}; {@code instance} uses {@link Coerce} because
 * {@code ToastManager$ToastInstance} is package-private.
 *
 * @see ToastInstanceAccessor
 */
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
            @Coerce @NotNull Object instance) {
        if (instance instanceof ToastInstanceAccessor accessor
                && accessor.bazaarutils$getToast() instanceof ToastBanner banner) {
            return banner.playVanillaSound();
        }
        return true;
    }
}
