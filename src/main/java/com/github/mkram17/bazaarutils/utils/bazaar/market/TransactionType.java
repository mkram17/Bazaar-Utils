package com.github.mkram17.bazaarutils.utils.bazaar.market;

import com.github.mkram17.bazaarutils.utils.codecs.EnumCodec;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import lombok.Getter;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;

/**
 * Describes a bazaar transaction using both its side (buy/sell) and method (instant/order).
 *
 * <p>The resolved {@link PriceType} depends on both values: instant transactions use the same
 * market side, while order transactions target the opposite side of the book.</p>
 *
 * <p>Two helper comparison methods are provided:
 * <ul>
 *   <li>{@link #is(TransactionType)} compares market-bucket equivalence by comparing the
 *       resolved {@link PriceType} (i.e. whether two TransactionType instances map to the
 *       same market bucket).</li>
 *   <li>{@link #isStrictly(TransactionType)} compares the concrete intent by requiring both the
 *       same {@link Method} and the same {@link Side} (exact side+method equality).</li>
 * </ul>
 */
public final class TransactionType {

    public static final TransactionType SELL_OFFER = new TransactionType(Side.SELL, Method.ORDER);

    public static final TransactionType BUY_ORDER = new TransactionType(Side.BUY, Method.ORDER);

    public static final TransactionType INSTANT_SELL = new TransactionType(Side.SELL, Method.INSTANT);

    public static final TransactionType INSTANT_BUY = new TransactionType(Side.BUY, Method.INSTANT);

    public static final Codec<TransactionType> CODEC = Codec.STRING.comapFlatMap(
            TransactionType::fromCodecName,
            TransactionType::codecName
    );

    private @NotNull String codecName() {
        return switch (method) {
            case ORDER -> side == Side.BUY ? "BUY_ORDER" : "SELL_OFFER";
            case INSTANT -> side == Side.BUY ? "INSTANT_BUY" : "INSTANT_SELL";
        };
    }

    private static @NotNull DataResult<TransactionType> fromCodecName(@NotNull String raw) {
        return switch (raw) {
            case "BUY_ORDER" -> DataResult.success(BUY_ORDER);
            case "SELL_OFFER" -> DataResult.success(SELL_OFFER);
            case "INSTANT_BUY" -> DataResult.success(INSTANT_BUY);
            case "INSTANT_SELL" -> DataResult.success(INSTANT_SELL);
            default -> DataResult.error(() -> "Unknown TransactionType: " + raw);
        };
    }

    /**
     * Player intent side of the transaction.
     */
    public enum Side {
        BUY,
        SELL;

        public static final Codec<Side> CODEC = EnumCodec.of(Side.class);

        /**
         * Returns the opposite player intent side.
         */
        public @NotNull Side opposite() {
            return this == BUY ? SELL : BUY;
        }

        /**
         * Maps this side to the matching instant market bucket.
         */
        public @NotNull PriceType asPriceType() {
            return this == BUY ? PriceType.INSTABUY : PriceType.INSTASELL;
        }

        @Override
        public @NotNull String toString() {
            return this == BUY ? "Buy" : "Sell";
        }
    }

    public enum Method {
        INSTANT,
        ORDER;

        @Override
        public @NotNull String toString() {
            return this == INSTANT ? "Instant" : "Order";
        }
    }

    //TransactionType
    @Getter
    private final @NotNull PriceType priceType;

    @Getter
    private final @NotNull Side side;

    @Getter
    private final @NotNull Method method;

    private TransactionType(@NotNull Side side, @NotNull Method method) {
        this.side = side; this.method = method;
        this.priceType = resolvePriceType(side, method);
    }

    public static @NotNull TransactionType of(@NotNull Side side, @NotNull Method method) {
        return switch (method) {
            case ORDER -> side == Side.BUY ? BUY_ORDER : SELL_OFFER;
            case INSTANT -> side == Side.BUY ? INSTANT_BUY : INSTANT_SELL;
        };
    }

    /**
     * Resolves the {@link PriceType} for this side+method pair.
     * Instant transactions use the same side; orders use the opposite side.
     */
    public static @NotNull PriceType resolvePriceType(@NotNull Side side, @NotNull Method method) {
        if (method == Method.INSTANT) return side.asPriceType();
        else return side.asPriceType().opposite();
    }

    public boolean higherIsBetter() {
        return priceType.higherIsBetter();
    }

    public boolean isInstant() {
        return method == Method.INSTANT;
    }

    public boolean isOrder() {
        return method == Method.ORDER;
    }

    public boolean isBuy() {
        return side == Side.BUY;
    }

    public boolean isSell() {
        return side == Side.SELL;
    }

    /**
     * Helper to easily check if this transaction resolves to a specific PriceType.
     */
    public boolean is(@NotNull PriceType targetPriceType) {
        return this.priceType == targetPriceType;
    }

    /**
     * Checks whether this transaction resolves to the same {@link PriceType} as the target.
     *
     * <p>This compares market bucket equivalence, not exact side/method identity.</p>
     */
     public boolean is(@NotNull TransactionType targetTransactionType) {
         return this.priceType == targetTransactionType.getPriceType();
     }

    /**
     * Checks whether this transaction is strictly the same as the target.
     *
     * <p>Unlike {@link #is(TransactionType)}, which considers two transactions equivalent when
     * they resolve to the same market {@link PriceType}, this method requires exact equality
     * of both the {@link Method} (INSTANT/ORDER) and the {@link Side} (BUY/SELL). Use this
     * when you need to distinguish, for example, an ORDER-buy ({@link #BUY_ORDER}) from an
     * INSTANT-sell ({@link #INSTANT_SELL}) even though both map to {@link PriceType#INSTASELL}.</p>
     *
     * @param targetTransactionType transaction to compare against
     * @return {@code true} when method and side are identical
     */
    public boolean isStrictly(@NotNull TransactionType targetTransactionType) {
        return this.method == targetTransactionType.getMethod() && this.side == targetTransactionType.getSide();
    }

    @Override
    public boolean equals(Object obj) {
        return this == obj || (obj instanceof TransactionType other && this.side == other.side && this.method == other.method);
    }

    @Override
    public int hashCode() {
        return Objects.hash(side, method);
    }

    @Override
    public @NotNull String toString() {
        return method + " " + side;
    }
}