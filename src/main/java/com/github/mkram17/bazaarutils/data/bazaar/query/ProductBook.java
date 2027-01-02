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

/**
 * Stateless two-sided live handle over one product's {@link ProductData}.
 *
 * <p>Every two-sided read ({@link #spread()}, {@link #imbalance}, {@link #flow()},
 * {@link #lastUpdatedAt()}, {@link #lastSnapshotAt()}, {@link #isStale}) captures a single
 * tear-free {@link ProductData.Snapshot} with one volatile load and zero allocation.
 */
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

    /** Tear-free reconciled top-of-book spread, or empty when either side lacks positive liquidity. */
    public Optional<MarketSpread> spread() {
        var snapshot = data.snapshot();

        var bestAsk = snapshot.asks().best();
        var bestBid = snapshot.bids().best();
        if (bestAsk == null || bestBid == null) return Optional.empty();

        double ask = bestAsk.pricePerUnit();
        double bid = bestBid.pricePerUnit();
        if (ask <= 0.0 || bid <= 0.0) return Optional.empty();

        return Optional.of(new MarketSpread(ask, bid));
    }

    public Optional<BookImbalance> imbalance(BookDepth.Window sharedWindow) {
        return imbalance(sharedWindow, sharedWindow);
    }

    /** Tear-free ask/bid depth imbalance computed from a single two-sided book snapshot. */
    public Optional<BookImbalance> imbalance(BookDepth.Window askWindow, BookDepth.Window bidWindow) {
        var snapshot = data.snapshot();

        var askDepth = PriceLadder.computeDepth(snapshot.asks().tradable(), PriceType.INSTABUY, askWindow);
        var bidDepth = PriceLadder.computeDepth(snapshot.bids().tradable(), PriceType.INSTASELL, bidWindow);
        if (askDepth.isEmpty() || bidDepth.isEmpty()) return Optional.empty();

        return Optional.of(new BookImbalance(askDepth.get(), bidDepth.get()));
    }

    /** Tear-free two-sided {@code quick_status} flow aggregate, or empty unless both sides have summary data. */
    public Optional<MarketFlow> flow() {
        var snapshot = data.snapshot();

        var askSummary = snapshot.asks().summary();
        var bidSummary = snapshot.bids().summary();
        if (askSummary == null || bidSummary == null) return Optional.empty();

        return Optional.of(new MarketFlow(askSummary, bidSummary));
    }

    public OptionalLong lastUpdatedAt() {
        long latest = data.snapshot().lastUpdatedAt();

        return latest >= 0L ? OptionalLong.of(latest) : OptionalLong.empty();
    }

    public OptionalLong lastSnapshotAt() {
        long latest = data.snapshot().lastSnapshotAt();

        return latest >= 0L ? OptionalLong.of(latest) : OptionalLong.empty();
    }

    /** Staleness aligned with {@link PriceLadder#isStale} on accepted market snapshot timestamps. */
    public boolean isStale(long maxAgeMs, long nowMs) {
        long latest = data.snapshot().lastSnapshotAt();

        return latest < 0L || (nowMs - latest) > maxAgeMs;
    }
}
