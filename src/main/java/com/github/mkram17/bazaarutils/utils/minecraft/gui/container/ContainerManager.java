package com.github.mkram17.bazaarutils.utils.minecraft.gui.container;

import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.utils.minecraft.TickScheduler;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.SlotLookup;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import lombok.Getter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.inventory.AbstractContainerMenu;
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

    public static @NotNull ItemInfo getContainerItem(int chestSlot) {
        return getContainer()
                .map(container -> SlotLookup.getInventoryItem(container, chestSlot))
                .orElse(ItemInfo.empty(chestSlot));
    }

    public static @NotNull Optional<Integer> getContainerSlotOf(@NotNull ItemStack wanted) {
        return getContainer()
                .flatMap(container -> SlotLookup.getInventorySlotFromItemStack(container, wanted));
    }

    /** Clicks after one tick using the captured container ID; callers must guard screen changes. */
    public static void clickSlot(int slotIndex, int button) {
        Optional<AbstractContainerMenu> menu = ScreenManager.getMenu(AbstractContainerMenu.class);

        Minecraft client = Minecraft.getInstance();
        MultiPlayerGameMode interactionManager = client.gameMode;

        LocalPlayer player = client.player;

        if (interactionManager == null || player == null || menu.isEmpty()) return;

        int syncId = menu.get().containerId;

        TickScheduler.schedule(1, () ->
                interactionManager.handleContainerInput(syncId, slotIndex, button, ContainerInput.PICKUP, player)
        );
    }
}