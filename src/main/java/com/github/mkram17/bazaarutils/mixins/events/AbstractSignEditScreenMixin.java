package com.github.mkram17.bazaarutils.mixins.events;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.events.minecraft.SignOpenEvent;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.minecraft.client.gui.screens.inventory.SignEditScreen;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fires {@link SignOpenEvent} when a {@link SignEditScreen} finishes {@code init()}.
 *
 * <p>MC 26.2 dropped {@code SignEditScreen}'s {@code init()} override, leaving {@code init()}
 * declared only on {@link AbstractSignEditScreen}. Scoped to {@link SignEditScreen} so
 * {@code HangingSignEditScreen} does not trigger the event.
 */
@Mixin(AbstractSignEditScreen.class)
public abstract class AbstractSignEditScreenMixin {

    @Inject(method = "init()V", at = @At("TAIL"))
    private void bazaarutils$onScreenInit(@NotNull CallbackInfo ci) {
        if ((Object) this instanceof SignEditScreen sign) {
            new SignOpenEvent(sign).post(BazaarUtils.EVENT_BUS);
        }
    }
}
