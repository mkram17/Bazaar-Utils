package com.github.mkram17.bazaarutils.utils.minecraft.gui.sign;

import com.github.mkram17.bazaarutils.events.minecraft.SignOpenEvent;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import org.jetbrains.annotations.NotNull;

/** Same-package test bridge into existing package-private {@link SignManager} hooks. */
public final class SignManagerTestBridge {
    private SignManagerTestBridge() {}

    public static void dispatch(@NotNull SignOpenEvent event, @NotNull ScreenContext context) {
        SignManager.dispatch(event, context);
    }

    public static void clearPending() {
        SignManager.clearPending();
    }
}
