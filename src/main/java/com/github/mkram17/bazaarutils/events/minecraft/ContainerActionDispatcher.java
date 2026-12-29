package com.github.mkram17.bazaarutils.events.minecraft;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.mixins.accessors.AbstractContainerScreenAccessor;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerInteraction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.InteractionSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.EventBus;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Consumer;

/**
 * Single owner of container interaction event dispatch and nested-scope tracking across
 * {@code AbstractContainerScreen#slotClicked}, {@code MultiPlayerGameMode#handleContainerInput},
 * and programmatic dispatches from {@code ContainerManager}.
 */
public final class ContainerActionDispatcher {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(ContainerActionDispatcher.class);
    private static final ThreadLocal<Deque<DispatchScope>> SCOPE_STACK = ThreadLocal.withInitial(ArrayDeque::new);

    private ContainerActionDispatcher() {}

    /** Marks vanilla shift-double-click burst invocations while preserving any enclosing source (default {@link InteractionSource#USER}). */
    public static void inDoubleClickBurst(@NotNull Runnable body) {
        withScope(currentSource(InteractionSource.USER), true, body);
    }

    /** Fires {@link ContainerActionEvent.Pre} and invokes {@code proceed} with the (possibly remapped) interaction if not cancelled. */
    public static void handleScreenClick(
            @NotNull AbstractContainerScreen<?> screen,
            @Nullable Slot slot,
            int slotId,
            int button,
            @NotNull ContainerInput input,
            @NotNull Consumer<ContainerInteraction> proceed) {
        handleScreenClick(BazaarUtils.EVENT_BUS, screen, slot, slotId, button, input, proceed);
    }

    static void handleScreenClick(
            @NotNull EventBus bus,
            @NotNull AbstractContainerScreen<?> screen,
            @Nullable Slot slot,
            int slotId,
            int button,
            @NotNull ContainerInput input,
            @NotNull Consumer<ContainerInteraction> proceed) {
        int effectiveSlotId = slot != null ? slot.index : slotId;
        InteractionSource source = currentSource(InteractionSource.USER);
        boolean burst = isInDoubleClickBurst();

        ContainerInteraction interaction = ContainerInteraction.of(
                slot, effectiveSlotId, ContainerAction.fromVanilla(input, button), source, burst);
        ContainerActionEvent.Pre pre = new ContainerActionEvent.Pre(
                screen, ScreenManager.getInstance().currentOrNull(), interaction);
        if (pre.post(bus)) {
            return;
        }

        withScope(pre.getSource(), pre.isDoubleClickBurst(), () -> proceed.accept(pre.getInteraction()));
    }

    /** Fires read-only {@link ContainerActionEvent.Post} immediately before vanilla mutates slots and sends the packet. */
    public static void handleContainerInput(
            int containerId,
            int slotNum,
            int buttonNum,
            @NotNull ContainerInput input,
            @Nullable Player player) {
        handleContainerInput(BazaarUtils.EVENT_BUS, containerId, slotNum, buttonNum, input, player);
    }

    static void handleContainerInput(
            @NotNull EventBus bus,
            int containerId,
            int slotNum,
            int buttonNum,
            @NotNull ContainerInput input,
            @Nullable Player player) {
        if (player == null || player.containerMenu == null || containerId != player.containerMenu.containerId) {
            return;
        }

        AbstractContainerMenu menu = player.containerMenu;
        Slot slot = (slotNum >= 0 && slotNum < menu.slots.size()) ? menu.getSlot(slotNum) : null;
        ContainerInteraction interaction = ContainerInteraction.of(
                slot,
                slotNum,
                ContainerAction.fromVanilla(input, buttonNum),
                currentSource(InteractionSource.EXTERNAL),
                isInDoubleClickBurst());

        new ContainerActionEvent.Post(ScreenManager.getInstance().currentOrNull(), interaction)
                .post(bus);
    }

    /**
     * Validates live client/container state and dispatches {@code action} against {@code slotIndex}
     * tagged as {@link InteractionSource#PROGRAMMATIC}.
     *
     * <p>Routes through {@code AbstractContainerScreen#slotClicked} when the expected container screen
     * is still open so both {@link ContainerActionEvent.Pre} and {@link ContainerActionEvent.Post} observe
     * it; falls back to {@code MultiPlayerGameMode#handleContainerInput} otherwise.
     */
    public static void dispatchProgrammatic(int expectedContainerId, int slotIndex, @NotNull ContainerAction action) {
        Minecraft client = Minecraft.getInstance();
        if (client == null) {
            LOG.debug("Dropped programmatic click (container={}, slot={}, action={}) — client unavailable",
                    expectedContainerId, slotIndex, action);
            return;
        }
        MultiPlayerGameMode interactionManager = client.gameMode;
        LocalPlayer player = client.player;
        if (interactionManager == null || player == null || player.containerMenu == null) {
            LOG.debug("Dropped programmatic click (container={}, slot={}, action={}) — gameMode/player/menu unavailable",
                    expectedContainerId, slotIndex, action);
            return;
        }

        AbstractContainerMenu liveMenu = player.containerMenu;
        if (liveMenu.containerId != expectedContainerId) {
            LOG.debug("Dropped programmatic click (expectedContainer={}, liveContainer={}, slot={}, action={}) — container mismatch",
                    expectedContainerId, liveMenu.containerId, slotIndex, action);
            return;
        }

        boolean isOutside = slotIndex == AbstractContainerMenu.SLOT_CLICKED_OUTSIDE;
        boolean inBounds = slotIndex >= 0 && slotIndex < liveMenu.slots.size();
        if (!isOutside && !inBounds) {
            LOG.debug("Dropped programmatic click (container={}, slot={}, size={}, action={}) — slot out of bounds",
                    expectedContainerId, slotIndex, liveMenu.slots.size(), action);
            return;
        }

        // AbstractContainerMenu.doClick indexes slots directly for SWAP and QUICK_CRAFT (CONTINUE).
        ContainerInput input = action.containerInput();
        if (slotIndex < 0 && (input == ContainerInput.SWAP || input == ContainerInput.QUICK_CRAFT)) {
            LOG.debug("Dropped programmatic click (container={}, slot={}, input={}) — negative slot unsafe for input",
                    expectedContainerId, slotIndex, input);
            return;
        }

        if (client.gui != null
                && client.gui.screen() instanceof AbstractContainerScreen<?> acs
                && acs.getMenu().containerId == expectedContainerId) {
            Slot target = inBounds ? acs.getMenu().getSlot(slotIndex) : null;
            withScope(InteractionSource.PROGRAMMATIC, false, () ->
                    ((AbstractContainerScreenAccessor) acs).bazaarutils$invokeSlotClicked(
                            target, slotIndex, action.buttonNum(), action.containerInput()));
        } else {
            withScope(InteractionSource.PROGRAMMATIC, false, () ->
                    interactionManager.handleContainerInput(
                            expectedContainerId, slotIndex, action.buttonNum(), action.containerInput(), player));
        }
    }

    static void withScope(@NotNull InteractionSource source, boolean doubleClickBurst, @NotNull Runnable body) {
        Deque<DispatchScope> stack = SCOPE_STACK.get();
        stack.push(new DispatchScope(source, doubleClickBurst));
        try {
            body.run();
        } finally {
            stack.pop();
            if (stack.isEmpty()) {
                SCOPE_STACK.remove();
            }
        }
    }

    static @NotNull InteractionSource currentSource(@NotNull InteractionSource fallback) {
        Deque<DispatchScope> stack = SCOPE_STACK.get();
        DispatchScope top = stack.peek();
        if (top != null) {
            return top.source();
        }
        SCOPE_STACK.remove();
        return fallback;
    }

    static boolean isInDoubleClickBurst() {
        Deque<DispatchScope> stack = SCOPE_STACK.get();
        DispatchScope top = stack.peek();
        if (top != null) {
            return top.doubleClickBurst();
        }
        SCOPE_STACK.remove();
        return false;
    }

    private record DispatchScope(@NotNull InteractionSource source, boolean doubleClickBurst) {}
}
