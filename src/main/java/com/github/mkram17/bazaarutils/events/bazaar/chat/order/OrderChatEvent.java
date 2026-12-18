package com.github.mkram17.bazaarutils.events.bazaar.chat.order;

import com.github.mkram17.bazaarutils.events.bazaar.chat.BazaarChatDispatch;
import com.github.mkram17.bazaarutils.events.bazaar.chat.BazaarChatDispatch.ChatMatch;
import com.github.mkram17.bazaarutils.events.bazaar.chat.BazaarChatEvent;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import org.jetbrains.annotations.NotNull;

import java.util.regex.Pattern;

/**
 * Raw Hypixel Bazaar order lifecycle settlement chat events.
 *
 * <p>Each subtype preserves distinct buy-order vs. sell-offer semantics (including which
 * totals are pre-tax vs. post-tax) so consuming data sources do not re-derive those properties.
 */
public abstract sealed class OrderChatEvent extends BazaarChatEvent
        permits OrderChatEvent.BuyOrderCreated,
        OrderChatEvent.SellOfferCreated,
        OrderChatEvent.BuyOrderCancelled,
        OrderChatEvent.SellOfferCancelled,
        OrderChatEvent.BuyOrderFilled,
        OrderChatEvent.SellOfferFilled,
        OrderChatEvent.BuyOrderClaimed,
        OrderChatEvent.SellOfferClaimed,
        OrderChatEvent.BuyOrderFlipped {

    private static final Pattern BUY_ORDER_CREATED = Pattern.compile("^Buy Order Setup! (?<amount>[\\d,]+)x (?<item>.+?) for (?<price>[\\d,.]+) coins");
    private static final Pattern SELL_OFFER_CREATED = Pattern.compile("^Sell Offer Setup! (?<amount>[\\d,]+)x (?<item>.+?) for (?<price>[\\d,.]+) coins");
    private static final Pattern BUY_ORDER_CANCELLED = Pattern.compile("^Cancelled! Refunded (?<coins>[\\d,.]+) coins from cancelling Buy Order");
    private static final Pattern SELL_OFFER_CANCELLED = Pattern.compile("^Cancelled! Refunded (?<amount>[\\d,]+)x (?<item>.+?) from cancelling Sell Offer");
    private static final Pattern BUY_ORDER_FILLED = Pattern.compile("^Your (?<coop>co-op )?Buy Order for (?<amount>[\\d,]+)x (?<item>.+?) was filled");
    private static final Pattern SELL_OFFER_FILLED = Pattern.compile("^Your (?<coop>co-op )?Sell Offer for (?<amount>[\\d,]+)x (?<item>.+?) was filled");
    private static final Pattern BUY_ORDER_CLAIMED = Pattern.compile("^Claimed (?<amount>[\\d,]+)x (?<item>.+?) worth (?<coins>[\\d,.]+) coins bought for (?<price>[\\d,.]+) each");
    private static final Pattern SELL_OFFER_CLAIMED = Pattern.compile("^Claimed (?<coins>[\\d,.]+) coins from selling (?<amount>[\\d,]+)x (?<item>.+?) at (?<price>[\\d,.]+) each");
    private static final Pattern BUY_ORDER_FLIPPED = Pattern.compile("^Order Flipped! (?<amount>[\\d,]+)x (?<item>.+?) for (?<profit>-?[\\d,.]+) coins of total expected profit");

    protected OrderChatEvent(long receivedAt) {
        super(receivedAt);
    }

    public static void register(@NotNull BazaarChatDispatch.Builder dispatch) {
        dispatch
                .on("Order", BUY_ORDER_FLIPPED, BuyOrderFlipped::new)
                .on("Buy", BUY_ORDER_CREATED, BuyOrderCreated::new)
                .on("Sell", SELL_OFFER_CREATED, SellOfferCreated::new)
                .on("Cancelled!", BUY_ORDER_CANCELLED, BuyOrderCancelled::new)
                .on("Cancelled!", SELL_OFFER_CANCELLED, SellOfferCancelled::new)
                .on("Your", BUY_ORDER_FILLED, BuyOrderFilled::new)
                .on("Your", SELL_OFFER_FILLED, SellOfferFilled::new)
                .on("Claimed", BUY_ORDER_CLAIMED, BuyOrderClaimed::new)
                .on("Claimed", SELL_OFFER_CLAIMED, SellOfferClaimed::new);
    }

    /**
     * "Buy Order Setup! {amount}x {product} for {totalCoins} coins"
     *
     * <p>{@code totalCoins} is the total coins committed, with no tax, formatted
     * {@code HALF_EVEN} via {@link PriceInfo#hypixelDisplay(double)}
     * (to 1 decimal place below {@link PriceInfo#FOLDING_THRESHOLD}
     * and whole coins at or above it) and inverted via
     * {@link PriceInfo#fromDisplayedTotal(double, int)}.
     * Prefer the confirmation screen price via
     * {@link com.github.mkram17.bazaarutils.data.OrderRequestAPI} when available.
     */
    public static final class BuyOrderCreated extends OrderChatEvent {
        /** Display name as it appears in chat; not yet resolved to a product ID. */
        public final @NotNull String product;

        /** Total coins committed. No tax. Subject to rounding for large orders. */
        public final double totalCoins;

        public final int amount;

        public BuyOrderCreated(long receivedAt, @NotNull String product, double totalCoins, int amount) {
            super(receivedAt);
            this.product = product;
            this.totalCoins = totalCoins;
            this.amount = amount;
        }

        private BuyOrderCreated(@NotNull ChatMatch match) {
            this(match.receivedAt(), match.text("item"), match.decimal("price"), match.integer("amount"));
        }
    }

    /**
     * "Sell Offer Setup! {amount}x {product} for {totalCoins} coins"
     *
     * <p>{@code totalCoins} is the post-tax payout Hypixel will deliver when the offer fills,
     * formatted {@code HALF_EVEN} via {@link PriceInfo#hypixelDisplay(double)}
     * (1 decimal place below {@link PriceInfo#FOLDING_THRESHOLD}
     * and whole coins at or above it). The pre-tax listed price is inverted via
     * {@link PriceInfo#fromDisplayedTotal(double, int, double)}.
     * Prefer the exact confirmation screen price via
     * {@link com.github.mkram17.bazaarutils.data.OrderRequestAPI} when available.
     */
    public static final class SellOfferCreated extends OrderChatEvent {
        /** Display name as it appears in chat; not yet resolved to a product ID. */
        public final @NotNull String product;

        /** Post-tax total as reported by Hypixel. */
        public final double totalCoins;

        public final int amount;

        public SellOfferCreated(long receivedAt, @NotNull String product, double totalCoins, int amount) {
            super(receivedAt);
            this.product = product;
            this.totalCoins = totalCoins;
            this.amount = amount;
        }

        private SellOfferCreated(@NotNull ChatMatch match) {
            this(match.receivedAt(), match.text("item"), match.decimal("price"), match.integer("amount"));
        }
    }

    /**
     * "Cancelled! Refunded {refundedCoins} coins from cancelling Buy Order"
     *
     * <p>Item name and volume are absent. The stored order is matched by
     * {@code pricePerItem × unfilledAmount ≈ refundedCoins}.
     */
    public static final class BuyOrderCancelled extends OrderChatEvent {
        /** Coins returned. Approximately {@code pricePerItem × unfilledAmount} of the cancelled order. */
        public final double refundedCoins;

        public BuyOrderCancelled(long receivedAt, double refundedCoins) {
            super(receivedAt);
            this.refundedCoins = refundedCoins;
        }

        private BuyOrderCancelled(@NotNull ChatMatch match) {
            this(match.receivedAt(), match.decimal("coins"));
        }
    }

    /**
     * "Cancelled! Refunded {amount}x {product} from cancelling Sell Offer"
     *
     * <p>{@code amount} equals the unfilled remainder of the cancelled offer. No coin
     * value is present.
     */
    public static final class SellOfferCancelled extends OrderChatEvent {
        /** Display name as it appears in chat; not yet resolved to a product ID. */
        public final @NotNull String product;

        /** Items returned; equals the unfilled remainder of the cancelled sell offer. */
        public final int amount;

        public SellOfferCancelled(long receivedAt, @NotNull String product, int amount) {
            super(receivedAt);
            this.product = product;
            this.amount = amount;
        }

        private SellOfferCancelled(@NotNull ChatMatch match) {
            this(match.receivedAt(), match.text("item"), match.integer("amount"));
        }
    }

    /**
     * "Your Buy Order for {amount}x {product} was filled" ({@code coopPeer = false}) or
     * "Your co-op Buy Order for {amount}x {product} was filled" ({@code coopPeer = true}).
     *
     * <p>Price is absent. Consumers match stored orders by product, original volume, and attribution.
     */
    public static final class BuyOrderFilled extends OrderChatEvent {
        /** Display name as it appears in chat; not yet resolved to a product ID. */
        public final @NotNull String product;

        /** Original order volume. Price is not present in this message. */
        public final int amount;

        /** {@code true} when Hypixel emitted the {@code "Your co-op Buy Order ..."} variant placed by a co-op peer. */
        public final boolean coopPeer;

        public BuyOrderFilled(long receivedAt, @NotNull String product, int amount, boolean coopPeer) {
            super(receivedAt);
            this.product = product;
            this.amount = amount;
            this.coopPeer = coopPeer;
        }

        private BuyOrderFilled(@NotNull ChatMatch match) {
            this(match.receivedAt(), match.text("item"), match.integer("amount"), match.flag("coop"));
        }
    }

    /**
     * "Your Sell Offer for {amount}x {product} was filled" ({@code coopPeer = false}) or
     * "Your co-op Sell Offer for {amount}x {product} was filled" ({@code coopPeer = true}).
     *
     * <p>Price is absent. Consumers match stored orders by product, original volume, and attribution.
     */
    public static final class SellOfferFilled extends OrderChatEvent {
        /** Display name as it appears in chat; not yet resolved to a product ID. */
        public final @NotNull String product;

        /** Original order volume. Price is not present in this message. */
        public final int amount;

        /** {@code true} when Hypixel emitted the {@code "Your co-op Sell Offer ..."} variant placed by a co-op peer. */
        public final boolean coopPeer;

        public SellOfferFilled(long receivedAt, @NotNull String product, int amount, boolean coopPeer) {
            super(receivedAt);
            this.product = product;
            this.amount = amount;
            this.coopPeer = coopPeer;
        }

        private SellOfferFilled(@NotNull ChatMatch match) {
            this(match.receivedAt(), match.text("item"), match.integer("amount"), match.flag("coop"));
        }
    }

    /**
     * "Claimed {amount}x {product} worth {totalCoins} coins bought for {pricePerUnit} each"
     *
     * <p>No tax on buy claims. {@code pricePerUnit} is Hypixel's formatted per-unit price
     * ({@code HALF_EVEN} to whole coins at or above {@link PriceInfo#FOLDING_THRESHOLD})
     * and is the authoritative field for matching stored orders; consumers should wrap it with
     * {@link PriceInfo#displayed(double)}.
     */
    public static final class BuyOrderClaimed extends OrderChatEvent {
        /** Display name as it appears in chat; not yet resolved to a product ID. */
        public final @NotNull String product;

        public final int amount;

        /** Total value of claimed items (amount × pricePerUnit). No tax. */
        public final double totalCoins;

        /** Per-unit price as formatted by Hypixel (whole-coin rounded at/above 10,000). Authoritative for order matching via {@code PriceInfo.displayed}. */
        public final double pricePerUnit;

        public BuyOrderClaimed(long receivedAt, @NotNull String product, int amount, double totalCoins, double pricePerUnit) {
            super(receivedAt);
            this.product = product;
            this.amount = amount;
            this.totalCoins = totalCoins;
            this.pricePerUnit = pricePerUnit;
        }

        private BuyOrderClaimed(@NotNull ChatMatch match) {
            this(match.receivedAt(), match.text("item"), match.integer("amount"), match.decimal("coins"), match.decimal("price"));
        }
    }

    /**
     * "Claimed {totalCoins} coins from selling {amount}x {product} at {pricePerUnit} each"
     *
     * <p>{@code totalCoins} is the post-tax payout. {@code pricePerUnit} is the pre-tax
     * listed price formatted by Hypixel ({@code HALF_EVEN} to whole coins at or above
     * {@link PriceInfo#FOLDING_THRESHOLD})
     * and can be compared against stored orders without tax reversal by wrapping it with
     * {@link PriceInfo#displayed(double)}.
     */
    public static final class SellOfferClaimed extends OrderChatEvent {
        /** Display name as it appears in chat; not yet resolved to a product ID. */
        public final @NotNull String product;

        public final int amount;

        /** Post-tax payout. Equals {@code amount × pricePerUnit × (1 − taxRate)}. */
        public final double totalCoins;

        /** Pre-tax listed price per unit as formatted by Hypixel (whole-coin rounded at/above 10,000). Match via {@code PriceInfo.displayed}. */
        public final double pricePerUnit;

        public SellOfferClaimed(long receivedAt, @NotNull String product, int amount, double totalCoins, double pricePerUnit) {
            super(receivedAt);
            this.product = product;
            this.amount = amount;
            this.totalCoins = totalCoins;
            this.pricePerUnit = pricePerUnit;
        }

        private SellOfferClaimed(@NotNull ChatMatch match) {
            this(match.receivedAt(), match.text("item"), match.integer("amount"), match.decimal("coins"), match.decimal("price"));
        }
    }

    /**
     * "Order Flipped! {amount}x {product} for {totalProfit} coins of total expected profit"
     *
     * <p>{@code totalProfit} is not a price — it is the pre-tax {@code (sellPrice − buyPrice) × amount},
     * formatted {@code HALF_EVEN} via {@link PriceInfo#hypixelDisplay(double)}
     * (whole coins at or above {@link PriceInfo#FOLDING_THRESHOLD})
     * and inverted via {@link PriceInfo#fromDisplayedFlipProfit(double, int, double, int)}.
     * Do not apply a tax factor when recovering the sell price.
     */
    public static final class BuyOrderFlipped extends OrderChatEvent {
        /** Display name as it appears in chat; not yet resolved to a product ID. */
        public final @NotNull String product;

        public final int amount;

        /**
         * Total expected profit as reported by Hypixel. Not a price.
         * Divide by {@code amount} to get per-unit profit; add to the matched buy price to
         * recover the sell price. Do not apply tax reversal.
         */
        public final double totalProfit;

        public BuyOrderFlipped(long receivedAt, @NotNull String product, int amount, double totalProfit) {
            super(receivedAt);
            this.product = product;
            this.amount = amount;
            this.totalProfit = totalProfit;
        }

        private BuyOrderFlipped(@NotNull ChatMatch match) {
            this(match.receivedAt(), match.text("item"), match.integer("amount"), match.decimal("profit"));
        }
    }
}
