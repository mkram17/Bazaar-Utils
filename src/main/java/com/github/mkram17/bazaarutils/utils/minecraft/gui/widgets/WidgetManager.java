package com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets;

import com.github.mkram17.bazaarutils.config.util.ConfigUtil;
import com.github.mkram17.bazaarutils.core.Priority;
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
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Optional;

@BazaarUtilsModule
public class WidgetManager {

    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(WidgetManager.class);

    public record ScreenWidgetDimensions(int x, int y, int backgroundWidth) {}

    @Subscription
    private void onScreenChange(@NotNull ScreenChangeEvent.Pre event) {
        if (event.getOldScreen() != null) removeWidgetsFrom(event.getOldScreen());

        // causes a flash when onContainerLoaded removes and re-adds immediately after.
        Screen next = event.getNewScreen();
        if (next == null || next instanceof ContainerScreen) return;

        addWidgetsTo(next);
    }

    @Subscription(priority = Priority.LOW)
    private void onContainerLoaded(@NotNull ContainerLoadedEvent event) {
        AbstractContainerScreen<?> screen = event.getScreen();

        removeWidgetsFrom(screen);
        addWidgetsTo(screen);
    }

    private static void addWidgetsTo(@NotNull Screen screen) {
        if (!(screen instanceof ScreenAccessor accessor)) return;

        List<AbstractWidget> widgets = ConfigUtil.getWidgets();
        if (widgets.isEmpty()) return;

        widgets.forEach(accessor::bazaarutils$addRenderableWidget);
    }

    private static void removeWidgetsFrom(@NotNull Screen screen) {
        if (!(screen instanceof ScreenAccessor accessor)) return;

        screen.children().stream()
                .filter(element -> element instanceof ItemSlotButtonWidget
                        || element instanceof TextDisplayWidget
                        || element instanceof LogoDisplayWidget)
                .toList()
                .forEach(accessor::bazaarutils$removeWidget);
    }

    public static @NotNull Optional<ScreenWidgetDimensions> getScreenDimensions(@NotNull ScreenType... required) {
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
