package com.github.mkram17.bazaarutils.mixins.compat.resourcefulconfig;

import com.teamresourceful.resourcefulconfig.api.types.entries.Observable;
import com.teamresourceful.resourcefulconfig.client.ConfigScreen;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.jetbrains.annotations.NotNull;

/**
 * Refreshes an open ResourcefulConfig {@link ConfigScreen} whenever an {@link Observable} value changes.
 */
@Mixin(value = Observable.class, remap = false)
public abstract class ObservableConfigRefreshMixin {

    @Inject(method = "accept", at = @At("TAIL"))
    private void bazaarutils$onAccept(@NotNull Object value, @NotNull CallbackInfo ci) {
        Minecraft client = Minecraft.getInstance();
        // Config loads during Fabric client init before Minecraft.gui is constructed.
        if (client == null || client.gui == null) return;

        Runnable refresh = () -> {
            if (client.gui.screen() instanceof ConfigScreen configScreen) {
                configScreen.updateOptions();
            }
        };

        if (client.isSameThread()) refresh.run();
        else client.execute(refresh);
    }
}
