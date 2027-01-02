package com.github.mkram17.bazaarutils.data.bazaar.query.analytics;

import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRate;

import com.google.common.base.Preconditions;
import org.jspecify.annotations.NullMarked;

/** Two-sided top-of-book spread metrics with explicit denominator semantics. */
@NullMarked
public record MarketSpread(double bestAsk, double bestBid) {
    public MarketSpread {
        Preconditions.checkArgument(Double.isFinite(bestAsk) && bestAsk > 0.0, "bestAsk must be finite and positive: %s", bestAsk);
        Preconditions.checkArgument(Double.isFinite(bestBid) && bestBid > 0.0, "bestBid must be finite and positive: %s", bestBid);
    }

    /** {@code bestAsk - bestBid} in coins; negative when crossed/inverted. */
    public double absoluteSpread() {
        return bestAsk - bestBid;
    }

    public double midPrice() {
        return (bestAsk + bestBid) / 2.0;
    }

    public boolean isInverted() {
        return bestBid >= bestAsk;
    }

    /** {@code (bestAsk - bestBid) / bestAsk} — bounded in {@code [0, 1)} for normal books ("bids are X% below asks"). */
    public double discountFromAsk() {
        return (bestAsk - bestBid) / bestAsk;
    }

    /** {@code (bestAsk - bestBid) / bestBid} — gross flip ROI before tax. */
    public double markupOverBid() {
        return (bestAsk - bestBid) / bestBid;
    }

    /** {@code bestAsk / bestBid} — direct ask-to-bid price multiple. */
    public double priceRatio() {
        return bestAsk / bestBid;
    }

    /** Post-tax flip return when buying at {@code bestBid} and selling at {@code bestAsk}. */
    public double netFlipMargin(TaxRate taxRate) {
        return (taxRate.applyTo(bestAsk) - bestBid) / bestBid;
    }
}
