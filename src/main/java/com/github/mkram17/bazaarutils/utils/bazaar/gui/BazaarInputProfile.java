package com.github.mkram17.bazaarutils.utils.bazaar.gui;

import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import org.jetbrains.annotations.NotNull;

import java.util.function.Predicate;

/**
 * Named input-acceptance profiles encoding the live-verified Hypixel SkyBlock v0.28 Bazaar
 * container input matrix.
 */
public enum BazaarInputProfile implements Predicate<ContainerAction> {
    /**
     * Profile A: Standard Bazaar chest controls (Left, Right, Hotbar 1..9, Drop 1).
     * Excludes Shift+Left, Shift+Right, Offhand swap (F), Ctrl+Q, Clone, QuickCraft, PickupAll, and Raw.
     */
    STANDARD_BUTTON {
        @Override
        public boolean test(@NotNull ContainerAction action) {
            return action.isLeftClick()
                    || action.isRightClick()
                    || action.isHotbarSwap()
                    || action.equals(ContainerAction.DROP_ONE);
        }
    },

    /**
     * Profile B: {@code ORDERS_PAGE} {@code CLAIM_ALL_COINS} hopper (same as Standard plus Ctrl+Q).
     */
    CLAIM_ALL_COINS {
        @Override
        public boolean test(@NotNull ContainerAction action) {
            return STANDARD_BUTTON.test(action) || action.equals(ContainerAction.DROP_STACK);
        }
    },

    /**
     * Profile C: {@code ORDERS_PAGE} order slots (any Click, Swap, or Drop).
     * Excludes Clone, QuickCraft, PickupAll, and Raw.
     */
    ORDER_SLOT {
        @Override
        public boolean test(@NotNull ContainerAction action) {
            return action.isClick() || action.isSwap() || action.isDrop();
        }
    },

    /**
     * Profile D: Player-inventory Bazaar-item jump to {@code PRODUCT_PAGE} (any Click, Swap, or Drop).
     */
    PLAYER_INVENTORY_JUMP {
        @Override
        public boolean test(@NotNull ContainerAction action) {
            return action.isClick() || action.isSwap() || action.isDrop();
        }
    },

    /** Non-interactive display slots that accept no container actions. */
    NONE {
        @Override
        public boolean test(@NotNull ContainerAction action) {
            return false;
        }
    }
}
