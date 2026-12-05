package com.github.mkram17.bazaarutils.utils.bazaar.market.order;

import com.github.mkram17.bazaarutils.utils.Describable;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.jetbrains.annotations.NotNull;

/**
 * Value object tracking an order's filled unit count paired with its provenance:
 * <ul>
 *   <li>{@link Exact} — confirmed exact unit count (zero tolerance).</li>
 *   <li>{@link Truncated} — confirmed screen reading from a k/M/B-abbreviated display
 *       (tolerance {@link #TRUNCATION_MAX}, rounding slack {@link #TRUNCATION_ROUNDING_HALF}).</li>
 *   <li>{@link Estimated} — speculative advance inferred from book deltas or placement
 *       book-crossing on top of an underlying {@link Confirmed} baseline.</li>
 * </ul>
 */
public sealed interface OrderFill extends Describable permits OrderFill.Confirmed, OrderFill.Estimated {
    /** Worst-case under-report from Hypixel's k-abbreviation of a filled count. */
    int TRUNCATION_MAX = 100;

    /** Half-step rounding slack when an abbreviated count rounds up slightly above the true count. */
    int TRUNCATION_ROUNDING_HALF = 50;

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

    Codec<OrderFill> CODEC = Codec.STRING.partialDispatch(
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
    sealed interface Confirmed extends OrderFill permits Exact, Truncated {
        int tolerance();

        int lowerBound();

        int upperBound();

        @Override
        default @NotNull Confirmed confirmed() {
            return this;
        }
    }

    /** Exact confirmed fill count (zero tolerance). */
    record Exact(int amount) implements Confirmed {
        public static final Exact ZERO = new Exact(0);

        static final MapCodec<Exact> CODEC = RecordCodecBuilder.mapCodec(instance ->
                instance.group(Codec.INT.fieldOf("amount").forGetter(Exact::amount))
                        .apply(instance, Exact::new));

        public Exact {
            if (amount < 0) {
                throw new IllegalArgumentException("Exact fill amount must be non-negative: " + amount);
            }
        }

        @Override
        public int tolerance() {
            return 0;
        }

        @Override
        public int lowerBound() {
            return amount;
        }

        @Override
        public int upperBound() {
            return amount;
        }
    }

    /** Screen-confirmed fill count from a k/M/B-abbreviated line. */
    record Truncated(int amount) implements Confirmed {
        static final MapCodec<Truncated> CODEC = RecordCodecBuilder.mapCodec(instance ->
                instance.group(Codec.INT.fieldOf("amount").forGetter(Truncated::amount))
                        .apply(instance, Truncated::new));

        public Truncated {
            if (amount < 0) {
                throw new IllegalArgumentException("Truncated fill amount must be non-negative: " + amount);
            }
        }

        @Override
        public int tolerance() {
            return TRUNCATION_MAX;
        }

        @Override
        public int lowerBound() {
            return Math.max(0, amount - TRUNCATION_ROUNDING_HALF);
        }

        @Override
        public int upperBound() {
            return (int) Math.min((long) amount + TRUNCATION_MAX, Integer.MAX_VALUE);
        }
    }

    /** Speculative fill total sitting strictly above a {@link Confirmed} baseline. */
    record Estimated(int amount, @NotNull Confirmed baseline) implements OrderFill {
        static final MapCodec<Estimated> CODEC = RecordCodecBuilder.mapCodec(instance ->
                instance.group(
                        Codec.INT.fieldOf("amount").forGetter(Estimated::amount),
                        CONFIRMED_CODEC.fieldOf("baseline").forGetter(Estimated::baseline)
                ).apply(instance, Estimated::new));

        public Estimated {
            if (amount <= baseline.amount()) {
                throw new IllegalArgumentException("Estimated fill amount (%d) must exceed baseline (%d)".formatted(amount, baseline.amount()));
            }
        }

        @Override
        public @NotNull Confirmed confirmed() {
            return baseline;
        }
    }

    // ── Factories ────────────────────────────────────────────────────────────

    static Exact exact(int amount) {
        return amount == 0 ? Exact.ZERO : new Exact(amount);
    }

    static Truncated truncated(int amount) {
        return new Truncated(amount);
    }

    static OrderFill estimated(int amount) {
        return estimated(amount, Exact.ZERO);
    }

    static OrderFill estimated(int amount, @NotNull Confirmed baseline) {
        return amount <= baseline.amount() ? baseline : new Estimated(amount, baseline);
    }

    // ── Accessors & predicates ───────────────────────────────────────────────

    int amount();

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

    default boolean isExact() {
        return this instanceof Exact;
    }

    default boolean isTruncated() {
        return this instanceof Truncated;
    }

    // ── Reconciliation & transitions ─────────────────────────────────────────

    default boolean canAdvanceTo(@NotNull Confirmed observed, int claimedAmount) {
        return observed.upperBound() >= confirmed().lowerBound() && observed.upperBound() >= claimedAmount;
    }

    default @NotNull OrderFill reconciledWith(@NotNull Confirmed observed, int claimedAmount, int originalAmount) {
        if (observed.amount() >= originalAmount) {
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

                Confirmed clampedObs = clamped == obs.amount() ? obs : truncated(clamped);

                yield switch (this) {
                    case Exact(int cur) -> cur >= obs.lowerBound() ? this : clampedObs;
                    case Truncated(int cur) -> clamped > cur ? clampedObs : this;
                    case Estimated(int cur, Confirmed baseline) -> {
                        if (cur >= clamped && cur <= obs.upperBound()) {
                            Confirmed newBase = clamped > baseline.amount() ? clampedObs : baseline;

                            yield newBase.equals(baseline) ? this : estimated(cur, newBase);
                        }

                        yield clampedObs;
                    }
                };
            }
        };
    }

    default @NotNull OrderFill withConfirmedDelta(int delta, int originalAmount) {
        if (delta <= 0) return this;

        int next = (int) Math.min((long) amount() + delta, originalAmount);
        if (next >= originalAmount) {
            return this instanceof Exact e && e.amount() == originalAmount ? this : exact(originalAmount);
        }
        if (next == amount()) return this;

        return this instanceof Truncated ? truncated(next) : exact(next);
    }

    default @NotNull OrderFill withEstimatedDelta(int delta, int originalAmount) {
        if (delta <= 0) return this;

        int next = (int) Math.min((long) amount() + delta, originalAmount);
        if (next == amount()) return this;

        return estimated(next, confirmed());
    }

    default @NotNull OrderFill withMinimumConfirmed(int floor) {
        if (floor <= confirmedAmount()) return this;

        if (this instanceof Estimated(int cur, Confirmed ignored)) {
            return floor >= cur ? exact(floor) : estimated(cur, exact(floor));
        }

        return exact(floor);
    }

    default @NotNull Exact confirmedAtCurrent() {
        return this instanceof Exact e ? e : exact(amount());
    }

    @Override
    default @NotNull String describe() {
        return switch (this) {
            case Exact(int amount) -> Integer.toString(amount);
            case Truncated(int amount) -> amount + "~";
            case Estimated(int amount, Confirmed ignored) -> amount + "?";
        };
    }
}
