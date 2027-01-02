package com.github.mkram17.bazaarutils.data.bazaar.query;

import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import com.github.mkram17.bazaarutils.data.bazaar.query.analytics.BookDepth;
import com.github.mkram17.bazaarutils.data.bazaar.query.analytics.BookImbalance;
import com.github.mkram17.bazaarutils.data.bazaar.query.analytics.MarketFlow;
import com.github.mkram17.bazaarutils.data.bazaar.query.analytics.MarketSpread;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import org.jspecify.annotations.NullMarked;

import java.util.Optional;
import java.util.OptionalLong;

/** Stateless two-sided live handle over one product's {@link ProductData}. */
@NullMarked
public final class ProductBook {
    private final ProductData data;
    private final PriceLadder asks;
    private final PriceLadder bids;

    public ProductBook(ProductData data) {
        this.data = data;
        this.asks = new PriceLadder(data, PriceType.INSTABUY);
        this.bids = new PriceLadder(data, PriceType.INSTASELL);
    }

    public String productId() {
        return data.getProductId();
    }

    public PriceLadder side(PriceType type) {
        return type == PriceType.INSTABUY ? asks : bids;
    }

    public PriceLadder side(TransactionType transaction) {
        return side(transaction.getPriceType());
    }

    public PriceLadder asks() {
        return asks;
    }

    public PriceLadder bids() {
        return bids;
    }

    /** Live reconciled top-of-book spread, or empty when either side lacks positive liquidity. */
    public Optional<MarketSpread> spread() {
        var askOpt = asks().bestPrice();
        var bidOpt = bids().bestPrice();
        if (askOpt.isEmpty() || bidOpt.isEmpty()) return Optional.empty();

        double ask = askOpt.getAsDouble();
        double bid = bidOpt.getAsDouble();
        if (ask <= 0.0 || bid <= 0.0) return Optional.empty();

        return Optional.of(new MarketSpread(ask, bid));
    }

    public Optional<BookImbalance> imbalance(BookDepth.Window sharedWindow) {
        return imbalance(sharedWindow, sharedWindow);
    }

    public Optional<BookImbalance> imbalance(BookDepth.Window askWindow, BookDepth.Window bidWindow) {
        var askDepth = asks().depth(askWindow);
        var bidDepth = bids().depth(bidWindow);
        if (askDepth.isEmpty() || bidDepth.isEmpty()) return Optional.empty();

        return Optional.of(new BookImbalance(askDepth.get(), bidDepth.get()));
    }

    /** Two-sided {@code quick_status} flow aggregate, or empty unless both sides have summary data. */
    public Optional<MarketFlow> flow() {
        var askSummary = asks().summary();
        var bidSummary = bids().summary();
        if (askSummary.isEmpty() || bidSummary.isEmpty()) return Optional.empty();

        return Optional.of(new MarketFlow(askSummary.get(), bidSummary.get()));
    }

    public OptionalLong lastUpdatedAt() {
        long latest = Math.max(data.lastUpdatedAt(PriceType.INSTABUY), data.lastUpdatedAt(PriceType.INSTASELL));

        return latest >= 0L ? OptionalLong.of(latest) : OptionalLong.empty();
    }

    public boolean isStale(long maxAgeMs, long nowMs) {
        long latest = Math.max(data.lastUpdatedAt(PriceType.INSTABUY), data.lastUpdatedAt(PriceType.INSTASELL));

        return latest < 0L || (nowMs - latest) > maxAgeMs;
    }
}