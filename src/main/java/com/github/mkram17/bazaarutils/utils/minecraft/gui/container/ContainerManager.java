package com.github.mkram17.bazaarutils.utils.minecraft.gui.container;

import com.github.mkram17.bazaarutils.events.minecraft.ContainerActionDispatcher;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.utils.minecraft.TickScheduler;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import lombok.Getter;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.Slot;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;

/** Last loaded chest state; may remain stale after the screen closes. */
public class ContainerManager {
    @Nullable
    private static AbstractContainerScreen<ChestMenu> screen = null;

    @Nullable
    private static Container container = null;

    @Nullable
    private static String title = null;

    @Nullable
    private static Component titleComponent = null;

    @Getter
    @NotNull
    private static List<Slot> containerSlots = List.of();

    @Getter
    @NotNull
    private static List<Slot> playerSlots = List.of();

    public static void onContainerLoaded(@NotNull ContainerLoadedEvent event) {
        screen = event.getScreen();
        container = event.getContainer();
        title = event.getTitle();
        titleComponent = event.getTitleComponent();
        containerSlots = event.getContainerSlots();
        playerSlots = event.getPlayerSlots();
    }

    public static @NotNull Optional<Container> getContainer() {
        return Optional.ofNullable(container);
    }

    public static @NotNull Optional<String> getTitle() {
        return Optional.ofNullable(title);
    }

    public static @NotNull Optional<Component> getTitleComponent() {
        return Optional.ofNullable(titleComponent);
    }

    public static @NotNull Optional<AbstractContainerScreen<ChestMenu>> getScreen() {
        return Optional.ofNullable(screen);
    }

    public static int getContainerSize() {
        return container != null ? container.getContainerSize() : -1;
    }

    /** Left-clicks {@code slotIndex} after one tick using {@link #interact(int, ContainerAction)}. */
    public static void leftClick(int slotIndex) {
        interact(slotIndex, ContainerAction.LEFT);
    }

    /**
     * Dispatches {@code action} against {@code slotIndex} after one tick via
     * {@link ContainerActionDispatcher#dispatchProgrammatic(int, int, ContainerAction)}.
     */
    public static void interact(int slotIndex, @NotNull ContainerAction action) {
        Optional<AbstractContainerMenu> menuOpt = ScreenManager.getMenu(AbstractContainerMenu.class);
        if (menuOpt.isEmpty()) return;

        int expectedContainerId = menuOpt.get().containerId;
        TickScheduler.schedule(1, () ->
                ContainerActionDispatcher.dispatchProgrammatic(expectedContainerId, slotIndex, action));
    }
}
