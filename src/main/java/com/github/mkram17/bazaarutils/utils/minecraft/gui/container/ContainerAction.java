package com.github.mkram17.bazaarutils.utils.minecraft.gui.container;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import org.jetbrains.annotations.NotNull;

/**
 * Lossless algebraic representation of a Minecraft container interaction packet payload
 * ({@link ContainerInput} + {@code buttonNum}).
 *
 * <p>Intentionally captures pure input/action form with no domain or semantic meaning.
 * Every valid vanilla {@code (ContainerInput, button)} pair round-trips losslessly through
 * {@link #fromVanilla(ContainerInput, int)} and ({@link #containerInput()}, {@link #buttonNum()}).
 */
public sealed interface ContainerAction
        permits ContainerAction.Click,
        ContainerAction.Swap,
        ContainerAction.Drop,
        ContainerAction.Clone,
        ContainerAction.PickupAll,
        ContainerAction.QuickCraft,
        ContainerAction.Raw {

    Click LEFT = new Click(MouseButton.LEFT, false);
    Click RIGHT = new Click(MouseButton.RIGHT, false);
    Click SHIFT_LEFT = new Click(MouseButton.LEFT, true);
    Click SHIFT_RIGHT = new Click(MouseButton.RIGHT, true);
    Drop DROP_ONE = new Drop(false);
    Drop DROP_STACK = new Drop(true);
    Swap SWAP_OFFHAND = new Swap(SwapTarget.Offhand.INSTANCE);
    Clone CLONE = new Clone(0);
    PickupAll PICKUP_ALL = new PickupAll(false);

    enum MouseButton {
        LEFT(0),
        RIGHT(1);

        private final int code;

        MouseButton(int code) {
            this.code = code;
        }

        public int code() {
            return code;
        }
    }

    sealed interface SwapTarget permits SwapTarget.Hotbar, SwapTarget.Offhand {
        int buttonCode();

        record Hotbar(int slot) implements SwapTarget {
            public Hotbar {
                if (slot < 0 || slot > 8) {
                    throw new IllegalArgumentException("Hotbar slot out of range: " + slot);
                }
            }

            @Override
            public int buttonCode() {
                return slot;
            }
        }

        record Offhand() implements SwapTarget {
            public static final Offhand INSTANCE = new Offhand();

            @Override
            public int buttonCode() {
                return Inventory.SLOT_OFFHAND;
            }
        }
    }

    enum DragPhase {
        START(0),
        CONTINUE(1),
        END(2);

        private final int header;

        DragPhase(int header) {
            this.header = header;
        }

        public int header() {
            return header;
        }
    }

    enum DragMode {
        SPLIT_EVEN(0),
        PLACE_ONE(1),
        CLONE(2);

        private final int type;

        DragMode(int type) {
            this.type = type;
        }

        public int type() {
            return type;
        }
    }

    record Click(@NotNull MouseButton button, boolean shift) implements ContainerAction {
        @Override
        public @NotNull ContainerInput containerInput() {
            return shift ? ContainerInput.QUICK_MOVE : ContainerInput.PICKUP;
        }

        @Override
        public int buttonNum() {
            return button.code();
        }
    }

    record Swap(@NotNull SwapTarget target) implements ContainerAction {
        @Override
        public @NotNull ContainerInput containerInput() {
            return ContainerInput.SWAP;
        }

        @Override
        public int buttonNum() {
            return target.buttonCode();
        }
    }

    record Drop(boolean fullStack) implements ContainerAction {
        @Override
        public @NotNull ContainerInput containerInput() {
            return ContainerInput.THROW;
        }

        @Override
        public int buttonNum() {
            return fullStack ? 1 : 0;
        }
    }

    record Clone(int button) implements ContainerAction {
        public Clone() {
            this(0);
        }

        @Override
        public @NotNull ContainerInput containerInput() {
            return ContainerInput.CLONE;
        }

        @Override
        public int buttonNum() {
            return button;
        }
    }

    record PickupAll(boolean reverse) implements ContainerAction {
        @Override
        public @NotNull ContainerInput containerInput() {
            return ContainerInput.PICKUP_ALL;
        }

        @Override
        public int buttonNum() {
            return reverse ? 1 : 0;
        }
    }

    record QuickCraft(@NotNull DragPhase phase, @NotNull DragMode mode) implements ContainerAction {
        @Override
        public @NotNull ContainerInput containerInput() {
            return ContainerInput.QUICK_CRAFT;
        }

        @Override
        public int buttonNum() {
            return AbstractContainerMenu.getQuickcraftMask(phase.header(), mode.type());
        }
    }

    /** Lossless fallback for non-standard/modded button codes on any {@link ContainerInput}. */
    record Raw(@NotNull ContainerInput input, int button) implements ContainerAction {
        @Override
        public @NotNull ContainerInput containerInput() {
            return input;
        }

        @Override
        public int buttonNum() {
            return button;
        }
    }

    @NotNull ContainerInput containerInput();

    int buttonNum();

    default boolean isLeftClick() {
        return this instanceof Click(var button, boolean shift) && !shift && button == MouseButton.LEFT;
    }

    default boolean isRightClick() {
        return this instanceof Click(var button, boolean shift) && !shift && button == MouseButton.RIGHT;
    }

    default boolean isShiftLeftClick() {
        return this instanceof Click(var button, boolean shift) && shift && button == MouseButton.LEFT;
    }

    default boolean isShiftRightClick() {
        return this instanceof Click(var button, boolean shift) && shift && button == MouseButton.RIGHT;
    }

    default boolean isClick() {
        return this instanceof Click;
    }

    default boolean isSwap() {
        return this instanceof Swap;
    }

    default boolean isHotbarSwap() {
        return this instanceof Swap(SwapTarget.Hotbar ignored);
    }

    default boolean isOffhandSwap() {
        return this instanceof Swap(SwapTarget.Offhand ignored);
    }

    default boolean isDrop() {
        return this instanceof Drop;
    }

    default boolean isKeyboardAction() {
        return this instanceof Swap || this instanceof Drop;
    }

    static @NotNull ContainerAction fromVanilla(@NotNull ContainerInput input, int button) {
        return switch (input) {
            case PICKUP -> switch (button) {
                case 0 -> LEFT;
                case 1 -> RIGHT;
                default -> new Raw(input, button);
            };
            case QUICK_MOVE -> switch (button) {
                case 0 -> SHIFT_LEFT;
                case 1 -> SHIFT_RIGHT;
                default -> new Raw(input, button);
            };
            case SWAP -> button == Inventory.SLOT_OFFHAND
                    ? SWAP_OFFHAND
                    : (button >= 0 && button <= 8 ? new Swap(new SwapTarget.Hotbar(button)) : new Raw(input, button));
            case THROW -> button == 0 ? DROP_ONE : (button == 1 ? DROP_STACK : new Raw(input, button));
            case CLONE -> button == 0 ? CLONE : new Clone(button);
            case PICKUP_ALL -> button == 0 ? PICKUP_ALL : (button == 1 ? new PickupAll(true) : new Raw(input, button));
            case QUICK_CRAFT -> {
                int header = AbstractContainerMenu.getQuickcraftHeader(button);
                int type = AbstractContainerMenu.getQuickcraftType(button);
                if (header >= 0 && header <= 2 && type >= 0 && type <= 2
                        && AbstractContainerMenu.getQuickcraftMask(header, type) == button) {
                    yield new QuickCraft(DragPhase.values()[header], DragMode.values()[type]);
                }
                yield new Raw(input, button);
            }
        };
    }
}
