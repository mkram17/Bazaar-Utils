package com.github.mkram17.bazaarutils.events.bazaar.chat;

import lombok.Getter;
import tech.thatgravyboat.skyblockapi.api.events.base.SkyBlockEvent;

/**
 * Raw Bazaar chat event, carrying exactly the values the regex captured.
 *
 * <p>No product ID resolution, tax arithmetic, price derivation, or order matching is
 * applied at this layer. Each subtype documents which fields are safe for which operations
 * (e.g. which price is pre-tax vs post-tax) so that consuming data sources do not have to
 * re-derive those properties.
 */
public abstract sealed class BazaarChatEvent extends SkyBlockEvent
        permits BazaarChatEvent.BuyOrderCreated,
        BazaarChatEvent.SellOfferCreated,
        BazaarChatEvent.BuyOrderCancelled,
        BazaarChatEvent.SellOfferCancelled,
        BazaarChatEvent.BuyOrderFilled,
        BazaarChatEvent.SellOfferFilled,
        BazaarChatEvent.BuyOrderClaimed,
        BazaarChatEvent.SellOfferClaimed,
        BazaarChatEvent.BuyOrderFlipped,
        BazaarChatEvent.InstantBuy,
        BazaarChatEvent.InstantSell,
        BazaarChatEvent.Error {
    /**
     * Wall-clock epoch milliseconds at which this message was received by the chat handler.
     * Used as the {@link com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin} timestamp
     * for the book mutation and storage write produced by the consuming data source.
     */
    @Getter
    public final long receivedAt;

    protected BazaarChatEvent(long receivedAt) {
        this.receivedAt = receivedAt;
    }

    /**
     * "Buy Order Setup! {amount}x {product} for {totalCoins} coins"
     *
     * <p>{@code totalCoins} is the total coins committed, with no tax. Hypixel rounds the
     * displayed total for orders whose value exceeds
     * {@link com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo#FOLDING_THRESHOLD},
     * so the per-unit price derived as {@code totalCoins / amount} may carry up to
     * {@code COIN_EPSILON / amount} error. Prefer the confirmation screen price via
     * {@link com.github.mkram17.bazaarutils.data.OrderRequestAPI} when available.
     */
    public static final class BuyOrderCreated extends BazaarChatEvent {
        /** Display name as it appears in chat; not yet resolved to a product ID. */
        public final String product;

        /** Total coins committed. No tax. Subject to rounding for large orders. */
        public final double totalCoins;

        public final int amount;

        public BuyOrderCreated(long receivedAt, String product, double totalCoins, int amount) {
            super(receivedAt);
            this.product = product;
            this.totalCoins = totalCoins;
            this.amount = amount;
        }
    }

    /**
     * "Sell Offer Setup! {amount}x {product} for {totalCoins} coins"
     *
     * <p>{@code totalCoins} is the post-tax payout Hypixel will deliver when the offer fills,
     * rounded {@code HALF_UP} to 1 decimal place below
     * {@link com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo#FOLDING_THRESHOLD}
     * and to whole coins at or above it. The pre-tax listed price is recovered as
     * {@code truncate(totalCoins / (amount * (1 - taxPct / 100)))}. Prefer the exact
     * confirmation screen price via {@link com.github.mkram17.bazaarutils.data.OrderRequestAPI}
     * when available.
     */
    public static final class SellOfferCreated extends BazaarChatEvent {
        /** Display name as it appears in chat; not yet resolved to a product ID. */
        public final String product;

        /** Post-tax total as reported by Hypixel. */
        public final double totalCoins;

        public final int amount;

        public SellOfferCreated(long receivedAt, String product, double totalCoins, int amount) {
            super(receivedAt);
            this.product = product;
            this.totalCoins = totalCoins;
            this.amount = amount;
        }
    }

    /**
     * "Cancelled! Refunded {refundedCoins} coins from cancelling Buy Order"
     *
     * <p>Item name and volume are absent. The stored order is matched by
     * {@code pricePerItem × unfilledAmount ≈ refundedCoins}.
     */
    public static final class BuyOrderCancelled extends BazaarChatEvent {
        /** Coins returned. Approximately {@code pricePerItem × unfilledAmount} of the cancelled order. */
        public final double refundedCoins;

        public BuyOrderCancelled(long receivedAt, double refundedCoins) {
            super(receivedAt);
            this.refundedCoins = refundedCoins;
        }
    }

    /**
     * "Cancelled! Refunded {amount}x {product} from cancelling Sell Offer"
     *
     * <p>{@code amount} equals the unfilled remainder of the cancelled offer. No coin
     * value is present.
     */
    public static final class SellOfferCancelled extends BazaarChatEvent {
        /** Display name as it appears in chat; not yet resolved to a product ID. */
        public final String product;

        /** Items returned; equals the unfilled remainder of the cancelled sell offer. */
        public final int amount;

        public SellOfferCancelled(long receivedAt, String product, int amount) {
            super(receivedAt);
            this.product = product;
            this.amount = amount;
        }
    }

    /**
     * "Your Buy Order for {amount}x {product} was filled"
     *
     * <p>Price is absent. Consumers match stored orders by product and original volume.
     */
    public static final class BuyOrderFilled extends BazaarChatEvent {
        /** Display name as it appears in chat; not yet resolved to a product ID. */
        public final String product;

        /** Original order volume. Price is not present in this message. */
        public final int amount;

        public BuyOrderFilled(long receivedAt, String product, int amount) {
            super(receivedAt);
            this.product = product;
            this.amount = amount;
        }
    }

    /**
     * "Your Sell Offer for {amount}x {product} was filled"
     *
     * <p>Price is absent. Consumers match stored orders by product and original volume.
     */
    public static final class SellOfferFilled extends BazaarChatEvent {
        /** Display name as it appears in chat; not yet resolved to a product ID. */
        public final String product;

        /** Original order volume. Price is not present in this message. */
        public final int amount;

        public SellOfferFilled(long receivedAt, String product, int amount) {
            super(receivedAt);
            this.product = product;
            this.amount = amount;
        }
    }

    /**
     * "Claimed {amount}x {product} worth {totalCoins} coins bought for {pricePerUnit} each"
     *
     * <p>No tax on buy claims. {@code pricePerUnit} is Hypixel's formatted per-unit price
     * (rounded to whole coins at or above {@link com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo#FOLDING_THRESHOLD})
     * and is the authoritative field for matching stored orders; consumers should wrap it with
     * {@link com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo#displayed(double)}.
     */
    public static final class BuyOrderClaimed extends BazaarChatEvent {
        /** Display name as it appears in chat; not yet resolved to a product ID. */
        public final String product;

        public final int amount;

        /** Total value of claimed items (amount × pricePerUnit). No tax. */
        public final double totalCoins;

        /** Per-unit price as formatted by Hypixel (whole-coin rounded at/above 10,000). Authoritative for order matching via {@code PriceInfo.displayed}. */
        public final double pricePerUnit;

        public BuyOrderClaimed(long receivedAt, String product, int amount, double totalCoins, double pricePerUnit) {
            super(receivedAt);
            this.product = product;
            this.amount = amount;
            this.totalCoins = totalCoins;
            this.pricePerUnit = pricePerUnit;
        }
    }

    /**
     * "Claimed {totalCoins} coins from selling {amount}x {product} at {pricePerUnit} each"
     *
     * <p>{@code totalCoins} is the post-tax payout. {@code pricePerUnit} is the pre-tax
     * listed price formatted by Hypixel (rounded to whole coins at or above
     * {@link com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo#FOLDING_THRESHOLD})
     * and can be compared against stored orders without tax reversal by wrapping it with
     * {@link com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo#displayed(double)}.
     */
    public static final class SellOfferClaimed extends BazaarChatEvent {
        /** Display name as it appears in chat; not yet resolved to a product ID. */
        public final String product;

        public final int amount;

        /** Post-tax payout. Equals {@code amount × pricePerUnit × (1 − taxRate)}. */
        public final double totalCoins;

        /** Pre-tax listed price per unit as formatted by Hypixel (whole-coin rounded at/above 10,000). Match via {@code PriceInfo.displayed}. */
        public final double pricePerUnit;

        public SellOfferClaimed(long receivedAt, String product, int amount, double totalCoins, double pricePerUnit) {
            super(receivedAt);
            this.product = product;
            this.amount = amount;
            this.totalCoins = totalCoins;
            this.pricePerUnit = pricePerUnit;
        }
    }

    /**
     * "Order Flipped! {amount}x {product} for {totalProfit} coins of total expected profit"
     *
     * <p>{@code totalProfit} is not a price — it is the pre-tax {@code (sellPrice − buyPrice) × amount},
     * rounded {@code HALF_UP} to whole coins at or above
     * {@link com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo#FOLDING_THRESHOLD}.
     * Do not apply a tax factor when recovering the sell price:
     * <pre>
     *   sellPrice = truncate(matchedBuy.pricePerItem() + totalProfit / amount)
     * </pre>
     */
    public static final class BuyOrderFlipped extends BazaarChatEvent {
        /** Display name as it appears in chat; not yet resolved to a product ID. */
        public final String product;

        public final int amount;

        /**
         * Total expected profit as reported by Hypixel. Not a price.
         * Divide by {@code amount} to get per-unit profit; add to the matched buy price to
         * recover the sell price. Do not apply tax reversal.
         */
        public final double totalProfit;

        public BuyOrderFlipped(long receivedAt, String product, int amount, double totalProfit) {
            super(receivedAt);
            this.product = product;
            this.amount = amount;
            this.totalProfit = totalProfit;
        }
    }

    /**
     * "Bought {amount}x {product} for {totalCoins} coins"
     *
     * <p>Consumed sell offers. {@code totalCoins} is the total paid; no tax on
     * instant-buy. Per-unit = {@code totalCoins / amount}.
     */
    public static final class InstantBuy extends BazaarChatEvent {
        /** Display name as it appears in chat; not yet resolved to a product ID. */
        public final String product;

        /** Total paid across matched sell levels. No tax. */
        public final double totalCoins;

        public final int amount;

        public InstantBuy(long receivedAt, String product, double totalCoins, int amount) {
            super(receivedAt);
            this.product = product;
            this.totalCoins = totalCoins;
            this.amount = amount;
        }
    }

    /**
     * "Sold {amount}x {product} for {totalCoins} coins"
     *
     * <p>Consumed buy orders at the best bid prices. {@code totalCoins} is the post-tax
     * payout; the Bazaar sell tax has already been deducted by Hypixel before display.
     * This source uses the coin total to walk volume off the INSTASELL (bids) book —
     * no per-unit price is derived from it.
     */
    public static final class InstantSell extends BazaarChatEvent {
        /** Display name as it appears in chat; not yet resolved to a product ID. */
        public final String product;

        /** Post-tax total received. Bazaar sell tax has already been deducted. */
        public final double totalCoins;

        public final int amount;

        public InstantSell(long receivedAt, String product, double totalCoins, int amount) {
            super(receivedAt);
            this.product = product;
            this.totalCoins = totalCoins;
            this.amount = amount;
        }
    }

    /**
     * Rejection or error chat messages emitted by Hypixel Bazaar.
     */
    public abstract static sealed class Error extends BazaarChatEvent
            permits Error.Generic,
            Error.FlipPriceTooLow,
            Error.PlacementPriceNotCompetitive,
            Error.NotEnoughSpaceToClaim,
            Error.UnclaimedGoodsOnCancel {
        public final String message;

        protected Error(long receivedAt, String message) {
            super(receivedAt);
            this.message = message;
        }

        /** Any {@code [Bazaar]} error message not matched by a more specific rejection event. */
        public static final class Generic extends Error {
            public Generic(long receivedAt, String message) {
                super(receivedAt, message);
            }
        }

        /** "[Bazaar] This price of {attemptedPrice}/unit is lower than the old price of {oldPrice}/unit!" */
        public static final class FlipPriceTooLow extends Error {
            public final double attemptedPrice;
            public final double oldPrice;

            public FlipPriceTooLow(long receivedAt, String message, double attemptedPrice, double oldPrice) {
                super(receivedAt, message);
                this.attemptedPrice = attemptedPrice;
                this.oldPrice = oldPrice;
            }
        }

        /** "[Bazaar] Your price isn't competitive enough with the best order/offer's price." */
        public static final class PlacementPriceNotCompetitive extends Error {
            public PlacementPriceNotCompetitive(long receivedAt, String message) {
                super(receivedAt, message);
            }
        }

        /** "[Bazaar] You don't have the space required to claim that!" */
        public static final class NotEnoughSpaceToClaim extends Error {
            public NotEnoughSpaceToClaim(long receivedAt, String message) {
                super(receivedAt, message);
            }
        }

        /** "[Bazaar] You have goods to claim on this order!" */
        public static final class UnclaimedGoodsOnCancel extends Error {
            public UnclaimedGoodsOnCancel(long receivedAt, String message) {
                super(receivedAt, message);
            }
        }
    }
}