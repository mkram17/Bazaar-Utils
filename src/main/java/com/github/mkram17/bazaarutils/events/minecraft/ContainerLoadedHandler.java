package com.github.mkram17.bazaarutils.events.minecraft;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.MapMaker;
import lombok.Getter;
import lombok.Setter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.ConcurrentMap;

/**
 * Maintains weak-keyed, server-authoritative {@link SimpleContainer} state per {@link ChestMenu}
 * and dispatches {@link ContainerLoadedEvent} once per menu once readiness passes.
 *
 * <h2>Why {@code AbstractContainerMenuMixin} + Weak Identity</h2>
 * <ul>
 *   <li>In vanilla Minecraft, {@code AbstractContainerMenu#initializeContents} and
 *       {@code AbstractContainerMenu#setItem} are called exclusively by
 *       {@code ClientPacketListener} on the render thread after {@code containerId} matching.
 *       Local client container actions
 *       ({@link com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction} via
 *       {@code AbstractContainerMenu#doClick}: clicks, quick-moves, swaps, drops, clones,
 *       pickup-all, and drags) mutate {@code Slot}s directly and never enter these hooks, so the
 *       authoritative container stays immune to all client-side interaction predictions.</li>
 *   <li>Each opened chest GUI allocates a distinct {@link ChestMenu} instance. Keying
 *       {@link #STATES} by weak {@link ChestMenu} identity handles close, replacement, disconnect,
 *       and {@code containerId} wraparound automatically, while retaining historical state for
 *       screens still referenced by {@code ScreenHistory} until GC reclaims them.</li>
 *   <li>Same-frame {@code SetSlot} bursts coalesce through {@link Minecraft#schedule(Runnable)} so
 *       readiness is evaluated once after queued packets drain rather than mid-burst or via a
 *       1-tick polling window.</li>
 * </ul>
 */
@NullMarked
public final class ContainerLoadedHandler {
    private static final ConcurrentMap<ChestMenu, AuthoritativeState> STATES =
            new MapMaker().weakKeys().concurrencyLevel(1).makeMap();

    private ContainerLoadedHandler() {}

    /**
     * Returns the live server-authoritative container for {@code menu}, or {@code null} if no S2C
     * container update has been observed for it yet.
     *
     * <p>Feature code should generally prefer
     * {@link com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerManager#authoritative(ChestMenu)}.
     */
    public static @Nullable Container authoritativeContainer(ChestMenu menu) {
        AuthoritativeState state = STATES.get(menu);

        return state != null ? state.contents : null;
    }

    /**
     * Returns the latest server-sent {@code stateId} observed for {@code menu}, or empty if no S2C
     * top-container update has been recorded yet.
     */
    public static OptionalInt stateId(ChestMenu menu) {
        AuthoritativeState state = STATES.get(menu);

        return state != null ? state.stateId() : OptionalInt.empty();
    }

    /**
     * Returns the monotonic count of S2C top-container updates applied to {@code menu}, or
     * {@code 0} if none have been observed yet.
     */
    public static long revision(ChestMenu menu) {
        AuthoritativeState state = STATES.get(menu);

        return state != null ? state.revision() : 0L;
    }

    /**
     * Records a server-sent full contents sync ({@code AbstractContainerMenu#initializeContents})
     * for the top chest slots {@code 0 ..< containerSize}, clearing any trailing slots to
     * {@link ItemStack#EMPTY} and scheduling a coalesced readiness check if not yet loaded.
     */
    public static void onServerContents(ChestMenu chest, int stateId, List<ItemStack> items) {
        Minecraft client = Minecraft.getInstance();
        if (!client.isSameThread() || client.player == null || client.player.containerMenu != chest) return;

        int size = chest.getContainer().getContainerSize();
        if (size <= 0) return;

        AuthoritativeState state = stateFor(chest);
        int limit = Math.min(size, items.size());
        for (int i = 0; i < limit; i++) {
            state.contents.setItem(i, copyStack(items.get(i)));
        }

        for (int i = limit; i < size; i++) {
            state.contents.setItem(i, ItemStack.EMPTY);
        }

        state.recordSync(stateId);

        scheduleEvaluation(client, chest, state);
    }

    /**
     * Records a single server-sent slot update ({@code AbstractContainerMenu#setItem}) when
     * {@code slot} lies within the top chest inventory ({@code 0 ..< containerSize}), including
     * {@link ItemStack#EMPTY} clears. Post-load updates keep the shared authoritative container
     * current without re-emitting {@link ContainerLoadedEvent}.
     */
    public static void onServerSlot(ChestMenu chest, int slot, int stateId, @Nullable ItemStack stack) {
        Minecraft client = Minecraft.getInstance();
        if (!client.isSameThread() || client.player == null || client.player.containerMenu != chest) return;

        int size = chest.getContainer().getContainerSize();
        if (slot < 0 || slot >= size) return;

        AuthoritativeState state = stateFor(chest);
        state.contents.setItem(slot, copyStack(stack));
        state.recordSync(stateId);
        scheduleEvaluation(client, chest, state);
    }

    private static AuthoritativeState stateFor(ChestMenu chest) {
        return STATES.computeIfAbsent(chest, menu -> new AuthoritativeState(menu.getContainer().getContainerSize()));
    }

    /**
     * Coalesces same-frame packet bursts through {@link Minecraft#schedule(Runnable)} so
     * {@link #tryEmit} runs once immediately after queued network tasks drain.
     */
    private static void scheduleEvaluation(
            Minecraft client,
            ChestMenu chest,
            AuthoritativeState state) {
        if (state.isLoaded() || state.isScheduled()) return;

        state.setScheduled(true);
        client.schedule(() -> tryEmit(chest, state));
    }

    private static void tryEmit(ChestMenu chest, AuthoritativeState state) {
        state.setScheduled(false);
        if (state.isLoaded()) return;

        Minecraft client = Minecraft.getInstance();
        if (client.player == null || !(client.gui.screen() instanceof AbstractContainerScreen<?> acs) || acs.getMenu() != chest || client.player.containerMenu != chest) {
            return;
        }

        SimpleContainer contents = state.contents;
        int size = contents.getContainerSize();
        if (size <= 0 || contents.isEmpty() || contents.getItem(size - 1).isEmpty() || isItemLoading(contents)) return;

        // Flip before posting so re-entrant listeners cannot emit twice for the same menu.
        state.setLoaded(true);
        ScreenType type = ScreenManager.matchType(acs).orElse(null);

        ImmutableList.Builder<Slot> containerSlots = ImmutableList.builder();
        ImmutableList.Builder<Slot> playerSlots = ImmutableList.builder();
        for (Slot slot : chest.slots) {
            if (SlotZone.of(slot, slot.index).isPlayerInventory()) {
                playerSlots.add(slot);
            } else {
                containerSlots.add(slot);
            }
        }

        @SuppressWarnings("unchecked")
        AbstractContainerScreen<ChestMenu> menu = (AbstractContainerScreen<ChestMenu>) acs;

        new ContainerLoadedEvent(menu, type, contents, acs.getTitle(), containerSlots.build(), playerSlots.build()).post(BazaarUtils.EVENT_BUS);
    }

    private static ItemStack copyStack(@Nullable ItemStack stack) {
        return stack == null || stack.isEmpty() ? ItemStack.EMPTY : stack.copy();
    }

    /**
     * Returns {@code true} while Hypixel still has asynchronous placeholder items in the
     * authoritative container: any item whose custom name contains {@code "Loading"}, or any
     * {@code "Sell"} item whose lore still contains {@code "Loading"} (e.g. Sell Inventory /
     * Sell Sacks totals).
     */
    private static boolean isItemLoading(Container inventory) {
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack item = inventory.getItem(i);
            if (item.isEmpty()) continue;

            Component customName = item.get(DataComponents.CUSTOM_NAME);
            if (customName == null) continue;

            String name = Util.removeFormatting(customName.getString());
            if (name.contains("Loading")) return true;

            // Only bottleneck on lore data of items known to have partialized lore.
            if (name.contains("Sell")) {
                ItemLore lore = item.get(DataComponents.LORE);
                if (lore != null && !lore.lines().isEmpty()) {
                    for (Component line : lore.lines()) {
                        if (Util.removeFormatting(line.getString()).contains("Loading")) return true;
                    }
                }
            }
        }

        return false;
    }

    private static final class AuthoritativeState {
        @Getter
        private final SimpleContainer contents;

        @Getter
        @Setter
        private boolean scheduled;

        @Getter
        @Setter
        private boolean loaded;

        private boolean hasStateId;
        private int stateId;
        private long revision;

        AuthoritativeState(int size) {
            this.contents = new SimpleContainer(Math.max(0, size));
        }

        void recordSync(int stateId) {
            this.stateId = stateId;
            this.hasStateId = true;
            this.revision++;
        }

        OptionalInt stateId() {
            return hasStateId ? OptionalInt.of(stateId) : OptionalInt.empty();
        }

        long revision() {
            return revision;
        }
    }
}
