package com.github.mkram17.bazaarutils.events.minecraft;

import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenScoped;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenType;

import com.google.common.collect.ImmutableList;
import lombok.Getter;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.Slot;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.SkyBlockEvent;

import java.util.List;
import java.util.Optional;

/**
 * Posted once per opened {@link ChestMenu} on the client thread after same-frame server-to-client
 * (S2C) updates coalesce and the server-authoritative container passes readiness checks (non-empty
 * container, non-empty final slot, and no Hypixel {@code "Loading"} placeholders).
 *
 * <h2>Two Container Views</h2>
 * <ul>
 *   <li><strong>Server-authoritative ({@link #getContainer()}, {@link #getContainerItems()})</strong>:
 *       backed by the menu's shared S2C {@link net.minecraft.world.SimpleContainer} state
 *       (the same instance returned by
 *       {@link com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerManager#authoritative(ChestMenu)}).
 *       Updated strictly by server-to-client packets ({@code initializeContents} / {@code setItem}),
 *       never by local client container interactions ({@link com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction}
 *       via {@code AbstractContainerMenu#doClick} — clicks, quick-moves, hotbar/offhand swaps,
 *       drops, clones, pickup-all, and drags). Use this view for all parsing, state extraction, and
 *       business logic.</li>
 *   <li><strong>Live vanilla slots ({@link #getLiveContainerSlots()}, {@link #getLivePlayerSlots()})</strong>:
 *       the live {@link Slot} objects from {@link ChestMenu#slots}, backed by vanilla's mutable
 *       containers. Local {@code doClick} predictions immediately mutate or empty top slots on any
 *       client {@link com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction}.
 *       Use these only for UI coordinates ({@code slot.x}, {@code slot.y}),
 *       rendered {@link net.minecraft.world.item.ItemStack} identity (e.g. {@code ItemModifiers}),
 *       or player-inventory reads (only top chest slots are tracked in the S2C state).</li>
 * </ul>
 */
@NullMarked
@Getter
public final class ContainerLoadedEvent extends SkyBlockEvent implements ScreenScoped {
    /**
     * The container screen that is being displayed.
     */
    private final AbstractContainerScreen<ChestMenu> screen;

    private final @Nullable ScreenType type;

    /**
     * The resolved {@link ScreenType} for this container, or empty if unrecognised.
     */
    public Optional<ScreenType> getType() {
        return Optional.ofNullable(type);
    }

    /**
     * The menu's shared server-authoritative container for the top chest inventory.
     *
     * <p>Immune to all local client {@link com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction}
     * mutations ({@code doClick}); continues to reflect subsequent S2C updates for this
     * {@link ChestMenu} without re-firing {@link ContainerLoadedEvent}.
     */
    private final Container container;

    /**
     * The display name of the container with formatting codes stripped.
     */
    private final String title;

    /**
     * The title of the container as a {@link Component}, preserving formatting.
     */
    private final Component titleComponent;

    /**
     * Live top-container {@link Slot}s from {@link ChestMenu#slots} (excluding player inventory).
     *
     * <p><strong>Warning:</strong> backed by vanilla's mutable {@code ChestMenu#getContainer()} and
     * mutated locally by any client {@link com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction}
     * ({@code doClick}). Do not read {@link Slot#getItem()} from these slots for
     * parsing or state decisions; use {@link #getContainer()} or {@link #getContainerItems()} instead.
     */
    private final List<Slot> liveContainerSlots;

    /**
     * Live player-inventory {@link Slot}s within this container screen.
     *
     * <p>Player inventory slots are not part of the top-chest S2C authoritative state.
     */
    private final List<Slot> livePlayerSlots;

    /**
     * Returns an immutable list of {@link ItemInfo} entries backed by {@link #getContainer()}
     * (never by live mutable {@link Slot#getItem()}).
     *
     * <p>Indices {@code 0 ..< container.getContainerSize()} map 1:1 to top-container slot indices
     * on {@link ChestMenu}.
     */
    public ImmutableList<ItemInfo> getContainerItems() {
        int size = container.getContainerSize();

        ImmutableList.Builder<ItemInfo> builder = ImmutableList.builderWithExpectedSize(size);
        for (int i = 0; i < size; i++) {
            builder.add(new ItemInfo(i, container.getItem(i)));
        }

        return builder.build();
    }

    @Override
    public ScreenContext getScreenContext() {
        return asContext();
    }

    public ScreenContext asContext() {
        return new ScreenContext(screen, type);
    }

    public ContainerLoadedEvent(
            AbstractContainerScreen<ChestMenu> screen,
            @Nullable ScreenType type,
            Container container,
            Component titleComponent,
            List<Slot> liveContainerSlots,
            List<Slot> livePlayerSlots) {
        this.screen = screen;
        this.type = type;
        this.container = container;
        this.titleComponent = titleComponent;
        this.title = Util.removeFormatting(titleComponent.getString());
        this.liveContainerSlots = liveContainerSlots;
        this.livePlayerSlots = livePlayerSlots;
    }
}
