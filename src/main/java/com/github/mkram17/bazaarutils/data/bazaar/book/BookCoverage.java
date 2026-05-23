package com.github.mkram17.bazaarutils.data.bazaar.book;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * The region of prices on one side of a product over which a book read or mutation
 * holds authority — used by {@link ProductData} and {@code FillInference} to decide
 * which unmentioned prices are proven absent and which orders are eligible for inference.
 */
public sealed interface BookCoverage
        permits BookCoverage.None,
        BookCoverage.Full,
        BookCoverage.Through,
        BookCoverage.AheadOf {

    /** Whether {@code price} falls within this coverage under {@code type}'s book direction. */
    boolean covers(@NotNull PriceType type, double price);

    /** {@code true} when this coverage accounts for the entire side (nothing exists beyond it). */
    default boolean isExhaustive() {
        return this instanceof Full;
    }

    /**
     * Exact set union of two coverages on {@code type}'s side. Every variant is a prefix of
     * the side's price order, so the union is always closed in {@link BookCoverage}.
     */
    default @NotNull BookCoverage union(@NotNull PriceType type, @NotNull BookCoverage other) {
        if (this instanceof None || other instanceof Full) return other;
        if (other instanceof None || this instanceof Full) return this;

        double b1 = this instanceof Through(double b) ? b : ((AheadOf) this).boundary();
        double b2 = other instanceof Through(double b) ? b : ((AheadOf) other).boundary();

        if (type.strictlyBetter(b2, b1)) return this;
        if (type.strictlyBetter(b1, b2)) return other;

        return this instanceof Through ? this : other;
    }

    /** No coverage claim. Default for mutations that assert nothing about unmentioned prices. */
    record None() implements BookCoverage {
        public static final None INSTANCE = new None();

        @Override
        public boolean covers(@NotNull PriceType type, double price) {
            return false;
        }
    }

    /** Exhaustive side read (fewer than {@code maxDepth} levels): every unmentioned price is absent. */
    record Full() implements BookCoverage {
        public static final Full INSTANCE = new Full();

        @Override
        public boolean covers(@NotNull PriceType type, double price) {
            return true;
        }
    }

    /**
     * Non-exhaustive snapshot covering the contiguous top of book inclusively through
     * {@code boundary} (lowest reported bid or highest reported ask).
     */
    record Through(double boundary) implements BookCoverage {
        public Through {
            if (!Double.isFinite(boundary) || boundary < 0.0) {
                throw new IllegalArgumentException("Through boundary must be finite and non-negative: " + boundary);
            }
        }

        @Override
        public boolean covers(@NotNull PriceType type, double price) {
            return type.atLeastAsGood(price, boundary);
        }
    }

    /**
     * Every price strictly better than {@code boundary}: produced by an unbounded
     * {@link ProductData.WalkOp#ahead} drain on a chat-confirmed fill.
     */
    record AheadOf(double boundary) implements BookCoverage {
        public AheadOf {
            if (!Double.isFinite(boundary) || boundary < 0.0) {
                throw new IllegalArgumentException("AheadOf boundary must be finite and non-negative: " + boundary);
            }
        }

        @Override
        public boolean covers(@NotNull PriceType type, double price) {
            return type.strictlyBetter(price, boundary);
        }
    }

    BookCoverage NONE = None.INSTANCE;
    BookCoverage FULL = Full.INSTANCE;

    /** Derives side coverage from one snapshot splice without intermediate allocations. */
    static <O extends BazaarDataOrigin.Snapshot> @NotNull BookCoverage of(
            @NotNull O origin,
            @NotNull PriceType type,
            @NotNull List<PriceLevel<O>> incoming) {
        if (origin.isExhaustive(incoming.size())) return FULL;
        if (incoming.isEmpty()) return NONE;

        double worst = type.higherIsBetter() ? Double.POSITIVE_INFINITY : Double.NEGATIVE_INFINITY;
        for (PriceLevel<O> level : incoming) {
            double p = level.pricePerUnit();
            worst = type.higherIsBetter() ? Math.min(worst, p) : Math.max(worst, p);
        }

        return new Through(worst);
    }
}
