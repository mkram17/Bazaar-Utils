package com.github.mkram17.bazaarutils.events.minecraft;

import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenScoped;

import lombok.Getter;
import net.minecraft.client.gui.screens.inventory.SignEditScreen;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.SkyBlockEvent;

/**
 * Posted once a {@link SignEditScreen} has opened and finished initialization (immediately after
 * {@link ScreenChangeEvent.Post}); excludes hanging sign screens and window-resize re-inits.
 *
 * @see SignEditScreen
 * @see com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager
 */
@NullMarked
public final class SignOpenEvent extends SkyBlockEvent implements ScreenScoped {
    @Getter
    private final SignEditScreen screen;

    private final @Nullable ScreenContext screenContext;

    public SignOpenEvent(SignEditScreen screen, @Nullable ScreenContext screenContext) {
        this.screen = screen;
        this.screenContext = screenContext;
    }

    public SignOpenEvent(SignEditScreen screen) {
        this(screen, null);
    }

    @Override
    public @Nullable ScreenContext getScreenContext() {
        return screenContext;
    }
}
