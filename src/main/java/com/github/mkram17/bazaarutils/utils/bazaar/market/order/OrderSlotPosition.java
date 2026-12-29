package com.github.mkram17.bazaarutils.utils.bazaar.market.order;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateDispatchCodec;
import org.jetbrains.annotations.NotNull;

import java.util.OptionalInt;

/**
 * Where a tracked order currently sits relative to the Orders page's visible window: at
 * a concrete container slot ({@link OnScreen}), beyond it with only a logical queue rank
 * known ({@link OffScreen}), or out of all queues because the order is resolved
 * ({@link Terminal}).
 *
 * <p>Computed at placement time by
 * {@link OrdersPageGrid#computeScreenSlot},
 * before an order has ever been rendered, and restamped authoritatively by
 * {@code OrdersScreenDataSource} on every screen reconciliation thereafter.
 */
@GenerateDispatchCodec
public sealed interface OrderSlotPosition extends Describable permits
        OrderSlotPosition.OnScreen,
        OrderSlotPosition.OffScreen,
        OrderSlotPosition.Unknown,
        OrderSlotPosition.Terminal {

    /** Rendered at container slot {@code slot} on the Orders page. */
    @GenerateCodec
    record OnScreen(int slot) implements OrderSlotPosition {
        public OnScreen {
            if (slot < 0) {
                throw new IllegalArgumentException("OnScreen slot must be non-negative: " + slot);
            }
        }
    }

    /**
     * Beyond the visible rows. {@code logicalPos} is the order's 0-based rank within its
     * full product/side queue, independent of whether that queue is even partially
     * rendered right now.
     */
    @GenerateCodec
    record OffScreen(int logicalPos) implements OrderSlotPosition {
        public OffScreen {
            if (logicalPos < 0) {
                throw new IllegalArgumentException("OffScreen logicalPos must be non-negative: " + logicalPos);
            }
        }
    }

    /** Slot position is unresolvable until the order's price is observed on screen. */
    @GenerateCodec
    record Unknown() implements OrderSlotPosition {
        public static final Unknown INSTANCE = new Unknown();
    }

    /** No longer part of any queue, on-screen or off — the order is {@link OrderStatus.Terminal}. */
    @GenerateCodec
    record Terminal() implements OrderSlotPosition {
        public static final Terminal INSTANCE = new Terminal();
    }

    /** {@code true} when this position is {@link OnScreen} — the order is currently rendered. */
    default boolean isVisible() {
        return this instanceof OnScreen;
    }

    /** {@code true} when this is {@link OnScreen} at exactly {@code slot}. */
    default boolean isOnScreenAt(int slot) {
        return this instanceof OnScreen(int index) && index == slot;
    }

    /** The container slot index, if {@link OnScreen}; empty otherwise. */
    default @NotNull OptionalInt indexIfVisible() {
        return this instanceof OnScreen(int slot) ? OptionalInt.of(slot) : OptionalInt.empty();
    }

    default @NotNull String token() {
        return switch (this) {
            case OnScreen(int slot) -> "on-screen[pos=" + slot + "]";
            case OffScreen(int logicalPos) -> "off-screen[pos=" + logicalPos + "]";
            case Unknown _ -> "unknown";
            case Terminal _ -> "terminal";
        };
    }

    @Override
    default @NotNull String describe() {
        return "slot=" + token();
    }
}
