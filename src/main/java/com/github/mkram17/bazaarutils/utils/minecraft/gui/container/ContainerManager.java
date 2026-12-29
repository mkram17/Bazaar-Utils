package com.github.mkram17.bazaarutils.utils.minecraft.gui.container;

import com.github.mkram17.bazaarutils.events.minecraft.ContainerActionDispatcher;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedHandler;
import com.github.mkram17.bazaarutils.utils.minecraft.TickScheduler;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;

import lombok.Getter;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.Slot;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

/** Last loaded chest state; may remain stale after the screen closes. */
@NullMarked
public class ContainerManager {
    private static @Nullable AbstractContainerScreen<ChestMenu> screen = null;

    private static @Nullable Container container = null;

    private static @Nullable String title = null;

    private static @Nullable Component titleComponent = null;

    /** Live top-container slots from the last loaded chest screen (mutated by local {@link ContainerAction}s). */
    @Getter
    private static List<Slot> liveContainerSlots = List.of();

    /** Live player-inventory slots from the last loaded chest screen. */
    @Getter
    private static List<Slot> livePlayerSlots = List.of();

    public static void onContainerLoaded(ContainerLoadedEvent event) {
        screen = event.getScreen();
        container = event.getContainer();
        title = event.getTitle();
        titleComponent = event.getTitleComponent();
        liveContainerSlots = event.getLiveContainerSlots();
        livePlayerSlots = event.getLivePlayerSlots();
    }

    public static Optional<Container> getContainer() {
        return Optional.ofNullable(container);
    }

    public static Optional<String> getTitle() {
        return Optional.ofNullable(title);
    }

    public static Optional<Component> getTitleComponent() {
        return Optional.ofNullable(titleComponent);
    }

    public static Optional<AbstractContainerScreen<ChestMenu>> getScreen() {
        return Optional.ofNullable(screen);
    }

    public static int getContainerSize() {
        return container != null ? container.getContainerSize() : -1;
    }

    /**
     * Returns the live S2C server-authoritative container for {@code menu} when populated, falling
     * back to {@link ChestMenu#getContainer()} for menus that have not received S2C updates.
     */
    public static Container authoritative(ChestMenu menu) {
        Container authoritative = ContainerLoadedHandler.authoritativeContainer(menu);
        return authoritative != null ? authoritative : menu.getContainer();
    }

    /**
     * Returns the latest server-sent {@code stateId} observed for {@code menu}, or empty if no S2C
     * top-container update has been recorded yet.
     */
    public static OptionalInt stateId(ChestMenu menu) {
        return ContainerLoadedHandler.stateId(menu);
    }

    /**
     * Returns the monotonic count of S2C top-container updates applied to {@code menu}, or
     * {@code 0} if none have been observed yet.
     */
    public static long revision(ChestMenu menu) {
        return ContainerLoadedHandler.revision(menu);
    }

    /** Left-clicks {@code slotIndex} after one tick using {@link #interact(int, ContainerAction)}. */
    public static void leftClick(int slotIndex) {
        interact(slotIndex, ContainerAction.LEFT);
    }

    /**
     * Dispatches {@code action} against {@code slotIndex} after one tick via
     * {@link ContainerActionDispatcher#dispatchProgrammatic(int, int, ContainerAction)}.
     */
    public static void interact(int slotIndex, ContainerAction action) {
        Optional<AbstractContainerMenu> menuOpt = ScreenManager.getMenu(AbstractContainerMenu.class);
        if (menuOpt.isEmpty()) return;

        int expectedContainerId = menuOpt.get().containerId;
        TickScheduler.schedule(1, () -> ContainerActionDispatcher.dispatchProgrammatic(expectedContainerId, slotIndex, action));
    }
}
