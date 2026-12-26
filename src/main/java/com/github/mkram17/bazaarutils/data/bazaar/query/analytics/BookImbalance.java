package com.github.mkram17.bazaarutils.data.bazaar.query.analytics;

import org.jetbrains.annotations.NotNull;

import java.util.OptionalDouble;

/** Two-sided liquidity comparison over paired ask and bid {@link BookDepth} windows. */
public record BookImbalance(@NotNull BookDepth asks, @NotNull BookDepth bids) {
    /** {@code (bidCoins - askCoins) / (bidCoins + askCoins)} in {@code [-1, +1]}. */
    public double coinImbalance() {
        double sum = bids.totalCoins() + asks.totalCoins();

        return sum > 0.0 ? (bids.totalCoins() - asks.totalCoins()) / sum : 0.0;
    }

    /** {@code (bidVolume - askVolume) / (bidVolume + askVolume)} in {@code [-1, +1]}. */
    public double volumeImbalance() {
        long sum = bids.totalVolume() + asks.totalVolume();

        return sum > 0L ? (double) (bids.totalVolume() - asks.totalVolume()) / sum : 0.0;
    }

    public @NotNull OptionalDouble bidToAskCoinRatio() {
        return asks.totalCoins() > 0.0
                ? OptionalDouble.of(bids.totalCoins() / asks.totalCoins())
                : OptionalDouble.empty();
    }

    public @NotNull OptionalDouble bidToAskVolumeRatio() {
        return asks.totalVolume() > 0L
                ? OptionalDouble.of((double) bids.totalVolume() / asks.totalVolume())
                : OptionalDouble.empty();
    }
}