package com.github.mkram17.bazaarutils.utils.bazaar.market.order;

import com.github.mkram17.bazaarutils.utils.Describable;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.jetbrains.annotations.NotNull;

import java.util.OptionalInt;

/**
 * Where a tracked order currently sits relative to the Orders page's visible window: at
 * a concrete container slot ({@link OnScreen}), beyond it with only a logical queue rank
 * known ({@link OffScreen}), or out of all queues because the order is resolved
 * ({@link Terminal}).
 *
 * <p>Computed at placement time by
 * {@link com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.OrdersPageLayout#computeScreenSlot},
 * before an order has ever been rendered, and restamped authoritatively by
 * {@code OrdersScreenDataSource} on every screen reconciliation thereafter.
 */
public sealed interface OrderSlotPosition extends Describable permits
        OrderSlotPosition.OnScreen,
        OrderSlotPosition.OffScreen,
        OrderSlotPosition.Unknown,
        OrderSlotPosition.Terminal {

    Codec<OrderSlotPosition> CODEC = Codec.STRING.partialDispatch(
            "type",
            pos -> DataResult.success(switch (pos) {
                case OnScreen ignored -> "on_screen";
                case OffScreen ignored -> "off_screen";
                case Unknown ignored -> "unknown";
                case Terminal ignored -> "terminal";
            }),
            type -> switch (type) {
                case "on_screen" -> DataResult.success(OnScreen.CODEC);
                case "off_screen" -> DataResult.success(OffScreen.CODEC);
                case "unknown" -> DataResult.success(Unknown.CODEC);
                case "terminal" -> DataResult.success(Terminal.CODEC);
                default -> DataResult.error(() -> "Unknown OrderSlotPosition type: " + type);
            }
    );

    /** Rendered at container slot {@code slot} on the Orders page. */
    record OnScreen(int slot) implements OrderSlotPosition {
        static final MapCodec<OnScreen> CODEC = RecordCodecBuilder.mapCodec(instance ->
                instance.group(Codec.INT.fieldOf("slot").forGetter(OnScreen::slot))
                        .apply(instance, OnScreen::new));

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
    record OffScreen(int logicalPos) implements OrderSlotPosition {
        static final MapCodec<OffScreen> CODEC = RecordCodecBuilder.mapCodec(instance ->
                instance.group(Codec.INT.fieldOf("logicalPos").forGetter(OffScreen::logicalPos))
                        .apply(instance, OffScreen::new));

        public OffScreen {
            if (logicalPos < 0) {
                throw new IllegalArgumentException("OffScreen logicalPos must be non-negative: " + logicalPos);
            }
        }
    }

    /** Slot position is unresolvable until the order's price is observed on screen. */
    record Unknown() implements OrderSlotPosition {
        public static final Unknown INSTANCE = new Unknown();
        static final MapCodec<Unknown> CODEC = MapCodec.unit(INSTANCE);
    }

    /** No longer part of any queue, on-screen or off — the order is {@link OrderStatus.Terminal}. */
    record Terminal() implements OrderSlotPosition {
        public static final Terminal INSTANCE = new Terminal();
        static final MapCodec<Terminal> CODEC = MapCodec.unit(INSTANCE);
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

    @Override
    default @NotNull String describe() {
        return switch (this) {
            case OnScreen(int slot) -> "slot=on-screen[pos=" + slot + "]";
            case OffScreen(int logicalPos) -> "slot=off-screen[pos=" + logicalPos + "]";
            case Unknown ignored -> "slot=unknown";
            case Terminal ignored -> "slot=terminal";
        };
    }
}
