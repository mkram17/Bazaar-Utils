package com.github.mkram17.bazaarutils.events.bazaar.chat.market;

import com.github.mkram17.bazaarutils.events.bazaar.chat.BazaarChatDispatch;
import com.github.mkram17.bazaarutils.events.bazaar.chat.BazaarChatDispatch.ChatMatch;
import com.github.mkram17.bazaarutils.events.bazaar.chat.BazaarChatEvent;
import org.jetbrains.annotations.NotNull;

import java.util.regex.Pattern;

/**
 * Raw Hypixel Bazaar instant-execution chat events (book-walking deals with no tracked order).
 */
public abstract sealed class InstantDealChatEvent extends BazaarChatEvent
        permits InstantDealChatEvent.InstantBuy,
        InstantDealChatEvent.InstantSell {

    private static final Pattern INSTANT_BUY = Pattern.compile("^Bought (?<amount>[\\d,]+)x (?<item>.+?) for (?<coins>[\\d,.]+) coins");
    private static final Pattern INSTANT_SELL = Pattern.compile("^Sold (?<amount>[\\d,]+)x (?<item>.+?) for (?<coins>[\\d,.]+) coins");

    protected InstantDealChatEvent(long receivedAt) {
        super(receivedAt);
    }

    public static void register(@NotNull BazaarChatDispatch.Builder dispatch) {
        dispatch
                .on("Bought", INSTANT_BUY, InstantBuy::new)
                .on("Sold", INSTANT_SELL, InstantSell::new);
    }

    /**
     * "Bought {amount}x {product} for {totalCoins} coins"
     *
     * <p>Consumed sell offers. {@code totalCoins} is the total paid; no tax on
     * instant-buy. Per-unit = {@code totalCoins / amount}.
     */
    public static final class InstantBuy extends InstantDealChatEvent {
        /** Display name as it appears in chat; not yet resolved to a product ID. */
        public final @NotNull String product;

        /** Total paid across matched sell levels. No tax. */
        public final double totalCoins;

        public final int amount;

        public InstantBuy(long receivedAt, @NotNull String product, double totalCoins, int amount) {
            super(receivedAt);
            this.product = product;
            this.totalCoins = totalCoins;
            this.amount = amount;
        }

        private InstantBuy(@NotNull ChatMatch match) {
            this(match.receivedAt(), match.text("item"), match.decimal("coins"), match.integer("amount"));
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
    public static final class InstantSell extends InstantDealChatEvent {
        /** Display name as it appears in chat; not yet resolved to a product ID. */
        public final @NotNull String product;

        /** Post-tax total received. Bazaar sell tax has already been deducted. */
        public final double totalCoins;

        public final int amount;

        public InstantSell(long receivedAt, @NotNull String product, double totalCoins, int amount) {
            super(receivedAt);
            this.product = product;
            this.totalCoins = totalCoins;
            this.amount = amount;
        }

        private InstantSell(@NotNull ChatMatch match) {
            this(match.receivedAt(), match.text("item"), match.decimal("coins"), match.integer("amount"));
        }
    }
}
