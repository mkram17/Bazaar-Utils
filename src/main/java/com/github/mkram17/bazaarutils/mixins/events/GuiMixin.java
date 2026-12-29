package com.github.mkram17.bazaarutils.mixins.events;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fires {@link ScreenChangeEvent.Pre} and {@link ScreenChangeEvent.Post} around {@link Gui#setScreen}.
 */
@Mixin(Gui.class)
public abstract class GuiMixin {

    @Shadow
    @Nullable
    private Screen screen;

    @Inject(method = "setScreen", at = @At("HEAD"))
    private void bazaarutils$setScreenPre(
            @Nullable Screen newScreen,
            @NotNull CallbackInfo ci,
            @Share("oldScreen") @NotNull LocalRef<Screen> oldScreenRef) {
        oldScreenRef.set(this.screen);
        new ScreenChangeEvent.Pre(this.screen, newScreen).post(BazaarUtils.EVENT_BUS);
    }

    @Inject(method = "setScreen", at = @At("RETURN"))
    private void bazaarutils$setScreenPost(
            @Nullable Screen newScreen,
            @NotNull CallbackInfo ci,
            @Share("oldScreen") @NotNull LocalRef<Screen> oldScreenRef) {
        new ScreenChangeEvent.Post(oldScreenRef.get(), newScreen).post(BazaarUtils.EVENT_BUS);
    }
}
