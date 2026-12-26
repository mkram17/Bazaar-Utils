package com.github.mkram17.bazaarutils.mixin;

import net.minecraft.client.gui.components.toasts.Toast;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "net.minecraft.client.gui.components.toasts.ToastManager$ToastInstance")
public interface AccessorToastInstance {
    @Accessor("toast")
    Toast bazaarutils$getToast();
}
