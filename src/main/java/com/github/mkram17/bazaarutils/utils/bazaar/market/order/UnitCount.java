package com.github.mkram17.bazaarutils.utils.bazaar.market.order;

import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.bazaar.market.AbbreviationScale;
import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.util.InclusiveRange;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Closed integer unit interval {@code [min, max]} backed by Mojang's {@link InclusiveRange},
 * paired with a nominal {@link #amount()} for display and book-level accounting.
 *
 * <p>Exact counts satisfy {@code min() == max() == amount()}. Screen-abbreviated counts
 * ({@code "70.6k"}, {@code "12.4k coins"}) are converted into their wire-preimage bounds once
 * at parse time via {@link #fromItemWire} / {@link #fromCoinWire}, so downstream matching and
 * reconciliation operate purely on closed integer intervals.
 */
public record UnitCount(int amount, @NotNull InclusiveRange<Integer> bounds) implements Describable {
    public static final UnitCount ZERO = new UnitCount(0, new InclusiveRange<>(0));

    /** Half-step and step of Hypixel's unabbreviated 0.1-coin display rounding. */
    private static final double UNABBREVIATED_COIN_HALF_STEP = 0.05;
    private static final double UNABBREVIATED_COIN_STEP = 0.1;

    private static final Codec<UnitCount> BOUNDED_CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.INT.fieldOf("amount").forGetter(UnitCount::amount),
            InclusiveRange.INT.fieldOf("bounds").forGetter(UnitCount::bounds)
    ).apply(instance, UnitCount::new));

    /** Encodes exact counts as a plain JSON int and bounded counts as {@code {amount, bounds}}. */
    public static final Codec<UnitCount> CODEC = Codec.either(Codec.INT, BOUNDED_CODEC).xmap(
            either -> either.map(UnitCount::exact, bounded -> bounded),
            unit -> unit.isExact() ? Either.left(unit.amount()) : Either.right(unit)
    );

    public UnitCount {
        int min = bounds.minInclusive();
        int max = bounds.maxInclusive();
        if (min < 0 || amount < min || amount > max) {
            throw new IllegalArgumentException(
                    "Invalid UnitCount: amount=%d [%d, %d]".formatted(amount, min, max));
        }
    }

    // ── Factories ────────────────────────────────────────────────────────────

    public static @NotNull UnitCount exact(int amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("Exact UnitCount must be non-negative: " + amount);
        }
        return amount == 0 ? ZERO : new UnitCount(amount, new InclusiveRange<>(amount));
    }

    public static @NotNull UnitCount of(int amount, int min, int max) {
        return min == max ? exact(min) : new UnitCount(amount, new InclusiveRange<>(min, max));
    }

    /**
     * Parses an abbreviated item count (e.g. {@code "70.6k"}) into the convex hull
     * {@code [nominal - halfStep, nominal + step - 1]} covering both Hypixel rounding and
     * floor-truncation.
     */
    public static @NotNull UnitCount fromItemWire(int amount, @Nullable String wireToken) {
        if (amount < 0) {
            throw new IllegalArgumentException("Wire UnitCount amount must be non-negative: " + amount);
        }

        int nominal = wireNominal(amount, wireToken);
        AbbreviationScale scale = scaleFor(nominal, wireToken);
        int min = Math.min(amount, clampSub(nominal, scale.halfStep()));
        int max = Math.max(amount, clampAdd(nominal, Math.max(0L, scale.step() - 1L)));

        return of(amount, min, max);
    }

    /**
     * Parses a coin-derived claimable unit count into the convex hull of integer units whose
     * post-tax coin total quantizes to the displayed token.
     */
    public static @NotNull UnitCount fromCoinWire(
            int amount,
            double pricePostTax,
            @Nullable AbbreviationScale coinScale) {
        if (amount < 0) {
            throw new IllegalArgumentException("Coin wire UnitCount amount must be non-negative: " + amount);
        }
        if (!Double.isFinite(pricePostTax) || pricePostTax <= 0.0) {
            throw new IllegalArgumentException("pricePostTax must be finite and positive: " + pricePostTax);
        }

        double coinHalfStep = coinScale != null ? coinScale.halfStep() : UNABBREVIATED_COIN_HALF_STEP;
        double coinStep = coinScale != null ? coinScale.step() : UNABBREVIATED_COIN_STEP;
        long unitHalfStep = Math.max(1L, (long) Math.ceil(coinHalfStep / pricePostTax));
        long unitStep = Math.max(1L, (long) Math.ceil(coinStep / pricePostTax));

        int min = clampSub(amount, unitHalfStep);
        int max = clampAdd(amount, Math.max(0L, unitStep - 1L));

        return of(amount, min, max);
    }

    // ── Accessors & predicates ───────────────────────────────────────────────

    public int min() {
        return bounds.minInclusive();
    }

    public int max() {
        return bounds.maxInclusive();
    }

    public boolean isExact() {
        return min() == max();
    }

    public boolean isTruncated() {
        return min() < max();
    }

    public boolean isZero() {
        return max() == 0;
    }

    public int lowerSlack() {
        return amount - min();
    }

    public int upperSlack() {
        return max() - amount;
    }

    public int maxSlack() {
        return Math.max(lowerSlack(), upperSlack());
    }

    public boolean contains(int units) {
        return bounds.isValueInRange(units);
    }

    public boolean contains(int units, int extraSlack) {
        int slack = Math.max(0, extraSlack);
        long low = Math.max(0L, (long) min() - slack);
        long high = (long) max() + slack;

        return units >= low && units <= high;
    }

    public boolean overlaps(@NotNull UnitCount other) {
        return min() <= other.max() && other.min() <= max();
    }

    // ── Interval & lattice operations ────────────────────────────────────────

    /** Meet (intersection) of two overlapping intervals, or {@code null} when disjoint. */
    public @Nullable UnitCount intersect(@NotNull UnitCount other) {
        int lo = Math.max(min(), other.min());
        int hi = Math.min(max(), other.max());
        if (lo > hi) return null;

        int nextNominal = isExact() ? amount
                : other.isExact() ? other.amount
                : Math.clamp(other.amount, lo, hi);

        return of(nextNominal, lo, hi);
    }

    /**
     * Monotonic refinement for confirmed fills: intersects when overlapping (preserving exactness
     * and tightening uncertainty), advances when {@code incoming} sits strictly above {@code this},
     * and ignores stale strictly-lower readings.
     */
    public @NotNull UnitCount advanceWith(@NotNull UnitCount incoming) {
        UnitCount narrowed = intersect(incoming);
        if (narrowed != null) return narrowed;

        return incoming.min() > max() ? incoming : this;
    }

    /** Convex hull spanning both {@code this} and {@code other}. */
    public @NotNull UnitCount spanWith(@NotNull UnitCount other) {
        return of(Math.max(amount, other.amount), Math.min(min(), other.min()), Math.max(max(), other.max()));
    }

    /** Adds an exact non-negative {@code delta}, clamped at {@code ceiling}. */
    public @NotNull UnitCount plus(int exactDelta, int ceiling) {
        if (exactDelta <= 0) return this;

        int nextMin = (int) Math.min((long) min() + exactDelta, ceiling);
        int nextMax = (int) Math.min((long) max() + exactDelta, ceiling);
        int nextAmount = (int) Math.min((long) amount + exactDelta, ceiling);

        return of(nextAmount, nextMin, nextMax);
    }

    /** Non-negative closed-interval difference {@code max(0, this - subtrahend)}. */
    public @NotNull UnitCount minus(@NotNull UnitCount subtrahend) {
        if (subtrahend.isZero()) return this;

        int nominal = Math.max(0, amount - subtrahend.amount);
        int lo = Math.max(0, min() - subtrahend.max());
        int hi = Math.max(0, max() - subtrahend.min());

        return of(nominal, lo, hi);
    }

    /** Tightens {@code amount}, {@code min()}, and {@code max()} to sit at or below {@code ceiling}. */
    public @NotNull UnitCount clampMax(int ceiling) {
        if (ceiling < 0) {
            throw new IllegalArgumentException("Ceiling must be non-negative: " + ceiling);
        }
        if (max() <= ceiling) return this;

        return of(Math.min(amount, ceiling), Math.min(min(), ceiling), ceiling);
    }

    @Override
    public @NotNull String describe() {
        return isExact() ? Integer.toString(amount) : amount + "~";
    }

    // ── Private wire helpers ─────────────────────────────────────────────────

    private static @NotNull AbbreviationScale scaleFor(int amount, @Nullable String wireToken) {
        AbbreviationScale fromToken = AbbreviationScale.fromSuffix(wireToken);
        return fromToken != null ? fromToken : AbbreviationScale.forMagnitude(amount);
    }

    private static int wireNominal(int amount, @Nullable String wireToken) {
        if (wireToken == null || wireToken.isEmpty()) return amount;
        try {
            return AbbreviationScale.parseInt(wireToken);
        } catch (NumberFormatException ignored) {
            return amount;
        }
    }

    private static int clampSub(int amount, long delta) {
        return (int) Math.max(0L, (long) amount - Math.min(delta, Integer.MAX_VALUE));
    }

    private static int clampAdd(int amount, long delta) {
        return (int) Math.min((long) amount + Math.min(delta, Integer.MAX_VALUE), Integer.MAX_VALUE);
    }
}
