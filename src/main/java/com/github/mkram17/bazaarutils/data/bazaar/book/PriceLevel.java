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
     * Lattice-ordered commutative monoid over {@code (totalVolume, maxVolume, orderCount)},
     * representing an aggregate market level, a set of player orders occupying a level (with
     * optional upper rounding envelope from truncated fills), or an external residual via {@link #monus}.
     */
    public record Occupancy(long totalVolume, long maxVolume, int orderCount) implements Describable {
        public static final Occupancy EMPTY = new Occupancy(0L, 0L, 0);

        public Occupancy {
            if (totalVolume < 0L) {
                throw new IllegalArgumentException("Occupancy totalVolume must be non-negative: " + totalVolume);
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
            this(totalVolume, totalVolume, orderCount);
        }

        public static @NotNull Occupancy of(long totalVolume, int orderCount) {
            return of(totalVolume, totalVolume, orderCount);
        }

        public static @NotNull Occupancy of(long totalVolume, long maxVolume, int orderCount) {
            return (totalVolume == 0L && maxVolume == 0L && orderCount == 0)
                    ? EMPTY
                    : new Occupancy(totalVolume, maxVolume, orderCount);
        }

        public static @NotNull Occupancy of(@NotNull OrderQuantity volume, int orderCount) {
            return of(volume.amount(), volume.maxAmount(), orderCount);
        }

        public boolean hasVolume() {
            return totalVolume > 0L;
        }

        /** Commutative monoid sum under identity {@link #EMPTY}. */
        public @NotNull Occupancy plus(@NotNull Occupancy other) {
            if (this.equals(EMPTY)) return other;
            if (other.equals(EMPTY)) return this;

            return new Occupancy(totalVolume + other.totalVolume, maxVolume + other.maxVolume, orderCount + other.orderCount);
        }

        /** Residuated truncated subtraction {@code max(0, this - other)} along volume and order count. */
        public @NotNull Occupancy monus(@NotNull Occupancy other) {
            if (other.equals(EMPTY)) return this;

            long newTotal = Math.max(0L, totalVolume - other.totalVolume);
            long newMax = Math.max(newTotal, maxVolume - other.totalVolume);
            return of(newTotal, newMax, Math.max(0, orderCount - other.orderCount));
        }

        /** Bounded join-semilattice supremum {@code (max(totalVolume), max(maxVolume), max(orderCount))}. */
        public @NotNull Occupancy join(@NotNull Occupancy other) {
            if (this.equals(EMPTY)) return other;
            if (other.equals(EMPTY)) return this;

            return of(Math.max(totalVolume, other.totalVolume), Math.max(maxVolume, other.maxVolume), Math.max(orderCount, other.orderCount));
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

        public boolean isEmpty(@NotNull Basis basis) {
            return basis.isEmpty(this);
        }

        public boolean matches(@NotNull Occupancy other, @NotNull Basis basis) {
            return basis.equivalent(this, other);
        }

        /** Folds {@code items} into a single {@link Occupancy} using the additive monoid. */
        public static <T> @NotNull Occupancy foldMap(
                @NotNull Iterable<? extends T> items,
                @NotNull Function<? super T, Occupancy> mapper) {
            long volume = 0L;
            long max = 0L;
            int count = 0;
            for (T item : items) {
                Occupancy part = mapper.apply(item);
                volume += part.totalVolume();
                max += part.maxVolume();
                count += part.orderCount();
            }

            return of(volume, max, count);
        }

        /** Stream {@link Collector} folding mapped {@link Occupancy} values under {@link #plus}. */
        public static <T> @NotNull Collector<T, ?, Occupancy> summing(@NotNull Function<? super T, Occupancy> mapper) {
            final class Acc {
                long volume;
                long max;
                int count;
            }

            return Collector.of(
                    Acc::new,
                    (acc, item) -> {
                        Occupancy part = mapper.apply(item);
                        acc.volume += part.totalVolume();
                        acc.max += part.maxVolume();
                        acc.count += part.orderCount();
                    },
                    (left, right) -> {
                        left.volume += right.volume;
                        left.max += right.max;
                        left.count += right.count;
                        return left;
                    },
                    acc -> of(acc.volume, acc.max, acc.count),
                    Collector.Characteristics.UNORDERED
            );
        }

        @Override
        public @NotNull String describe() {
            return maxVolume > totalVolume
                    ? "%d..%dx in %d orders".formatted(totalVolume, maxVolume, orderCount)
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

        /** {@code true} when {@code occupancy} carries no observable state under this basis. */
        public boolean isEmpty(@NotNull Occupancy occupancy) {
            return switch (this) {
                case VOLUME_AND_COUNT -> occupancy.totalVolume() == 0L && occupancy.orderCount() == 0;
                case VOLUME_ONLY -> occupancy.totalVolume() == 0L;
            };
        }

        /** Equivalence relation between {@code a} and {@code b} under this basis. */
        public boolean equivalent(@NotNull Occupancy a, @NotNull Occupancy b) {
            return switch (this) {
                case VOLUME_AND_COUNT -> a.totalVolume() == b.totalVolume() && a.orderCount() == b.orderCount();
                case VOLUME_ONLY -> a.totalVolume() == b.totalVolume();
            };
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

    /** Active comparison basis for market-to-own ownership and exclusivity ({@link #hasExternalCompetition}, {@link #isExclusivelyOccupiedBy}). */
    public static @NotNull Basis ownershipBasis() {
        return OWNERSHIP_BASIS.get();
    }

    /** Aggregate {@code (totalVolume, orderCount)} carried by this level. */
    public @NotNull Occupancy occupancy() {
        return Occupancy.of(totalVolume, orderCount);
    }

    /**
     * Returns a copy with {@code amount} added to volume and the order count
     * raised by one, stamped with a fresh origin, the confirmation
     * that one more order now occupies this price.
     */
    public PriceLevel<BazaarDataOrigin.UserPositionEvent> withPlacementIncrement(long amount, @NotNull BazaarDataOrigin.UserPositionEvent origin) {
        if (amount <= 0) {
            throw new IllegalArgumentException("Placement increment amount must be positive: " + amount);
        }

        return of(pricePerUnit, occupancy().plus(Occupancy.of(amount, 1)), origin);
    }

    /**
     * Returns a copy with volume reduced by {@code amount}, floored at zero,
     * and stamped with {@code origin}.
     *
     * <p>{@code terminal} marks a decrement that removes an order from this
     * price entirely — a completed fill, a cancel, an expiry — as opposed to
     * an ordinary partial fill, which leaves the order still resting here.
     * Reaching zero volume always clears {@code orderCount} to {@code 0}
     * regardless of {@code terminal}, since an empty price level cannot hold
     * live orders.
     */
    public PriceLevel<BazaarDataOrigin.UserPositionEvent> withVolumeDecrement(long amount, boolean terminal, @NotNull BazaarDataOrigin.UserPositionEvent origin) {
        if (amount < 0) {
            throw new IllegalArgumentException("Volume decrement amount must be non-negative: " + amount);
        }

        Occupancy remaining = occupancy().monus(Occupancy.of(amount, terminal ? 1 : 0));

        return of(pricePerUnit, remaining.hasVolume() ? remaining : Occupancy.EMPTY, origin);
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
        return this.occupancy().matches(other.occupancy(), basis);
    }

    /** @see #agreesWith(PriceLevel, Basis) */
    public boolean agreesWith(@NotNull PriceLevel<?> other) {
        return agreesWith(other, equalityBasis());
    }

    /** {@code true} when external competition beyond {@code owned} rests at this level under {@code basis}. */
    public boolean hasExternalCompetition(@NotNull Occupancy owned, @NotNull Basis basis) {
        return basis.hasExternal(occupancy(), owned);
    }

    /** @see #hasExternalCompetition(Occupancy, Basis) */
    public boolean hasExternalCompetition(@NotNull Occupancy owned) {
        return hasExternalCompetition(owned, ownershipBasis());
    }

    /** {@code true} when {@code expected} covers this level under {@code basis}, allowing safe shortfall inference. */
    public boolean isExclusivelyOccupiedBy(@NotNull Occupancy expected, @NotNull Basis basis) {
        return basis.isExclusive(occupancy(), expected);
    }

    /** @see #isExclusivelyOccupiedBy(Occupancy, Basis) */
    public boolean isExclusivelyOccupiedBy(@NotNull Occupancy expected) {
        return isExclusivelyOccupiedBy(expected, ownershipBasis());
    }

    /**
     * Returns {@code true} when {@code incoming} carries fresher or higher-authority
     * provenance than {@code existing} in {@code base} — even if both agree on volume
     * and order count. Advancing {@code base}'s origin keeps timestamps fresh so stale
     * overlays can be retired once a newer snapshot clears their grace window.
     */
    public static boolean canAdvanceOrigin(
            PriceLevel<? extends BazaarDataOrigin.Snapshot> existing,
            PriceLevel<? extends BazaarDataOrigin.Snapshot> incoming) {
        if (!incoming.origin().outranks(existing.origin())) return false;

        return incoming.origin().timestamp() > existing.origin().timestamp()
                || (existing.origin() instanceof BazaarDataOrigin.PageSummary
                    && incoming.origin() instanceof BazaarDataOrigin.ApiSnapshot);
    }

    @Override
    public @NotNull String describe() {
        return "%dx in %d orders @ %s (%s)".formatted(
                totalVolume, orderCount, Describable.formatPrice(pricePerUnit), origin.describe());
    }
}
