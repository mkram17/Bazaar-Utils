package com.github.mkram17.bazaarutils.utils.minecraft.gui;

import net.minecraft.client.gui.screens.Screen;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Optional;

@NullMarked
public final class ScreenContext {
    private final Screen screen;

    private final @Nullable ScreenType type;

    public ScreenContext(Screen screen, @Nullable ScreenType type) {
        this.screen = screen;
        this.type = type;
    }

    public Screen screen() {
        return screen;
    }

    public String id() {
        return idOf(screen);
    }

    public static String idOf(Screen screen) {
        return String.format("%08x", System.identityHashCode(screen));
    }

    public Optional<ScreenType> type() {
        return Optional.ofNullable(type);
    }

    public boolean is(ScreenType wanted) {
        if (type == null) return false;

        return wanted.includes(type);
    }

    public <T extends Screen> Optional<T> as(Class<T> type) {
        return type.isInstance(screen)
                ? Optional.of(type.cast(screen))
                : Optional.empty();
    }

    public <T extends Screen> Optional<T> asIf(ScreenType wanted, Class<T> screenClass) {
        if (!is(wanted)) return Optional.empty();

        return as(screenClass);
    }

    public boolean isAnyOf(ScreenType... wanted) {
        if (type == null) return false;

        for (ScreenType w : wanted) {
            if (is(w)) return true;
        }

        return false;
    }
}
