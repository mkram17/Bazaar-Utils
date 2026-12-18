package com.github.mkram17.bazaarutils.data.bazaar.query.analytics;

import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRate;
import org.jetbrains.annotations.NotNull;

import java.util.OptionalDouble;

/** Result of simulating execution of {@code requestedVolume} across one tradable price ladder. */
public record ExecutionQuote(
        long requestedVolume,
        long filledVolume,
        long unfilledVolume,
        double totalCoins,
        double bestPrice,
        double worstPrice,
        int levelsConsumed,
        @NotNull FillCompleteness completeness
) {
    public enum FillCompleteness {
        COMPLETE,
        LIMIT_REACHED,
        EXHAUSTED
    }

    public static @NotNull ExecutionQuote empty(long requestedVolume, @NotNull FillCompleteness completeness) {
        return new ExecutionQuote(requestedVolume, 0L, requestedVolume, 0.0, 0.0, 0.0, 0, completeness);
    }

    public boolean isFullyFilled() {
        return completeness == FillCompleteness.COMPLETE && filledVolume > 0L;
    }

    public double fillRatio() {
        return requestedVolume > 0L ? (double) filledVolume / requestedVolume : 1.0;
    }

    /** Volume-weighted average execution price, or empty when nothing filled. */
    public @NotNull OptionalDouble vwap() {
        return filledVolume > 0L ? OptionalDouble.of(totalCoins / filledVolume) : OptionalDouble.empty();
    }

    /** Relative price impact from {@code bestPrice} to {@link #vwap()}, or empty when nothing filled. */
    public @NotNull OptionalDouble slippage() {
        if (filledVolume <= 0L || bestPrice <= 0.0) return OptionalDouble.empty();

        double avg = totalCoins / filledVolume;

        return OptionalDouble.of(Math.abs(avg - bestPrice) / bestPrice);
    }

    /** Relative tail impact from {@code bestPrice} to {@code worstPrice}, or empty when nothing filled. */
    public @NotNull OptionalDouble worstImpact() {
        if (filledVolume <= 0L || bestPrice <= 0.0) return OptionalDouble.empty();

        return OptionalDouble.of(Math.abs(worstPrice - bestPrice) / bestPrice);
    }

    /** Gross coins lost (or extra paid) compared to filling {@code filledVolume} entirely at {@code bestPrice}. */
    public double coinLossVsTop() {
        return filledVolume > 0L ? Math.abs(bestPrice * filledVolume - totalCoins) : 0.0;
    }

    public double netProceeds(@NotNull TaxRate taxRate) {
        return taxRate.applyTo(totalCoins);
    }

    public @NotNull OptionalDouble netVwap(@NotNull TaxRate taxRate) {
        var avg = vwap();

        return avg.isPresent()
                ? OptionalDouble.of(taxRate.applyTo(avg.getAsDouble()))
                : OptionalDouble.empty();
    }
}