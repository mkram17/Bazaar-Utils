package com.github.mkram17.bazaarutils.data.bazaar.book;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.features.dev.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DeveloperTool;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderQuantity;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugSelect;

import java.util.function.Function;
import java.util.stream.Collector;

/**
 * One price's aggregate state in the order book: total volume, the number of
 * distinct orders resting there, and the {@link BazaarDataOrigin} of whichever
 * write most recently confirmed those figures.
 */
public record PriceLevel<O extends BazaarDataOrigin>(
        double pricePerUnit,
        long totalVolume,
        int orderCount,
        @NotNull O origin
) implements Describable {
    public PriceLevel {
        if (!Double.isFinite(pricePerUnit) || pricePerUnit < 0.0) {
            throw new IllegalArgumentException("PriceLevel pricePerUnit must be finite and non-negative: " + pricePerUnit);
        }
        if (totalVolume < 0) {
            throw new IllegalArgumentException("PriceLevel totalVolume must be non-negative: " + totalVolume);
        }
        if (orderCount < 0) {
            throw new IllegalArgumentException("PriceLevel orderCount must be non-negative: " + orderCount);
        }
    }

    /**
     * Constructs a {@link PriceLevel} at {@code pricePerUnit} from its aggregate
     * {@link Occupancy} and provenance {@code origin}.
     */
    public static <O extends BazaarDataOrigin> PriceLevel<O> of(
            double pricePerUnit, @NotNull Occupancy occupancy, @NotNull O origin) {
        return new PriceLevel<>(pricePerUnit, occupancy.totalVolume(), occupancy.orderCount(), origin);
    }

    /**
     * Lattice-ordered commutative monoid over {@code (minVolume, totalVolume, maxVolume, orderCount)},
     * representing an aggregate market level, a set of player orders occupying a level (with
     * lower and upper rounding bounds from truncated fills), or an external residual via {@link #monus}.
     */
    public record Occupancy(long minVolume, long totalVolume, long maxVolume, int orderCount) implements Describable {
        public static final Occupancy EMPTY = new Occupancy(0L, 0L, 0L, 0);

        public Occupancy {
            if (minVolume < 0L) {
                throw new IllegalArgumentException("Occupancy minVolume must be non-negative: " + minVolume);
            }
            if (totalVolume < minVolume) {
                throw new IllegalArgumentException(
                        "Occupancy totalVolume (%d) must be >= minVolume (%d)".formatted(totalVolume, minVolume));
            }
            if (maxVolume < totalVolume) {
                throw new IllegalArgumentException(
                        "Occupancy maxVolume (%d) must be >= totalVolume (%d)".formatted(maxVolume, totalVolume));
            }
            if (orderCount < 0) {
                throw new IllegalArgumentException("Occupancy orderCount must be non-negative: " + orderCount);
            }
        }

        public Occupancy(long totalVolume, int orderCount) {
            this(totalVolume, totalVolume, totalVolume, orderCount);
        }

        public static @NotNull Occupancy of(long totalVolume, int orderCount) {
            return of(totalVolume, totalVolume, totalVolume, orderCount);
        }

        public static @NotNull Occupancy of(long minVolume, long totalVolume, long maxVolume, int orderCount) {
            return (minVolume == 0L && totalVolume == 0L && maxVolume == 0L && orderCount == 0)
                    ? EMPTY
                    : new Occupancy(minVolume, totalVolume, maxVolume, orderCount);
        }

        public static @NotNull Occupancy of(@NotNull OrderQuantity volume, int orderCount) {
            return of(volume.minAmount(), volume.amount(), volume.maxAmount(), orderCount);
        }

        public boolean hasVolume() {
            return totalVolume > 0L;
        }

        public boolean isExact() {
            return minVolume == maxVolume;
        }

        public long lowerSlack() {
            return totalVolume - minVolume;
        }

        public long upperSlack() {
            return maxVolume - totalVolume;
        }


        /** Commutative monoid sum under identity {@link #EMPTY}. */
        public @NotNull Occupancy plus(@NotNull Occupancy other) {
            if (this.equals(EMPTY)) return other;
            if (other.equals(EMPTY)) return this;

            return new Occupancy(
                    minVolume + other.minVolume,
                    totalVolume + other.totalVolume,
                    maxVolume + other.maxVolume,
                    orderCount + other.orderCount);
        }

        /** Residuated truncated subtraction {@code max(0, this - other)} along volume interval and order count. */
        public @NotNull Occupancy monus(@NotNull Occupancy other) {
            if (other.equals(EMPTY)) return this;

            long newTotal = Math.max(0L, totalVolume - other.totalVolume);
            long newMin = Math.min(newTotal, Math.max(0L, minVolume - other.maxVolume));
            long newMax = Math.max(newTotal, maxVolume - other.minVolume);
            return of(newMin, newTotal, newMax, Math.max(0, orderCount - other.orderCount));
        }

        /** Bounded join-semilattice supremum {@code (max(minVolume), max(totalVolume), max(maxVolume), max(orderCount))}. */
        public @NotNull Occupancy join(@NotNull Occupancy other) {
            if (this.equals(EMPTY)) return other;
            if (other.equals(EMPTY)) return this;

            return of(
                    Math.max(minVolume, other.minVolume),
                    Math.max(totalVolume, other.totalVolume),
                    Math.max(maxVolume, other.maxVolume),
                    Math.max(orderCount, other.orderCount));
        }

        /** {@code true} when {@code this}'s upper envelope covers {@code floor} along every coordinate observed by {@code basis}. */
        public boolean covers(@NotNull Occupancy floor, @NotNull Basis basis) {
            return maxVolume >= floor.totalVolume
                    && (basis == Basis.VOLUME_ONLY || orderCount >= floor.orderCount);
        }

        /** Componentwise {@code >=} check across both volume and order count. */
        public boolean covers(@NotNull Occupancy floor) {
            return covers(floor, Basis.VOLUME_AND_COUNT);
        }


        /** Folds {@code items} into a single {@link Occupancy} using the additive monoid. */
        public static <T> @NotNull Occupancy foldMap(
                @NotNull Iterable<? extends T> items,
                @NotNull Function<? super T, Occupancy> mapper) {
            long min = 0L;
            long volume = 0L;
            long max = 0L;
            int count = 0;
            for (T item : items) {
                Occupancy part = mapper.apply(item);
                min += part.minVolume();
                volume += part.totalVolume();
                max += part.maxVolume();
                count += part.orderCount();
            }

            return of(min, volume, max, count);
        }

        /** Stream {@link Collector} folding mapped {@link Occupancy} values under {@link #plus}. */
        public static <T> @NotNull Collector<T, ?, Occupancy> summing(@NotNull Function<? super T, Occupancy> mapper) {
            final class Acc {
                long min;
                long volume;
                long max;
                int count;
            }

            return Collector.of(
                    Acc::new,
                    (acc, item) -> {
                        Occupancy part = mapper.apply(item);
                        acc.min += part.minVolume();
                        acc.volume += part.totalVolume();
                        acc.max += part.maxVolume();
                        acc.count += part.orderCount();
                    },
                    (left, right) -> {
                        left.min += right.min;
                        left.volume += right.volume;
                        left.max += right.max;
                        left.count += right.count;
                        return left;
                    },
                    acc -> of(acc.min, acc.volume, acc.max, acc.count),
                    Collector.Characteristics.UNORDERED
            );
        }

        @Override
        public @NotNull String describe() {
            return !isExact()
                    ? "%d (%d..%d)x in %d orders".formatted(totalVolume, minVolume, maxVolume, orderCount)
                    : "%dx in %d orders".formatted(totalVolume, orderCount);
        }
    }

    /**
     * Selects which coordinates of {@link Occupancy} are observed when comparing two
     * levels or evaluating player ownership/exclusivity: both {@code totalVolume} and
     * {@code orderCount}, or {@code totalVolume} alone.
     */
    public enum Basis implements Describable {
        VOLUME_AND_COUNT("Total Amount + Order Count"),
        VOLUME_ONLY("Total Amount");

        private final String label;

        Basis(String label) {
            this.label = label;
        }

        @Override
        public @NotNull String describe() {
            return label;
        }


        /** {@code true} when {@code market} exceeds {@code toleratedSelf} on any observed coordinate. */
        public boolean hasExternal(@NotNull Occupancy market, @NotNull Occupancy toleratedSelf) {
            return !toleratedSelf.covers(market, this);
        }

        /**
         * {@code true} when {@code expected} covers {@code market} under this basis — i.e.,
         * {@code market} carries no excess volume beyond {@code expected} and, under
         * {@link #VOLUME_AND_COUNT}, no more orders than {@code expected}.
         */
        public boolean isExclusive(@NotNull Occupancy market, @NotNull Occupancy expected) {
            return expected.covers(market, this);
        }
    }

    @DeveloperTool
    public static final DebugSelect<Basis> OWNERSHIP_BASIS = DeveloperTools.select(
            "data/book/level_ownership_basis",
            "How market price levels are compared against own order occupancy (PricingPosition, PriceInfo, FillInference).",
            Basis.VOLUME_AND_COUNT
    );

    @DeveloperTool
    public static final DebugSelect<Basis> EQUALITY_BASIS = DeveloperTools.select(
            "data/book/level_equality_basis",
            "How two market price levels are compared for substantive equality (agreesWith, sameTradableState, layersDisagree).",
            Basis.VOLUME_AND_COUNT
    );

    /** Active comparison basis for market-to-market level equality ({@link #agreesWith}, {@link #sameTradableState}). */
    public static @NotNull Basis equalityBasis() {
        return EQUALITY_BASIS.get();
    }

    /** Active comparison basis for market-to-own ownership and exclusivity ({@link #isExclusivelyOccupiedBy}). */
    public static @NotNull Basis ownershipBasis() {
        return OWNERSHIP_BASIS.get();
    }

    /** Aggregate {@code (totalVolume, orderCount)} carried by this level. */
    public @NotNull Occupancy occupancy() {
        return Occupancy.of(totalVolume, orderCount);
    }

    /**
     * Returns {@code true} when this level lies past {@code boundary} in the
     * direction a walk over {@code type}'s side is allowed to travel,
     * signaling that the walk should stop rather than consume it.
     */
    public boolean exceedsBoundary(PriceType type, double boundary) {
        return !type.atLeastAsGood(pricePerUnit, boundary);
    }

    /** Returns {@code true} when this level carries volume worth trading against. */
    public boolean hasLiquidity() {
        return totalVolume > 0L;
    }

    /** Returns {@code level} when it {@link #hasLiquidity()}, or {@code null} when absent or empty. */
    public static @Nullable PriceLevel<?> tradableOrNull(@Nullable PriceLevel<?> level) {
        return (level != null && level.hasLiquidity()) ? level : null;
    }

    /**
     * Returns {@code true} when {@code a} and {@code b} represent the same visible
     * tradable state under {@code basis}, treating {@code null} and zero-volume levels
     * identically as absent.
     */
    public static boolean sameTradableState(@Nullable PriceLevel<?> a, @Nullable PriceLevel<?> b, @NotNull Basis basis) {
        var left = tradableOrNull(a);
        var right = tradableOrNull(b);
        if (left == right) return true;
        if (left == null || right == null) return false;

        return left.agreesWith(right, basis);
    }

    /**
     * Returns {@code true} when {@code a} and {@code b} represent the same visible
     * tradable state under {@link #equalityBasis()}.
     */
    public static boolean sameTradableState(@Nullable PriceLevel<?> a, @Nullable PriceLevel<?> b) {
        return sameTradableState(a, b, equalityBasis());
    }

    /**
     * Returns {@code true} when {@code other} describes the same substantive market
     * state as this level under {@code basis}. Deliberately narrower than
     * {@link #equals}, which also compares {@code pricePerUnit} and provenance.
     */
    public boolean agreesWith(@NotNull PriceLevel<?> other, @NotNull Basis basis) {
        return switch (basis) {
            case VOLUME_AND_COUNT -> this.totalVolume == other.totalVolume && this.orderCount == other.orderCount;
            case VOLUME_ONLY -> this.totalVolume == other.totalVolume;
        };
    }

    /** @see #agreesWith(PriceLevel, Basis) */
    public boolean agreesWith(@NotNull PriceLevel<?> other) {
        return agreesWith(other, equalityBasis());
    }

    /** {@code true} when {@code expected} covers this level under {@code basis}, allowing safe shortfall inference. */
    public boolean isExclusivelyOccupiedBy(@NotNull Occupancy expected, @NotNull Basis basis) {
        return basis.isExclusive(occupancy(), expected);
    }

    /** @see #isExclusivelyOccupiedBy(Occupancy, Basis) */
    public boolean isExclusivelyOccupiedBy(@NotNull Occupancy expected) {
        return isExclusivelyOccupiedBy(expected, ownershipBasis());
    }

    @Override
    public @NotNull String describe() {
        return "%dx in %d orders @ %s (%s)".formatted(
                totalVolume, orderCount, Describable.formatPrice(pricePerUnit), origin.describe());
    }
}
