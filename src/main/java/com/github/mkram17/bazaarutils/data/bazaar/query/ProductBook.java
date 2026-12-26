package com.github.mkram17.bazaarutils.data.bazaar.query;

import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import com.github.mkram17.bazaarutils.data.bazaar.query.analytics.BookDepth;
import com.github.mkram17.bazaarutils.data.bazaar.query.analytics.BookImbalance;
import com.github.mkram17.bazaarutils.data.bazaar.query.analytics.MarketFlow;
import com.github.mkram17.bazaarutils.data.bazaar.query.analytics.MarketSpread;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import org.jetbrains.annotations.NotNull;

import java.util.Optional;
import java.util.OptionalLong;

/** Stateless two-sided live handle over one product's {@link ProductData}. */
public final class ProductBook {
    private final @NotNull ProductData data;
    private final @NotNull PriceLadder asks;
    private final @NotNull PriceLadder bids;

    public ProductBook(@NotNull ProductData data) {
        this.data = data;
        this.asks = new PriceLadder(data, PriceType.INSTABUY);
        this.bids = new PriceLadder(data, PriceType.INSTASELL);
    }

    public @NotNull String productId() {
        return data.getProductId();
    }

    public @NotNull PriceLadder side(@NotNull PriceType type) {
        return type == PriceType.INSTABUY ? asks : bids;
    }

    public @NotNull PriceLadder side(@NotNull TransactionType transaction) {
        return side(transaction.getPriceType());
    }

    public @NotNull PriceLadder asks() {
        return asks;
    }

    public @NotNull PriceLadder bids() {
        return bids;
    }

    /** Live reconciled top-of-book spread, or empty when either side lacks positive liquidity. */
    public @NotNull Optional<MarketSpread> spread() {
        var askOpt = asks().bestPrice();
        var bidOpt = bids().bestPrice();
        if (askOpt.isEmpty() || bidOpt.isEmpty()) return Optional.empty();

        double ask = askOpt.getAsDouble();
        double bid = bidOpt.getAsDouble();
        if (ask <= 0.0 || bid <= 0.0) return Optional.empty();

        return Optional.of(new MarketSpread(ask, bid));
    }

    public @NotNull Optional<BookImbalance> imbalance(@NotNull BookDepth.Window sharedWindow) {
        return imbalance(sharedWindow, sharedWindow);
    }

    public @NotNull Optional<BookImbalance> imbalance(@NotNull BookDepth.Window askWindow, @NotNull BookDepth.Window bidWindow) {
        var askDepth = asks().depth(askWindow);
        var bidDepth = bids().depth(bidWindow);
        if (askDepth.isEmpty() || bidDepth.isEmpty()) return Optional.empty();

        return Optional.of(new BookImbalance(askDepth.get(), bidDepth.get()));
    }

    /** Two-sided {@code quick_status} flow aggregate, or empty unless both sides have summary data. */
    public @NotNull Optional<MarketFlow> flow() {
        var askSummary = asks().summary();
        var bidSummary = bids().summary();
        if (askSummary.isEmpty() || bidSummary.isEmpty()) return Optional.empty();

        return Optional.of(new MarketFlow(askSummary.get(), bidSummary.get()));
    }

    public @NotNull OptionalLong lastUpdatedAt() {
        long latest = Math.max(data.lastUpdatedAt(PriceType.INSTABUY), data.lastUpdatedAt(PriceType.INSTASELL));

        return latest >= 0L ? OptionalLong.of(latest) : OptionalLong.empty();
    }

    public boolean isStale(long maxAgeMs, long nowMs) {
        long latest = Math.max(data.lastUpdatedAt(PriceType.INSTABUY), data.lastUpdatedAt(PriceType.INSTASELL));

        return latest < 0L || (nowMs - latest) > maxAgeMs;
    }
}