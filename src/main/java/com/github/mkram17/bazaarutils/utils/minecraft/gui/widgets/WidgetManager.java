package com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets;

import com.github.mkram17.bazaarutils.config.util.ConfigUtil;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.mixin.AccessorAbstractContainerScreen;
import com.github.mkram17.bazaarutils.mixin.AccessorScreen;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Optional;

@Module
public class WidgetManager extends BUListener {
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
        if (!(screen instanceof AccessorScreen accessor)) return;

        List<AbstractWidget> widgets = ConfigUtil.getWidgets();
        if (widgets.isEmpty()) return;

        widgets.forEach(accessor::registerWidget);
    }

    private static void removeWidgetsFrom(@NotNull Screen screen) {
        if (!(screen instanceof AccessorScreen accessor)) return;

        accessor.getChildren().stream()
                .filter(element -> element instanceof ItemSlotButtonWidget
                        || element instanceof TextDisplayWidget
                        || element instanceof LogoDisplayWidget)
                .toList()
                .forEach(accessor::unregisterWidget);
    }

    public static @NotNull Optional<ScreenWidgetDimensions> getScreenDimensions(@NotNull ScreenType... required) {
        if (!(Minecraft.getInstance().gui.screen() instanceof AccessorAbstractContainerScreen screen)) {
            return Optional.empty();
        }

        if (!ScreenManager.getInstance().isCurrent(required)) {
            return Optional.empty();
        }

        int x = screen.getLeftPos();
        int y = screen.getTopPos();
        int backgroundWidth = screen.getImageWidth();

        if (backgroundWidth <= 0) {
            LOG.debug("BackgroundWidth not yet initialized for {}", ContainerManager.getTitle());
        }

        return Optional.of(new ScreenWidgetDimensions(x, y, backgroundWidth));
    }
}
