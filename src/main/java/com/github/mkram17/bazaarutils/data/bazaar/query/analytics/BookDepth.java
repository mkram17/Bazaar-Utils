package com.github.mkram17.bazaarutils.data.bazaar.query.analytics;

import com.google.common.base.Preconditions;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.OptionalDouble;

/** Non-empty single-pass liquidity and concentration reading over a {@link Window} of tradable levels. */
public record BookDepth(
        int levelCount,
        long totalVolume,
        double totalCoins,
        int totalOrders,
        double bestPrice,
        double worstPrice,
        long topLevelVolume,
        int topLevelOrders,
        @Nullable Double secondLevelPrice,
        long freshestOriginTs
) {
    /** Stateless, reusable specification of which tradable levels on a ladder to include. */
    public sealed interface Window permits
            Window.TopLevels,
            Window.WithinPercent,
            Window.UpToPrice,
            Window.Full {

        record TopLevels(int count) implements Window {
            public TopLevels {
                Preconditions.checkArgument(count >= 1, "TopLevels count must be at least 1: %s", count);
            }
        }

        record WithinPercent(double maxDeviation) implements Window {
            public WithinPercent {
                Preconditions.checkArgument(Double.isFinite(maxDeviation) && maxDeviation >= 0.0,
                        "WithinPercent maxDeviation must be finite and non-negative: %s", maxDeviation);
            }
        }

        record UpToPrice(double priceLimit) implements Window {
            public UpToPrice {
                Preconditions.checkArgument(Double.isFinite(priceLimit) && priceLimit >= 0.0,
                        "UpToPrice priceLimit must be finite and non-negative: %s", priceLimit);
            }
        }

        record Full() implements Window {
            public static final Full INSTANCE = new Full();
        }

        static @NotNull TopLevels topLevels(int count) {
            return new TopLevels(count);
        }

        static @NotNull WithinPercent withinPercent(double maxDeviation) {
            return new WithinPercent(maxDeviation);
        }

        static @NotNull UpToPrice upToPrice(double priceLimit) {
            return new UpToPrice(priceLimit);
        }

        static @NotNull Full full() {
            return Full.INSTANCE;
        }
    }

    /** Volume-weighted average price across the window. */
    public double averagePrice() {
        return totalCoins / totalVolume;
    }

    /** Fraction of the window's total units concentrated at level #1. */
    public double topLevelShare() {
        return (double) topLevelVolume / totalVolume;
    }

    /** Relative price gap between level #1 and level #2 within this window, or empty if fewer than 2 levels. */
    public @NotNull OptionalDouble topGap() {
        if (secondLevelPrice == null || bestPrice <= 0.0) return OptionalDouble.empty();

        return OptionalDouble.of(Math.abs(bestPrice - secondLevelPrice) / bestPrice);
    }
}