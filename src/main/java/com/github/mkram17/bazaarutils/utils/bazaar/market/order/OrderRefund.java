package com.github.mkram17.bazaarutils.utils.bazaar.market.order;

import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import org.jetbrains.annotations.NotNull;

/**
 * Typed cancellation refund reported by Hypixel: coins for a cancelled buy order, or items for a
 * cancelled sell offer. Replaces passing an untagged scalar whose unit depended on order side.
 */
public sealed interface OrderRefund extends Describable permits OrderRefund.Coins, OrderRefund.Items {
    record Coins(double amount) implements OrderRefund {
        public Coins {
            if (!Double.isFinite(amount) || amount < 0.0) {
                throw new IllegalArgumentException("Refunded coins must be non-negative and finite: " + amount);
            }
        }

        @Override
        public @NotNull String describe() {
            return Describable.formatPrice(amount) + " coins";
        }
    }

    record Items(int amount) implements OrderRefund {
        public Items {
            if (amount < 0) {
                throw new IllegalArgumentException("Refunded item count must be non-negative: " + amount);
            }
        }

        @Override
        public @NotNull String describe() {
            return amount + "x";
        }
    }

    static @NotNull Coins coins(double amount) {
        return new Coins(amount);
    }

    static @NotNull Items items(int amount) {
        return new Items(amount);
    }

    /** Whether this refund's unit (coins vs items) matches the cancelled order's {@code side}. */
    default boolean matchesSide(@NotNull TransactionType.Side side) {
        return switch (this) {
            case Coins ignored -> side == TransactionType.Side.BUY;
            case Items ignored -> side == TransactionType.Side.SELL;
        };
    }
}
