package com.github.mkram17.bazaarutils.utils.bazaar.market.order;

import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.bazaar.market.AbbreviationScale;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.function.IntFunction;

/**
 * Unified sealed hierarchy for every integer unit count carried on or parsed for a Bazaar order.
 *
 * <p>Every subtype is a closed integer interval {@code [minAmount, maxAmount]} paired with a
 * nominal {@link #amount()}:
 * <ul>
 *   <li>{@link Exact} / {@link Bounded} — plain or derived arithmetic quantities (e.g. unfilled,
 *       unclaimed, expected flip volume, book occupancy).</li>
 *   <li>{@link Fill} — tracked filled unit count paired with provenance ({@link Fill.Confirmed}
 *       exact/truncated or speculative {@link Fill.Estimated} above a confirmed baseline).</li>
 *   <li>{@link Claimable} — screen-observed pending unclaimed units
 *       ({@code "You have X items/coins to claim!"}), carried on {@code ParsedPageOrder} and
 *       {@code RenderedOrdersAPI.ParsedEntrySnapshot}.</li>
 *   <li>{@link Claimed} — cumulative claimed unit count persisted on {@link Order}, reconciled
 *       against {@link Claimable} and {@link Fill.Confirmed}.</li>
 * </ul>
 */
public sealed interface OrderQuantity extends Describable permits
        OrderQuantity.Point,
        OrderQuantity.Bounded,
        OrderQuantity.Observed,
        OrderQuantity.Fill,
        OrderQuantity.Claimed {

    /** Canonical nominal unit count represented by this interval. */
    int amount();

    /** Inclusive lower bound on true units. */
    int minAmount();

    /** Inclusive upper bound on true units. */
    int maxAmount();

    /** {@code true} when this quantity carries zero quantization uncertainty ({@code minAmount == maxAmount}). */
    default boolean isExact() {
        return minAmount() == maxAmount();
    }

    /** {@code true} when this quantity carries a non-zero uncertainty interval ({@code minAmount < maxAmount}). */
    default boolean isTruncated() {
        return !isExact();
    }

    /** {@code true} when this quantity is provably zero ({@code maxAmount == 0}). */
    default boolean isZero() {
        return maxAmount() == 0;
    }

    /** Non-negative downward uncertainty {@code amount - minAmount}. */
    default int lowerSlack() {
        return amount() - minAmount();
    }

    /** Non-negative upward uncertainty {@code maxAmount - amount}. */
    default int upperSlack() {
        return maxAmount() - amount();
    }

    /** Symmetric worst-case slack {@code max(lowerSlack, upperSlack)}. */
    default int maxSlack() {
        return Math.max(lowerSlack(), upperSlack());
    }

    /** Total interval width {@code maxAmount - minAmount}. */
    default int span() {
        return maxAmount() - minAmount();
    }

    /** {@code true} when {@code units} lies within {@code [minAmount, maxAmount]}. */
    default boolean contains(int units) {
        return units >= minAmount() && units <= maxAmount();
    }

    /** {@code true} when {@code units} lies within {@code [max(0, minAmount - extraSlack), maxAmount + extraSlack]}. */
    default boolean contains(int units, int extraSlack) {
        int slack = Math.max(0, extraSlack);
        long low = Math.max(0L, (long) minAmount() - slack);
        long high = (long) maxAmount() + slack;
        return units >= low && units <= high;
    }

    /** {@code true} when {@code [minAmount, maxAmount]} overlaps {@code other}'s interval. */
    default boolean overlaps(@NotNull OrderQuantity other) {
        return minAmount() <= other.maxAmount() && other.minAmount() <= maxAmount();
    }

    /** Tightens {@code amount}, {@code minAmount}, and {@code maxAmount} to sit at or below {@code ceiling}. */
    default @NotNull OrderQuantity clampMax(int ceiling) {
        if (ceiling < 0) {
            throw new IllegalArgumentException("Ceiling must be non-negative: " + ceiling);
        }
        if (maxAmount() <= ceiling) return this;
        return of(Math.min(amount(), ceiling), Math.min(minAmount(), ceiling), ceiling);
    }

    /** Widens the lower bound downward by {@code delta} (ignored if {@code <= 0}), clamped at zero. */
    default @NotNull OrderQuantity expandLower(int delta) {
        if (delta <= 0) return this;
        int nextMin = (int) Math.max(0L, (long) minAmount() - delta);
        return nextMin == minAmount() ? this : of(amount(), nextMin, maxAmount());
    }

    /** Non-negative closed-interval difference {@code max(0, this - subtrahend)}. */
    default @NotNull OrderQuantity minus(@NotNull OrderQuantity subtrahend) {
        if (subtrahend.isZero()) return this;

        int nominal = Math.max(0, amount() - subtrahend.amount());
        int min = Math.max(0, minAmount() - subtrahend.maxAmount());
        int max = Math.max(0, maxAmount() - subtrahend.minAmount());
        return of(nominal, min, max);
    }

    @Override
    default @NotNull String describe() {
        return isExact() ? Integer.toString(amount()) : amount() + "~";
    }

    // ── Plain interval factories ─────────────────────────────────────────────

    static @NotNull Exact exact(int amount) {
        return amount == 0 ? Exact.ZERO : new Exact(amount);
    }

    static @NotNull OrderQuantity of(int amount, int minAmount, int maxAmount) {
        if (minAmount == maxAmount && minAmount == amount) {
            return exact(amount);
        }
        return new Bounded(amount, minAmount, maxAmount);
    }

    static @NotNull OrderQuantity fromTolerance(int amount, int tolerance) {
        return tolerance <= 0 ? exact(amount) : fromSpan(amount, tolerance, tolerance);
    }

    static @NotNull OrderQuantity fromSpan(int amount, int lowerSlack, int upperSlack) {
        if (lowerSlack < 0 || upperSlack < 0) {
            throw new IllegalArgumentException("Slack must be non-negative: lower=%d upper=%d".formatted(lowerSlack, upperSlack));
        }
        if (lowerSlack == 0 && upperSlack == 0) {
            return exact(amount);
        }
        int min = (int) Math.max(0L, (long) amount - lowerSlack);
        int max = (int) Math.min((long) amount + upperSlack, Integer.MAX_VALUE);
        return of(amount, min, max);
    }

    // ── Point & plain interval types ─────────────────────────────────────────

    /** Zero-width point quantity ({@code minAmount == maxAmount == amount}). */
    sealed interface Point extends OrderQuantity
            permits Exact, Fill.Exact, Claimable.Exact, Claimed.Exact {
        @Override
        default int minAmount() {
            return amount();
        }

        @Override
        default int maxAmount() {
            return amount();
        }

        @Override
        default boolean isExact() {
            return true;
        }
    }

    /** Plain exact quantity with zero uncertainty. */
    record Exact(int amount) implements Point {
        public static final Exact ZERO = new Exact(0);

        public Exact {
            if (amount < 0) {
                throw new IllegalArgumentException("Exact amount must be non-negative: " + amount);
            }
        }
    }

    /** Plain bounded quantity with non-empty uncertainty interval {@code minAmount < maxAmount}. */
    record Bounded(int amount, int minAmount, int maxAmount) implements OrderQuantity {
        public Bounded {
            if (amount < 0 || minAmount < 0 || minAmount > amount || maxAmount < amount || minAmount >= maxAmount) {
                throw new IllegalArgumentException(
                        "Invalid OrderQuantity interval: amount=%d [%d, %d]".formatted(amount, minAmount, maxAmount));
            }
        }
    }

    // ── Screen-observed wire readings ────────────────────────────────────────

    /**
     * A screen-parsed unit reading ({@link Fill.Confirmed} or {@link Claimable}) that can test
     * whether a predicted exact unit count quantizes to the observed Hypixel wire token.
     */
    sealed interface Observed extends OrderQuantity permits Fill.Confirmed, Claimable {
        /** {@code true} when {@code predictedUnits} explains this reading within {@code extraSlack}. */
        boolean explains(int predictedUnits, int extraSlack);

        /** {@code true} when {@code predictedUnits} explains this reading with zero extra slack. */
        default boolean explains(int predictedUnits) {
            return explains(predictedUnits, 0);
        }
    }

    // ── Fill provenance & reconciliation ─────────────────────────────────────

    /**
     * Tracked filled unit count paired with its provenance:
     * <ul>
     *   <li>{@link Fill.Exact} — confirmed exact unit count (zero quantization error).</li>
     *   <li>{@link Fill.Truncated} — confirmed screen reading from a k/M/B-abbreviated display.</li>
     *   <li>{@link Fill.Estimated} — speculative advance inferred from book deltas or placement
     *       book-crossing on top of a {@link Fill.Confirmed} baseline.</li>
     * </ul>
     */
    sealed interface Fill extends OrderQuantity permits Fill.Confirmed, Fill.Estimated {
        /** Unit threshold at which Hypixel abbreviates {@code Filled:} counts ({@code "1.4k"}). */
        int FILL_ABBREVIATION_THRESHOLD = 1_000;

        /** Shared exact zero fill instance. */
        Exact ZERO = Exact.ZERO;

        Codec<Confirmed> CONFIRMED_CODEC = Codec.STRING.partialDispatch(
                "type",
                fill -> DataResult.success(switch (fill) {
                    case Exact ignored -> "exact";
                    case Truncated ignored -> "truncated";
                }),
                type -> switch (type) {
                    case "exact" -> DataResult.success(Exact.CODEC);
                    case "truncated" -> DataResult.success(Truncated.CODEC);
                    default -> DataResult.error(() -> "Unknown Confirmed OrderFill type: " + type);
                }
        );

        Codec<Fill> CODEC = Codec.STRING.partialDispatch(
                "type",
                fill -> DataResult.success(switch (fill) {
                    case Exact ignored -> "exact";
                    case Truncated ignored -> "truncated";
                    case Estimated ignored -> "estimated";
                }),
                type -> switch (type) {
                    case "exact" -> DataResult.success(Exact.CODEC);
                    case "truncated" -> DataResult.success(Truncated.CODEC);
                    case "estimated" -> DataResult.success(Estimated.CODEC);
                    default -> DataResult.error(() -> "Unknown OrderFill type: " + type);
                }
        );

        /** A screen- or chat-confirmed fill reading ({@link Exact} or {@link Truncated}). */
        sealed interface Confirmed extends Fill, Observed permits Exact, Truncated {
            @Override
            default @NotNull Confirmed confirmed() {
                return this;
            }
        }

        /** Exact confirmed fill count — zero quantization error. */
        record Exact(int amount) implements Confirmed, Point {
            public static final Fill.Exact ZERO = new Fill.Exact(0);

            static final MapCodec<Fill.Exact> CODEC = exactCodec(Fill::exact);

            public Exact {
                if (amount < 0) {
                    throw new IllegalArgumentException("Exact fill amount must be non-negative: " + amount);
                }
            }

            @Override
            public boolean explains(int predictedUnits, int extraSlack) {
                return contains(predictedUnits, extraSlack);
            }
        }

        /** Screen-confirmed fill count from a k/M/B-abbreviated {@code Filled:} line ({@code >= 1k}). */
        record Truncated(int amount, @Nullable String wireToken) implements Confirmed {
            static final MapCodec<Truncated> CODEC = RecordCodecBuilder.mapCodec(instance ->
                    instance.group(
                            Codec.INT.fieldOf("amount").forGetter(Truncated::amount),
                            Codec.STRING.optionalFieldOf("wireToken").forGetter(entry -> Optional.ofNullable(entry.wireToken()))
                    ).apply(instance, (amount, wireToken) -> new Truncated(amount, wireToken.orElse(null))));

            public Truncated(int amount) {
                this(amount, null);
            }

            public Truncated {
                if (amount < 0) {
                    throw new IllegalArgumentException("Truncated fill amount must be non-negative: " + amount);
                }
            }

            @Override
            public int minAmount() {
                return Wire.itemMin(amount, wireToken);
            }

            @Override
            public int maxAmount() {
                return Wire.itemMax(amount, wireToken);
            }

            @Override
            public boolean explains(int predictedUnits, int extraSlack) {
                return Wire.explains(
                        this,
                        wireToken,
                        units -> AbbreviationScale.format(units, FILL_ABBREVIATION_THRESHOLD),
                        predictedUnits,
                        extraSlack);
            }
        }

        /** Speculative fill total sitting strictly above a {@link Confirmed} baseline. */
        record Estimated(int amount, @NotNull Confirmed baseline) implements Fill {
            static final MapCodec<Estimated> CODEC = RecordCodecBuilder.mapCodec(instance ->
                    instance.group(
                            Codec.INT.fieldOf("amount").forGetter(Estimated::amount),
                            CONFIRMED_CODEC.fieldOf("baseline").forGetter(Estimated::baseline)
                    ).apply(instance, Estimated::new));

            public Estimated {
                if (amount <= baseline.amount()) {
                    throw new IllegalArgumentException(
                            "Estimated fill amount (%d) must exceed baseline (%d)".formatted(amount, baseline.amount()));
                }
            }

            @Override
            public @NotNull Confirmed confirmed() {
                return baseline;
            }

            @Override
            public int minAmount() {
                if (baseline.isExact()) return amount;
                int shifted = (int) Math.max(baseline.minAmount(), (long) amount - baseline.lowerSlack());
                return Math.min(amount, shifted);
            }

            @Override
            public int maxAmount() {
                if (baseline.isExact()) return amount;
                return (int) Math.min((long) amount + baseline.upperSlack(), Integer.MAX_VALUE);
            }

            @Override
            public @NotNull String describe() {
                return amount + "?(base=" + baseline.amount() + ")";
            }
        }

        // ── Factories ────────────────────────────────────────────────────────

        static @NotNull Exact exact(int amount) {
            return amount == 0 ? Exact.ZERO : new Exact(amount);
        }

        static @NotNull Truncated truncated(int amount) {
            return new Truncated(amount, null);
        }

        static @NotNull Truncated truncated(int amount, @Nullable String wireToken) {
            return new Truncated(amount, wireToken);
        }

        static @NotNull Fill estimated(int amount) {
            return estimated(amount, Exact.ZERO);
        }

        static @NotNull Fill estimated(int amount, @NotNull Confirmed baseline) {
            return amount <= baseline.amount() ? baseline : new Estimated(amount, baseline);
        }

        // ── Accessors & predicates ───────────────────────────────────────────

        @NotNull Confirmed confirmed();

        default int confirmedAmount() {
            return confirmed().amount();
        }

        default int unconfirmedDelta() {
            return amount() - confirmedAmount();
        }

        default boolean isConfirmed() {
            return this instanceof Confirmed;
        }

        default boolean isEstimated() {
            return this instanceof Estimated;
        }

        // ── Reconciliation & transitions ─────────────────────────────────────

        default boolean canAdvanceTo(@NotNull Confirmed observed, int claimedAmount) {
            int obsMax = observed.maxAmount();
            return obsMax >= confirmed().minAmount() && obsMax >= claimedAmount;
        }

        default @NotNull Fill reconciledWith(@NotNull Confirmed observed, int claimedAmount, int originalAmount) {
            if (observed.isExact() && observed.amount() >= originalAmount) {
                return this instanceof Exact exact && exact.amount() == originalAmount ? this : exact(originalAmount);
            }

            return switch (observed) {
                case Exact(int obs) -> {
                    int clamped = Math.clamp(obs, claimedAmount, originalAmount);

                    if (this instanceof Exact(int cur)) {
                        yield clamped > cur ? exact(clamped) : this;
                    }

                    yield exact(clamped);
                }
                case Truncated obs -> {
                    int clamped = Math.clamp(obs.amount(), claimedAmount, originalAmount);
                    Confirmed clampedObs = clamped == obs.amount() ? obs : truncated(clamped, obs.wireToken());
                    int obsMax = obs.maxAmount();

                    yield switch (this) {
                        case Exact(int cur) -> (obs.explains(cur) || cur > obsMax) ? this : clampedObs;
                        case Truncated(int cur, String ignoredToken) -> clamped > cur ? clampedObs : this;
                        case Estimated(int cur, Confirmed baseline) -> {
                            if (obs.explains(cur)) {
                                Confirmed newBase = clamped > baseline.amount() ? clampedObs : baseline;

                                yield newBase.equals(baseline) ? this : estimated(cur, newBase);
                            }

                            yield clampedObs;
                        }
                    };
                }
            };
        }

        default @NotNull Fill withConfirmedDelta(int delta, int originalAmount) {
            if (delta <= 0) return this;

            int next = (int) Math.min((long) amount() + delta, originalAmount);
            if (next >= originalAmount) {
                return this instanceof Exact e && e.amount() == originalAmount ? this : exact(originalAmount);
            }
            if (next == amount()) return this;

            return this instanceof Truncated ? truncated(next) : exact(next);
        }

        default @NotNull Fill withEstimatedDelta(int delta, int originalAmount) {
            if (delta <= 0) return this;

            int next = (int) Math.min((long) amount() + delta, originalAmount);
            if (next == amount()) return this;

            return estimated(next, confirmed());
        }

        default @NotNull Fill withMinimumConfirmed(int floor) {
            if (floor <= confirmedAmount()) return this;

            if (this instanceof Estimated(int cur, Confirmed ignored)) {
                return floor >= cur ? exact(floor) : estimated(cur, exact(floor));
            }

            return exact(floor);
        }

        default @NotNull Exact confirmedAtCurrent() {
            return this instanceof Exact e ? e : exact(amount());
        }
    }

    // ── Screen-observed pending claimable ────────────────────────────────────

    /** Pending unclaimed units observed on the Orders page ({@code "You have X items/coins to claim!"}). */
    sealed interface Claimable extends Observed
            permits Claimable.Exact, Claimable.TruncatedItems, Claimable.TruncatedCoins {

        /** Item count at or above which Hypixel abbreviates BUY {@code items to claim!}. */
        int ITEM_ABBREVIATION_THRESHOLD = 10_000;

        /** Coin total at or above which Hypixel abbreviates SELL {@code coins to claim!}. */
        double COIN_ABBREVIATION_THRESHOLD = 1_000.0;

        /** Shared exact zero claimable instance. */
        Exact ZERO = Exact.ZERO;

        Codec<Claimable> CODEC = Codec.STRING.partialDispatch(
                "type",
                claimable -> DataResult.success(switch (claimable) {
                    case Exact ignored -> "exact";
                    case TruncatedItems ignored -> "truncated_items";
                    case TruncatedCoins ignored -> "truncated_coins";
                }),
                type -> switch (type) {
                    case "exact" -> DataResult.success(Exact.CODEC);
                    case "truncated_items" -> DataResult.success(TruncatedItems.CODEC);
                    case "truncated_coins" -> DataResult.success(TruncatedCoins.CODEC);
                    default -> DataResult.error(() -> "Unknown OrderClaim.Claimable type: " + type);
                }
        );

        record Exact(int amount) implements Claimable, Point {
            public static final Claimable.Exact ZERO = new Claimable.Exact(0);

            static final MapCodec<Claimable.Exact> CODEC = exactCodec(Claimable::exact);

            public Exact {
                if (amount < 0) {
                    throw new IllegalArgumentException("Exact claimable amount must be non-negative: " + amount);
                }
            }

            @Override
            public boolean explains(int predictedUnits, int extraSlack) {
                return contains(predictedUnits, extraSlack);
            }
        }

        record TruncatedItems(int amount, @Nullable String wireToken) implements Claimable {
            static final MapCodec<TruncatedItems> CODEC = RecordCodecBuilder.mapCodec(instance ->
                    instance.group(
                            Codec.INT.fieldOf("amount").forGetter(TruncatedItems::amount),
                            Codec.STRING.optionalFieldOf("wireToken").forGetter(entry -> Optional.ofNullable(entry.wireToken()))
                    ).apply(instance, (amount, wireToken) -> new TruncatedItems(amount, wireToken.orElse(null))));

            public TruncatedItems(int amount) {
                this(amount, null);
            }

            public TruncatedItems {
                if (amount < 0) {
                    throw new IllegalArgumentException("Truncated item claimable amount must be non-negative: " + amount);
                }
            }

            @Override
            public int minAmount() {
                return Wire.itemMin(amount, wireToken);
            }

            @Override
            public int maxAmount() {
                return Wire.itemMax(amount, wireToken);
            }

            @Override
            public boolean explains(int predictedUnits, int extraSlack) {
                return Wire.explains(
                        this,
                        wireToken,
                        units -> AbbreviationScale.format(units, ITEM_ABBREVIATION_THRESHOLD),
                        predictedUnits,
                        extraSlack);
            }
        }

        record TruncatedCoins(
                int amount,
                double pricePostTax,
                @Nullable AbbreviationScale coinScale,
                @Nullable String wireToken
        ) implements Claimable {
            static final MapCodec<TruncatedCoins> CODEC = RecordCodecBuilder.mapCodec(instance ->
                    instance.group(
                            Codec.INT.fieldOf("amount").forGetter(TruncatedCoins::amount),
                            Codec.DOUBLE.fieldOf("pricePostTax").forGetter(TruncatedCoins::pricePostTax),
                            AbbreviationScale.CODEC.optionalFieldOf("coinScale").forGetter(entry -> Optional.ofNullable(entry.coinScale())),
                            Codec.STRING.optionalFieldOf("wireToken").forGetter(entry -> Optional.ofNullable(entry.wireToken()))
                    ).apply(instance, (amount, pricePostTax, coinScale, wireToken) ->
                            new TruncatedCoins(amount, pricePostTax, coinScale.orElse(null), wireToken.orElse(null))));

            public TruncatedCoins {
                if (amount < 0) {
                    throw new IllegalArgumentException("Truncated coin claimable amount must be non-negative: " + amount);
                }
                if (!Double.isFinite(pricePostTax) || pricePostTax <= 0.0) {
                    throw new IllegalArgumentException("pricePostTax must be finite and positive: " + pricePostTax);
                }
            }

            @Override
            public int minAmount() {
                return Wire.coinMin(amount, pricePostTax, coinScale);
            }

            @Override
            public int maxAmount() {
                return Wire.coinMax(amount, pricePostTax, coinScale);
            }

            @Override
            public boolean explains(int predictedUnits, int extraSlack) {
                return Wire.explains(
                        this,
                        wireToken,
                        units -> AbbreviationScale.format(units * pricePostTax, COIN_ABBREVIATION_THRESHOLD),
                        predictedUnits,
                        extraSlack);
            }
        }

        static @NotNull Exact exact(int amount) {
            return amount == 0 ? Exact.ZERO : new Exact(amount);
        }

        static @NotNull TruncatedItems truncatedItems(int amount, @Nullable String wireToken) {
            return new TruncatedItems(amount, wireToken);
        }

        static @NotNull TruncatedCoins truncatedCoins(
                int amount,
                double pricePostTax,
                @Nullable AbbreviationScale coinScale,
                @Nullable String wireToken) {
            return new TruncatedCoins(amount, pricePostTax, coinScale, wireToken);
        }
    }

    // ── Persisted cumulative claimed ─────────────────────────────────────────

    /** Cumulative claimed unit count persisted on {@link Order}. */
    sealed interface Claimed extends OrderQuantity permits Claimed.Exact, Claimed.Truncated {
        /** Shared exact zero claimed instance. */
        Exact ZERO = Exact.ZERO;

        Codec<Claimed> CODEC = Codec.STRING.partialDispatch(
                "type",
                claimed -> DataResult.success(switch (claimed) {
                    case Exact ignored -> "exact";
                    case Truncated ignored -> "truncated";
                }),
                type -> switch (type) {
                    case "exact" -> DataResult.success(Exact.CODEC);
                    case "truncated" -> DataResult.success(Truncated.CODEC);
                    default -> DataResult.error(() -> "Unknown OrderClaim.Claimed type: " + type);
                }
        );

        record Exact(int amount) implements Claimed, Point {
            public static final Claimed.Exact ZERO = new Claimed.Exact(0);

            static final MapCodec<Claimed.Exact> CODEC = exactCodec(Claimed::exact);

            public Exact {
                if (amount < 0) {
                    throw new IllegalArgumentException("Exact claimed amount must be non-negative: " + amount);
                }
            }
        }

        record Truncated(int amount, int tolerance) implements Claimed {
            static final MapCodec<Truncated> CODEC = RecordCodecBuilder.mapCodec(instance ->
                    instance.group(
                            Codec.INT.fieldOf("amount").forGetter(Truncated::amount),
                            Codec.INT.fieldOf("tolerance").forGetter(Truncated::tolerance)
                    ).apply(instance, Truncated::new));

            public Truncated {
                if (amount < 0) {
                    throw new IllegalArgumentException("Truncated claimed amount must be non-negative: " + amount);
                }
                if (tolerance <= 0) {
                    throw new IllegalArgumentException("Truncated claimed tolerance must be positive: " + tolerance);
                }
            }

            @Override
            public int minAmount() {
                return (int) Math.max(0L, (long) amount - tolerance);
            }

            @Override
            public int maxAmount() {
                return (int) Math.min((long) amount + tolerance, Integer.MAX_VALUE);
            }
        }

        static @NotNull Exact exact(int amount) {
            return amount == 0 ? Exact.ZERO : new Exact(amount);
        }

        static @NotNull Claimed truncated(int amount, int tolerance) {
            return tolerance <= 0 ? exact(amount) : new Truncated(amount, tolerance);
        }

        /** Advances by an exact chat-confirmed {@code delta}, promoting to {@link Exact} at {@code maxFill}. */
        default @NotNull Claimed withConfirmedDelta(int delta, int maxFill) {
            if (delta <= 0) return this;

            int next = (int) Math.min((long) amount() + delta, maxFill);
            if (next >= maxFill) {
                return this instanceof Exact exact && exact.amount() == maxFill ? this : exact(maxFill);
            }
            if (next == amount()) return this;

            return switch (this) {
                case Exact ignored -> exact(next);
                case Truncated(int ignoredAmount, int tolerance) -> truncated(next, tolerance);
            };
        }

        /**
         * Reconciles this cumulative claimed total against a screen {@link Claimable} and confirmed fill,
         * never exceeding {@code confirmedFill} (so unconfirmed {@link Fill.Estimated} cannot be
         * promoted to {@link Fill.Exact}) and honoring {@code allowDownwardCorrection} uniformly
         * for both {@link Exact} and {@link Truncated} claims.
         */
        default @NotNull Claimed reconciledWith(
                @NotNull Claimable observedClaimable,
                @NotNull Fill.Confirmed observedFill,
                @NotNull Fill.Confirmed confirmedFill,
                int originalAmount,
                boolean allowDownwardCorrection) {
            if (observedClaimable.isZero()) {
                return reconcileZeroClaimable(confirmedFill);
            }

            int confirmedFillAmount = confirmedFill.amount();
            int clampedFill = Math.min(observedFill.amount(), originalAmount);
            int clampedClaimable = Math.clamp(observedClaimable.amount(), 0, clampedFill);
            int screenClaimed = Math.min(Math.max(0, clampedFill - clampedClaimable), confirmedFillAmount);

            if (observedFill.isExact() && observedClaimable.isExact()) {
                return reconcileExactReading(screenClaimed, allowDownwardCorrection);
            }

            return reconcileBoundedReading(
                    observedClaimable, observedFill, confirmedFillAmount, screenClaimed, allowDownwardCorrection);
        }

        private @NotNull Claimed reconcileZeroClaimable(@NotNull Fill.Confirmed confirmedFill) {
            if (confirmedFill.isExact()) {
                return this instanceof Exact exact && exact.amount() == confirmedFill.amount()
                        ? this
                        : exact(confirmedFill.amount());
            }

            // Partial orders with abbreviated fills can sit on screen with claimable == 0 after a
            // partial claim; preserve confirmed claimed counts that already explain the display token.
            if (confirmedFill.explains(amount()) && amount() <= confirmedFill.maxAmount()) {
                return this;
            }

            return truncated(confirmedFill.amount(), confirmedFill.maxSlack());
        }

        private @NotNull Claimed reconcileExactReading(int screenClaimed, boolean allowDownwardCorrection) {
            if (screenClaimed < amount() && !allowDownwardCorrection) {
                return this;
            }

            return this instanceof Exact exact && exact.amount() == screenClaimed
                    ? this
                    : exact(screenClaimed);
        }

        private @NotNull Claimed reconcileBoundedReading(
                @NotNull Claimable observedClaimable,
                @NotNull Fill.Confirmed observedFill,
                int confirmedFillAmount,
                int screenClaimed,
                boolean allowDownwardCorrection) {
            int fillSlack = observedFill.maxSlack();
            int predictedClaimable = Math.max(0, confirmedFillAmount - amount());
            if (observedClaimable.explains(predictedClaimable, fillSlack)) {
                return amount() <= confirmedFillAmount ? this : clampedTo(confirmedFillAmount);
            }

            if (screenClaimed < amount() && !allowDownwardCorrection) {
                return amount() <= confirmedFillAmount ? this : clampedTo(confirmedFillAmount);
            }

            int next = Math.min(screenClaimed, confirmedFillAmount);
            if (next == amount() && !isTruncated()) {
                return this;
            }

            return truncated(next, observedClaimable.maxSlack() + fillSlack);
        }

        private @NotNull Claimed clampedTo(int maxFill) {
            int clamped = Math.min(amount(), maxFill);
            return switch (this) {
                case Exact ignored -> exact(clamped);
                case Truncated(int ignoredAmount, int tolerance) -> truncated(clamped, tolerance);
            };
        }
    }

    // ── Private helpers ──────────────────────────────────────────────────────

    private static <T extends Point> MapCodec<T> exactCodec(IntFunction<T> factory) {
        return RecordCodecBuilder.mapCodec(instance ->
                instance.group(Codec.INT.fieldOf("amount").forGetter(Point::amount))
                        .apply(instance, factory::apply));
    }

    /** Hypixel wire-abbreviation interval and quantization helpers for {@link Observed} screen counts. Interface member classes are implicitly public; all members stay private (nestmate-only). */
    final class Wire {
        private Wire() {}

        private static @NotNull AbbreviationScale scale(int amount, @Nullable String wireToken) {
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

        /**
         * Inclusive lower bound of the asymmetric {@code [nominal - halfStep, nominal + step - 1]}
         * convex hull covering both Hypixel rounding and floor-truncation, anchored on the wire
         * token's nominal value so clamping {@code amount} never shifts the wire interval off-center.
         */
        private static int itemMin(int amount, @Nullable String wireToken) {
            int nominal = wireNominal(amount, wireToken);
            return Math.min(amount, clampSub(nominal, scale(nominal, wireToken).halfStep()));
        }

        /**
         * Inclusive upper bound of the asymmetric {@code [nominal - halfStep, nominal + step - 1]}
         * convex hull covering both Hypixel rounding and floor-truncation, anchored on the wire
         * token's nominal value so clamping {@code amount} never shifts the wire interval off-center.
         */
        private static int itemMax(int amount, @Nullable String wireToken) {
            int nominal = wireNominal(amount, wireToken);
            return Math.max(amount, clampAdd(nominal, Math.max(0L, scale(nominal, wireToken).step() - 1L)));
        }

        /** Half-step and step of Hypixel's unabbreviated 0.1-coin display rounding. */
        private static final double UNABBREVIATED_COIN_HALF_STEP = 0.05;
        private static final double UNABBREVIATED_COIN_STEP = 0.1;

        private static int coinMin(int amount, double pricePostTax, @Nullable AbbreviationScale coinScale) {
            double coinHalfStep = coinScale != null ? coinScale.halfStep() : UNABBREVIATED_COIN_HALF_STEP;
            long unitHalfStep = Math.max(1L, (long) Math.ceil(coinHalfStep / pricePostTax));
            return clampSub(amount, unitHalfStep);
        }

        private static int coinMax(int amount, double pricePostTax, @Nullable AbbreviationScale coinScale) {
            double coinStep = coinScale != null ? coinScale.step() : UNABBREVIATED_COIN_STEP;
            long unitStep = Math.max(1L, (long) Math.ceil(coinStep / pricePostTax));
            return clampAdd(amount, Math.max(0L, unitStep - 1L));
        }

        private static int clampSub(int amount, long delta) {
            return (int) Math.max(0L, (long) amount - Math.min(delta, Integer.MAX_VALUE));
        }

        private static int clampAdd(int amount, long delta) {
            return (int) Math.min((long) amount + Math.min(delta, Integer.MAX_VALUE), Integer.MAX_VALUE);
        }

        /** Glenn Fiedler's quantize-both-sides test combined with closed-interval fallback. */
        private static boolean explains(
                @NotNull Observed reading,
                @Nullable String wireToken,
                @NotNull IntFunction<String> formatter,
                int predictedUnits,
                int extraSlack) {
            String token = wireToken != null ? wireToken : formatter.apply(reading.amount());
            if (formatter.apply(predictedUnits).equalsIgnoreCase(token)) {
                return true;
            }
            return reading.contains(predictedUnits, extraSlack);
        }
    }
}
