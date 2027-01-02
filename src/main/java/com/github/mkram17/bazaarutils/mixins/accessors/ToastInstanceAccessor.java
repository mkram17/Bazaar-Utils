package com.github.mkram17.bazaarutils.mixins.accessors;

import net.minecraft.client.gui.components.toasts.Toast;
import org.jspecify.annotations.NullMarked;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Exposes the backing {@link Toast} on package-private {@code ToastManager$ToastInstance}
 * so {@code ToastManagerMixin} can inspect {@code ToastBanner} sound preferences.
 */
@NullMarked
@Mixin(targets = "net.minecraft.client.gui.components.toasts.ToastManager$ToastInstance")
public interface ToastInstanceAccessor {
    @Accessor("toast")
    Toast bazaarutils$getToast();
}
