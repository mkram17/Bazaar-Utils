package com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets;

import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.lifecycle.OnRegisterHudWidgets;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.mixins.accessors.AbstractContainerScreenAccessor;
import com.github.mkram17.bazaarutils.mixins.accessors.ScreenAccessor;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Optional;

@NullMarked
@BazaarUtilsModule
public class WidgetManager {

    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(WidgetManager.class);

    private static @Nullable Screen activeScreen;

    public record ScreenWidgetDimensions(int x, int y, int backgroundWidth) {}

    @Subscription
    private void onScreenChange(ScreenChangeEvent.Post event) {
        Screen oldScreen = event.getOldScreen();
        if (oldScreen != null) {
            if (activeScreen == oldScreen) {
                activeScreen = null;
            }
            removeWidgetsFrom(oldScreen);
        }

        // ContainerScreen waits for ContainerLoadedEvent; adding here causes a flash.
        Screen next = event.getNewScreen();
        if (next == null || next instanceof ContainerScreen) return;

        mountWidgets(next);
    }

    @Subscription(priority = Priority.LOW)
    private void onContainerLoaded(ContainerLoadedEvent event) {
        mountWidgets(event.getScreen());
    }

    /** Rebuilds all BazaarUtils HUD widgets on the currently mounted screen, if one is open. */
    public static void refresh() {
        Screen screen = activeScreen;
        if (screen == null) return;

        mountWidgets(screen);
    }

    private static void mountWidgets(Screen screen) {
        if (!(screen instanceof ScreenAccessor accessor)) return;

        activeScreen = screen;
        removeWidgetsFrom(screen);

        List<AbstractWidget> widgets = OnRegisterHudWidgets.materializeWidgets();
        if (!widgets.isEmpty()) {
            widgets.forEach(accessor::bazaarutils$addRenderableWidget);
        }
    }

    private static void removeWidgetsFrom(Screen screen) {
        if (!(screen instanceof ScreenAccessor accessor)) return;

        screen.children().stream()
                .filter(BazaarUtilsWidget.class::isInstance)
                .toList()
                .forEach(accessor::bazaarutils$removeWidget);
    }

    public static Optional<ScreenWidgetDimensions> getScreenDimensions(ScreenType... required) {
        if (!(Minecraft.getInstance().gui.screen() instanceof AbstractContainerScreenAccessor screen)) {
            return Optional.empty();
        }

        if (!ScreenManager.getInstance().isCurrent(required)) {
            return Optional.empty();
        }

        int x = screen.bazaarutils$getLeftPos();
        int y = screen.bazaarutils$getTopPos();
        int backgroundWidth = screen.bazaarutils$getImageWidth();

        if (backgroundWidth <= 0) {
            LOG.debug("BackgroundWidth not yet initialized for {}", ContainerManager.getTitle());
        }

        return Optional.of(new ScreenWidgetDimensions(x, y, backgroundWidth));
    }
}
