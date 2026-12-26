package com.github.mkram17.bazaarutils.events.minecraft;

import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenScoped;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerInteraction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.InteractionSource;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import lombok.Getter;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.SkyBlockEvent;

import java.util.Optional;
import java.util.OptionalInt;

/**
 * Unified container interaction event family mirroring Minecraft's container click pipeline
 * 1:1 with pure input/action typing (no semantic interpretation).
 *
 * <ul>
 *   <li>{@link Pre} fires from {@code AbstractContainerScreen#slotClicked} before vanilla client
 *       prediction, supporting cancellation and atomic action/target remapping.</li>
 *   <li>{@link Post} fires read-only from {@code MultiPlayerGameMode#handleContainerInput}
 *       right before {@code AbstractContainerMenu#clicked} runs and sends the wire packet,
 *       covering {@link InteractionSource#USER}, {@link InteractionSource#PROGRAMMATIC}, and
 *       {@link InteractionSource#EXTERNAL} dispatches uniformly.</li>
 * </ul>
 */
public abstract sealed class ContainerActionEvent extends SkyBlockEvent implements ScreenScoped
        permits ContainerActionEvent.Pre, ContainerActionEvent.Post {
    private final @Nullable ScreenContext screenContext;

    protected ContainerActionEvent(@Nullable ScreenContext screenContext) {
        this.screenContext = screenContext;
    }

    @Override
    public @Nullable ScreenContext getScreenContext() {
        return screenContext;
    }

    public abstract @NotNull ContainerInteraction getInteraction();

    public @NotNull ContainerAction getAction() {
        return getInteraction().action();
    }

    public @Nullable Slot getSlot() {
        return getInteraction().slot();
    }

    public int getSlotId() {
        return getInteraction().slotId();
    }

    public @NotNull SlotZone getZone() {
        return getInteraction().zone();
    }

    public @NotNull ItemStack getItem() {
        return getInteraction().item();
    }

    public @NotNull InteractionSource getSource() {
        return getInteraction().source();
    }

    public boolean isDoubleClickBurst() {
        return getInteraction().doubleClickBurst();
    }

    public @NotNull OptionalInt getContainerSlot() {
        return getInteraction().containerSlot();
    }

    public @NotNull Optional<ItemInfo> toItemInfo() {
        return getInteraction().toItemInfo();
    }

    /**
     * Cancellable, remappable pre-dispatch container action fired at {@code AbstractContainerScreen#slotClicked}
     * before vanilla runs client-side prediction or emits a packet.
     */
    @Getter
    public static final class Pre extends ContainerActionEvent implements SkyBlockEvent.Cancellable {
        private final @NotNull AbstractContainerScreen<?> screen;
        private final @NotNull ContainerInteraction original;
        private @NotNull ContainerInteraction interaction;

        public Pre(
                @NotNull AbstractContainerScreen<?> screen,
                @Nullable ScreenContext screenContext,
                @NotNull ContainerInteraction interaction) {
            super(screenContext);
            this.screen = screen;
            this.original = interaction;
            this.interaction = interaction;
        }

        public void remap(@NotNull ContainerAction newAction) {
            this.interaction = this.interaction.withAction(newAction);
        }

        /**
         * Atomically remaps the target {@link Slot}, menu slot ID, and {@link SlotZone} so
         * vanilla's {@code if (slot != null) slotId = slot.index;} cannot clobber the remap.
         */
        public void remapSlot(int newMenuSlotId) {
            this.interaction = this.interaction.withSlot(resolveSlot(screen, newMenuSlotId), newMenuSlotId);
        }

        public void remap(int newMenuSlotId, @NotNull ContainerAction newAction) {
            remapSlot(newMenuSlotId);
            remap(newAction);
        }

        public boolean isRemapped() {
            return !this.interaction.equals(this.original);
        }

        private static @Nullable Slot resolveSlot(@NotNull AbstractContainerScreen<?> screen, int menuSlotId) {
            if (menuSlotId == AbstractContainerMenu.SLOT_CLICKED_OUTSIDE) {
                return null;
            }
            AbstractContainerMenu menu = screen.getMenu();
            if (menu == null || menuSlotId < 0 || menuSlotId >= menu.slots.size()) {
                return null;
            }
            return menu.getSlot(menuSlotId);
        }
    }

    /**
     * Strictly immutable, non-cancellable container action fired at {@code MultiPlayerGameMode#handleContainerInput}
     * immediately before {@code AbstractContainerMenu#clicked} executes client prediction and sends the packet.
     */
    @Getter
    public static final class Post extends ContainerActionEvent {
        private final @NotNull ContainerInteraction interaction;

        public Post(@Nullable ScreenContext screenContext, @NotNull ContainerInteraction interaction) {
            super(screenContext);
            this.interaction = interaction;
        }
    }
}
