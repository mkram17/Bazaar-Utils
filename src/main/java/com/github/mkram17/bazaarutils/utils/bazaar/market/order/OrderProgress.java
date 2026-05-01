package com.github.mkram17.bazaarutils.utils.bazaar.market.order;

import com.github.mkram17.bazaarutils.utils.Describable;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.jetbrains.annotations.NotNull;

/**
 * Coupled fill and claim state for a tracked Bazaar order, separating authoritative
 * server-confirmed counts ({@link #filled}, {@link #claimed}) from the speculative
 * client-prediction overlay ({@link #predictedFill}) in Valve's State Synchronization model.
 *
 * <p>Invariants enforced by the compact constructor:
 * <ul>
 *   <li>{@code claimed.amount() <= filled.amount()}</li>
 *   <li>{@code predictedFill == 0 || predictedFill > filled.amount()}</li>
 * </ul>
 */
public record OrderProgress(
        @NotNull UnitCount filled,
        @NotNull UnitCount claimed,
        int predictedFill
) implements Describable {
    public static final OrderProgress EMPTY = new OrderProgress(UnitCount.ZERO, UnitCount.ZERO, 0);

    public static final Codec<OrderProgress> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            UnitCount.CODEC.fieldOf("filled").forGetter(OrderProgress::filled),
            UnitCount.CODEC.fieldOf("claimed").forGetter(OrderProgress::claimed),
            Codec.INT.optionalFieldOf("predictedFill", 0).forGetter(OrderProgress::predictedFill)
    ).apply(instance, OrderProgress::new));

    public OrderProgress {
        if (claimed.amount() > filled.amount()) {
            throw new IllegalArgumentException(
                    "Claimed (%s) must not exceed confirmed filled (%s)".formatted(claimed.describe(), filled.describe()));
        }
        predictedFill = predictedFill > filled.amount() ? predictedFill : 0;
    }

    // ── Factories ────────────────────────────────────────────────────────────

    public static @NotNull OrderProgress exact(int filled, int claimed) {
        if (filled == 0 && claimed == 0) return EMPTY;
        return new OrderProgress(UnitCount.exact(filled), UnitCount.exact(claimed), 0);
    }

    public static @NotNull OrderProgress predicted(int predictedFill) {
        return predictedFill > 0
                ? new OrderProgress(UnitCount.ZERO, UnitCount.ZERO, predictedFill)
                : EMPTY;
    }

    /** Synthesizes initial progress state directly from an Orders screen entry. */
    public static @NotNull OrderProgress fromScreen(
            @NotNull UnitCount observedFill,
            @NotNull UnitCount observedClaimable,
            int capacity) {
        return EMPTY.reconcileScreen(observedFill, observedClaimable, capacity, false, false);
    }

    // ── Accessors & derived quantities ───────────────────────────────────────

    public boolean isPredicted() {
        return predictedFill > filled.amount();
    }

    public boolean isConfirmed() {
        return !isPredicted();
    }

    /** Effective fill seen by UI and book settlement: speculative if active, else confirmed. */
    public @NotNull UnitCount effectiveFill() {
        return isPredicted() ? UnitCount.exact(predictedFill) : filled;
    }

    public int filledAmount() {
        return effectiveFill().amount();
    }

    public int confirmedFilledAmount() {
        return filled.amount();
    }

    public int claimedAmount() {
        return claimed.amount();
    }

    public int unconfirmedDelta() {
        return isPredicted() ? predictedFill - filled.amount() : 0;
    }

    public boolean isFillExact() {
        return isConfirmed() && filled.isExact();
    }

    public boolean isClaimedExact() {
        return claimed.isExact();
    }

    /** Remaining unfilled units on the effective (possibly predicted) fill basis. */
    public @NotNull UnitCount unfilled(int capacity) {
        return UnitCount.exact(capacity).minus(effectiveFill().clampMax(capacity));
    }

    /**
     * Authoritative filled-but-unclaimed units, preserving the interval-dependency identity
     * {@code X - X = 0} when {@code claimed} and {@code filled} share the same truncated reading.
     */
    public @NotNull UnitCount confirmedUnclaimed() {
        if (claimed.equals(filled) || claimed.min() >= filled.max()) {
            return UnitCount.ZERO;
        }
        return filled.minus(claimed);
    }

    /** Effective unclaimed units including any speculative {@link #predictedFill}. */
    public @NotNull UnitCount predictedUnclaimed() {
        if (!isPredicted()) return confirmedUnclaimed();
        return UnitCount.exact(predictedFill).minus(claimed);
    }

    public boolean hasUnclaimedFill() {
        return !confirmedUnclaimed().isZero();
    }

    public boolean isFullyClaimed() {
        return confirmedUnclaimed().isZero();
    }

    public boolean canAdvanceTo(@NotNull UnitCount observedFill) {
        return observedFill.max() >= filled.min() && observedFill.max() >= claimed.amount();
    }

    // ── State transitions ────────────────────────────────────────────────────

    /**
     * Reconciles confirmed fill, confirmed claim, and speculative prediction against an
     * Orders screen observation in a single coupled step.
     */
    public @NotNull OrderProgress reconcileScreen(
            @NotNull UnitCount observedFill,
            @NotNull UnitCount observedClaimable,
            int capacity,
            boolean freezeClaim,
            boolean allowDownwardCorrection) {
        UnitCount clampedObsFill = observedFill.clampMax(capacity);
        UnitCount nextFill = (observedFill.isExact() && observedFill.amount() >= capacity)
                ? UnitCount.exact(capacity)
                : filled.advanceWith(clampedObsFill);

        UnitCount nextClaimed;
        if (freezeClaim) {
            nextClaimed = claimed.clampMax(nextFill.amount());
        } else if (observedClaimable.isZero()) {
            // 0 claimable proves claimed == filled: sharpen when overlapping, otherwise advance claimed.
            UnitCount narrowed = nextFill.intersect(claimed);
            if (narrowed != null) {
                nextFill = narrowed;
            }
            nextClaimed = nextFill;
        } else {
            UnitCount clampedClaimable = observedClaimable.clampMax(nextFill.max());
            UnitCount screenClaimed = nextFill.minus(clampedClaimable).clampMax(nextFill.amount());
            UnitCount narrowed = claimed.intersect(screenClaimed);

            if (narrowed != null) {
                nextClaimed = narrowed;
            } else if (allowDownwardCorrection || screenClaimed.amount() > claimed.amount()) {
                nextClaimed = screenClaimed;
            } else {
                nextClaimed = claimed;
            }
            nextClaimed = nextClaimed.clampMax(nextFill.amount());
        }

        // Coupling floor: confirmed fill cannot sit below confirmed claim.
        if (nextFill.amount() < nextClaimed.amount()) {
            nextFill = nextClaimed;
        }

        // Valve prediction reconciliation: retain prediction only if the screen's wire bounds admit it.
        int nextPredicted = isPredicted() && clampedObsFill.contains(predictedFill) && predictedFill > nextFill.amount()
                ? predictedFill
                : 0;

        if (nextFill.equals(filled) && nextClaimed.equals(claimed) && nextPredicted == predictedFill) {
            return this;
        }
        return new OrderProgress(nextFill, nextClaimed, nextPredicted);
    }

    /**
     * Applies an exact chat-confirmed claim delta.
     *
     * <p>When {@code drainedAll} is {@code true} (normal full claim rather than an inventory-capped
     * partial claim), interval intersection converges both directions:
     * <ul>
     *   <li>an exact claim inside a truncated fill's band snaps {@code filled} to exact (Bug 1B);</li>
     *   <li>a truncated claim whose band reaches an exact fill snaps {@code claimed} to exact (Bug 1A).</li>
     * </ul>
     */
    public @NotNull OrderProgress withChatClaim(int exactDelta, boolean drainedAll, int capacity) {
        if (exactDelta <= 0) return this;

        UnitCount nextClaimed = claimed.plus(exactDelta, capacity);
        UnitCount nextFill = filled;

        if (drainedAll && nextClaimed.isExact() && nextFill.contains(nextClaimed.amount())) {
            nextFill = nextClaimed;
        } else if (nextClaimed.amount() > nextFill.amount()) {
            nextFill = nextClaimed;
        }

        if (drainedAll && nextFill.isExact() && nextClaimed.contains(nextFill.amount())) {
            nextClaimed = nextFill;
        }

        if (nextClaimed.amount() > nextFill.amount()) {
            nextClaimed = nextClaimed.clampMax(nextFill.amount());
        }

        int nextPredicted = predictedFill > nextFill.amount() ? predictedFill : 0;
        if (nextFill.equals(filled) && nextClaimed.equals(claimed) && nextPredicted == predictedFill) {
            return this;
        }
        return new OrderProgress(nextFill, nextClaimed, nextPredicted);
    }

    /** Advances authoritative {@link #filled} by an exact chat-confirmed delta. */
    public @NotNull OrderProgress withChatFill(int exactDelta, int capacity) {
        if (exactDelta <= 0) return this;

        UnitCount nextFill = filled.plus(exactDelta, capacity);
        if (nextFill.amount() >= capacity) {
            nextFill = UnitCount.exact(capacity);
        }

        int nextPredicted = predictedFill > nextFill.amount() ? predictedFill : 0;
        if (nextFill.equals(filled) && nextPredicted == predictedFill) {
            return this;
        }
        return new OrderProgress(nextFill, claimed, nextPredicted);
    }

    /** Advances speculative Valve prediction without mutating authoritative {@link #filled}. */
    public @NotNull OrderProgress withPredictedFill(int estimatedDelta, int capacity) {
        if (estimatedDelta <= 0) return this;

        int nextPredicted = (int) Math.min((long) filledAmount() + estimatedDelta, capacity);
        if (nextPredicted <= filled.amount() || nextPredicted == predictedFill) {
            return this;
        }
        return new OrderProgress(filled, claimed, nextPredicted);
    }

    /** Promotes active speculative prediction to authoritative exact fill. */
    public @NotNull OrderProgress confirmPredicted() {
        return isPredicted()
                ? new OrderProgress(UnitCount.exact(predictedFill), claimed, 0)
                : this;
    }

    @Override
    public @NotNull String describe() {
        return isPredicted()
                ? "%d?(base=%s)".formatted(predictedFill, filled.describe())
                : filled.describe();
    }
}
