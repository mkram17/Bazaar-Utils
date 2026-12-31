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
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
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
@NullMarked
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

    public abstract ContainerInteraction getInteraction();

    public ContainerAction getAction() {
        return getInteraction().action();
    }

    public @Nullable Slot getSlot() {
        return getInteraction().slot();
    }

    public int getSlotId() {
        return getInteraction().slotId();
    }

    public SlotZone getZone() {
        return getInteraction().zone();
    }

    public ItemStack getItem() {
        return getInteraction().item();
    }

    public InteractionSource getSource() {
        return getInteraction().source();
    }

    public boolean isDoubleClickBurst() {
        return getInteraction().doubleClickBurst();
    }

    public OptionalInt getContainerSlot() {
        return getInteraction().containerSlot();
    }

    public Optional<ItemInfo> toItemInfo() {
        return getInteraction().toItemInfo();
    }

    /**
     * Cancellable, remappable pre-dispatch container action fired at {@code AbstractContainerScreen#slotClicked}
     * before vanilla runs client-side prediction or emits a packet.
     */
    @Getter
    public static final class Pre extends ContainerActionEvent implements SkyBlockEvent.Cancellable {
        private final AbstractContainerScreen<?> screen;
        private final ContainerInteraction original;
        private ContainerInteraction interaction;

        public Pre(
                AbstractContainerScreen<?> screen,
                @Nullable ScreenContext screenContext,
                ContainerInteraction interaction) {
            super(screenContext);
            this.screen = screen;
            this.original = interaction;
            this.interaction = interaction;
        }

        public void remap(ContainerAction newAction) {
            this.interaction = this.interaction.withAction(newAction);
        }

        /**
         * Atomically remaps the target {@link Slot}, menu slot ID, and {@link SlotZone} so
         * vanilla's {@code if (slot != null) slotId = slot.index;} cannot clobber the remap.
         */
        public void remapSlot(int newMenuSlotId) {
            this.interaction = this.interaction.withSlot(resolveSlot(screen, newMenuSlotId), newMenuSlotId);
        }

        public void remap(int newMenuSlotId, ContainerAction newAction) {
            remapSlot(newMenuSlotId);
            remap(newAction);
        }

        public boolean isRemapped() {
            return !this.interaction.equals(this.original);
        }

        private static @Nullable Slot resolveSlot(AbstractContainerScreen<?> screen, int menuSlotId) {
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
        private final ContainerInteraction interaction;

        public Post(@Nullable ScreenContext screenContext, ContainerInteraction interaction) {
            super(screenContext);
            this.interaction = interaction;
        }
    }
}
