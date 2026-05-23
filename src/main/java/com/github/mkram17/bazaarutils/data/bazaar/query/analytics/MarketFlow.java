package com.github.mkram17.bazaarutils.data.bazaar.query.analytics;

import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import org.jetbrains.annotations.NotNull;

import java.util.Optional;
import java.util.OptionalDouble;

/** Two-sided rolling flow and weighted-price aggregates derived from Hypixel's {@code quick_status}. */
public record MarketFlow(@NotNull ProductData.Summary askSummary, @NotNull ProductData.Summary bidSummary) {
    /** 7-day instant-buy volume (demand hitting sell offers). */
    public long buyMovingWeek() {
        return askSummary.movingWeek();
    }

    /** 7-day instant-sell volume (supply hitting buy orders). */
    public long sellMovingWeek() {
        return bidSummary.movingWeek();
    }

    public long totalMovingWeek() {
        return buyMovingWeek() + sellMovingWeek();
    }

    public @NotNull OptionalDouble dailyTurnoverCoins() {
        var askDaily = askSummary.dailyNotional();
        var bidDaily = bidSummary.dailyNotional();
        if (askDaily.isEmpty() && bidDaily.isEmpty()) return OptionalDouble.empty();

        return OptionalDouble.of(askDaily.orElse(0.0) + bidDaily.orElse(0.0));
    }

    /** {@code (buyMovingWeek - sellMovingWeek) / totalMovingWeek} in {@code [-1, +1]}. */
    public @NotNull OptionalDouble flowImbalance() {
        long total = totalMovingWeek();

        return total > 0L
                ? OptionalDouble.of((double) (buyMovingWeek() - sellMovingWeek()) / total)
                : OptionalDouble.empty();
    }

    public @NotNull OptionalDouble buyToSellRatio() {
        long sell = sellMovingWeek();

        return sell > 0L
                ? OptionalDouble.of((double) buyMovingWeek() / sell)
                : OptionalDouble.empty();
    }

    /** Spread computed from Hypixel's top-2% weighted prices — resistant to 1x top-of-book spoofing. */
    public @NotNull Optional<MarketSpread> weightedSpread() {
        double ask = askSummary.weightedPrice();
        double bid = bidSummary.weightedPrice();

        return (ask > 0.0 && bid > 0.0)
                ? Optional.of(new MarketSpread(ask, bid))
                : Optional.empty();
    }
}