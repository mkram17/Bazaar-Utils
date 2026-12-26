package com.github.mkram17.bazaarutils.events.bazaar.chat.order;

import com.github.mkram17.bazaarutils.events.bazaar.chat.BazaarChatDispatch;
import com.github.mkram17.bazaarutils.events.bazaar.chat.BazaarChatDispatch.ChatMatch;
import com.github.mkram17.bazaarutils.events.bazaar.chat.BazaarChatEvent;
import org.jetbrains.annotations.NotNull;

import java.util.regex.Pattern;

/**
 * Server-side order rejection chat messages emitted by Hypixel Bazaar that abort an in-flight
 * {@link com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest}.
 *
 * <p>Intermediate operation categories ({@link Placement}, {@link Flip}, {@link Claim},
 * {@link Cancel}, {@link DailyLimitReached}) are abstract sealed classes rather than interfaces
 * because SkyblockAPI's EventBus walks {@code clazz.superclass} only when dispatching events.
 */
public abstract sealed class OrderRejectionEvent extends BazaarChatEvent
        permits OrderRejectionEvent.Placement,
        OrderRejectionEvent.Flip,
        OrderRejectionEvent.Claim,
        OrderRejectionEvent.Cancel,
        OrderRejectionEvent.DailyLimitReached,
        OrderRejectionEvent.OrderNotFound {

    private static final Pattern PLACEMENT_PRICE_NOT_COMPETITIVE = Pattern.compile("^Your price isn't competitive enough with the best order/offer's price\\.?$");
    private static final Pattern PLACEMENT_OVERBIDDING = Pattern.compile("^Your price is way over the best order/offer's price\\.?$");
    private static final Pattern PLACEMENT_INVALID_PRICE = Pattern.compile("^This price doesn't work\\.?$");
    private static final Pattern PLACEMENT_NOT_ENOUGH_COINS = Pattern.compile("^You cannot afford this quantity at this price!$");
    private static final Pattern PLACEMENT_MAX_ORDERS_REACHED = Pattern.compile("^You reached your maximum of (?<limit>\\d+) Bazaar orders!$");

    private static final Pattern FLIP_PRICE_TOO_LOW = Pattern.compile("^This price of (?<price>[\\d,.]+)/unit is lower than the old price of (?<oldPrice>[\\d,.]+)/unit!");
    private static final Pattern FLIP_OVERBIDDING = Pattern.compile("^You are overbidding too much!$");
    private static final Pattern FLIP_INVALID_PRICE = Pattern.compile("^Couldn't parse that price!$");

    private static final Pattern CLAIM_NOT_ENOUGH_SPACE = Pattern.compile("^You don't have the space required to claim that!$");
    private static final Pattern CLAIM_SACKS_FULL = Pattern.compile("^Your Sacks are full!$");
    private static final Pattern CLAIM_NOTHING_TO_CLAIM = Pattern.compile("^Somehow, there was nothing to claim!$");
    private static final Pattern CLAIM_NOTHING_TO_CLAIM_SHORT = Pattern.compile("^There is nothing to claim!$");
    private static final Pattern CLAIM_ERROR_CLAIMING = Pattern.compile("^There was an error claiming that order!$");
    private static final Pattern CANCEL_UNCLAIMED_GOODS = Pattern.compile("^You have goods to claim on this order!$");
    private static final Pattern CANCEL_ALREADY_CANCELLED = Pattern.compile("^Apparently, this order is already cancelled! Weird!$");

    private static final Pattern DAILY_LIMIT_BUY_COINS = Pattern.compile("^You reached the daily limit of coins you may create orders for on the Bazaar!$");
    private static final Pattern DAILY_LIMIT_SELL_ITEMS_VALUE = Pattern.compile("^You reached the daily limit in items value that you may sell on the bazaar!$");
    private static final Pattern ORDER_NOT_FOUND = Pattern.compile("^Couldn't find that order!$");

    public final @NotNull String message;

    protected OrderRejectionEvent(long receivedAt, @NotNull String message) {
        super(receivedAt);
        this.message = message;
    }

    OrderRejectionEvent(@NotNull ChatMatch match) {
        this(match.receivedAt(), match.message());
    }

    public static void register(@NotNull BazaarChatDispatch.Builder dispatch) {
        dispatch
                .on("Your", PLACEMENT_PRICE_NOT_COMPETITIVE, Placement.PriceNotCompetitive::new)
                .on("Your", PLACEMENT_OVERBIDDING, Placement.Overbidding::new)
                .on("This", PLACEMENT_INVALID_PRICE, Placement.InvalidPrice::new)
                .on("You", PLACEMENT_NOT_ENOUGH_COINS, Placement.NotEnoughCoins::new)
                .on("You", PLACEMENT_MAX_ORDERS_REACHED, Placement.MaxOrdersReached::new)
                .on("This", FLIP_PRICE_TOO_LOW, Flip.PriceTooLow::new)
                .on("You", FLIP_OVERBIDDING, Flip.Overbidding::new)
                .on("Couldn't", FLIP_INVALID_PRICE, Flip.InvalidPrice::new)
                .on("You", CLAIM_NOT_ENOUGH_SPACE, Claim.NotEnoughSpace::new)
                .on("Your", CLAIM_SACKS_FULL, Claim.SacksFull::new)
                .on("Somehow,", CLAIM_NOTHING_TO_CLAIM, Claim.NothingToClaim::new)
                .on("There", CLAIM_NOTHING_TO_CLAIM_SHORT, Claim.NothingToClaim::new)
                .on("There", CLAIM_ERROR_CLAIMING, Claim.ErrorClaiming::new)
                .on("You", CANCEL_UNCLAIMED_GOODS, Cancel.UnclaimedGoods::new)
                .on("Apparently,", CANCEL_ALREADY_CANCELLED, Cancel.AlreadyCancelled::new)
                .on("You", DAILY_LIMIT_BUY_COINS, DailyLimitReached.BuyCoins::new)
                .on("You", DAILY_LIMIT_SELL_ITEMS_VALUE, DailyLimitReached.SellItemsValue::new)
                .on("Couldn't", ORDER_NOT_FOUND, OrderNotFound::new);
    }

    /** Rejections emitted after clicking Confirm on a placement confirmation screen. */
    public abstract static sealed class Placement extends OrderRejectionEvent
            permits Placement.PriceNotCompetitive,
            Placement.Overbidding,
            Placement.InvalidPrice,
            Placement.NotEnoughCoins,
            Placement.MaxOrdersReached {

        protected Placement(long receivedAt, @NotNull String message) {
            super(receivedAt, message);
        }

        Placement(@NotNull ChatMatch match) {
            super(match);
        }

        /** "[Bazaar] Your price isn't competitive enough with the best order/offer's price." */
        public static final class PriceNotCompetitive extends Placement {
            public PriceNotCompetitive(long receivedAt, @NotNull String message) {
                super(receivedAt, message);
            }

            private PriceNotCompetitive(@NotNull ChatMatch match) {
                super(match);
            }
        }

        /** "[Bazaar] Your price is way over the best order/offer's price" */
        public static final class Overbidding extends Placement {
            public Overbidding(long receivedAt, @NotNull String message) {
                super(receivedAt, message);
            }

            private Overbidding(@NotNull ChatMatch match) {
                super(match);
            }
        }

        /** "[Bazaar] This price doesn't work." */
        public static final class InvalidPrice extends Placement {
            public InvalidPrice(long receivedAt, @NotNull String message) {
                super(receivedAt, message);
            }

            private InvalidPrice(@NotNull ChatMatch match) {
                super(match);
            }
        }

        /** "[Bazaar] You cannot afford this quantity at this price!" (Buy orders only.) */
        public static final class NotEnoughCoins extends Placement {
            public NotEnoughCoins(long receivedAt, @NotNull String message) {
                super(receivedAt, message);
            }

            private NotEnoughCoins(@NotNull ChatMatch match) {
                super(match);
            }
        }

        /** "[Bazaar] You reached your maximum of {limit} Bazaar orders!" */
        public static final class MaxOrdersReached extends Placement {
            public final int limit;

            public MaxOrdersReached(long receivedAt, @NotNull String message, int limit) {
                super(receivedAt, message);
                this.limit = limit;
            }

            private MaxOrdersReached(@NotNull ChatMatch match) {
                this(match.receivedAt(), match.message(), match.integer("limit"));
            }
        }
    }

    /** Rejections emitted after submitting a flip price sign. */
    public abstract static sealed class Flip extends OrderRejectionEvent
            permits Flip.PriceTooLow,
            Flip.Overbidding,
            Flip.InvalidPrice {

        protected Flip(long receivedAt, @NotNull String message) {
            super(receivedAt, message);
        }

        Flip(@NotNull ChatMatch match) {
            super(match);
        }

        /** "[Bazaar] This price of {attemptedPrice}/unit is lower than the old price of {oldPrice}/unit!" */
        public static final class PriceTooLow extends Flip {
            public final double attemptedPrice;
            public final double oldPrice;

            public PriceTooLow(long receivedAt, @NotNull String message, double attemptedPrice, double oldPrice) {
                super(receivedAt, message);
                this.attemptedPrice = attemptedPrice;
                this.oldPrice = oldPrice;
            }

            private PriceTooLow(@NotNull ChatMatch match) {
                this(match.receivedAt(), match.message(), match.decimal("price"), match.decimal("oldPrice"));
            }
        }

        /** "[Bazaar] You are overbidding too much!" */
        public static final class Overbidding extends Flip {
            public Overbidding(long receivedAt, @NotNull String message) {
                super(receivedAt, message);
            }

            private Overbidding(@NotNull ChatMatch match) {
                super(match);
            }
        }

        /** "[Bazaar] Couldn't parse that price!" */
        public static final class InvalidPrice extends Flip {
            public InvalidPrice(long receivedAt, @NotNull String message) {
                super(receivedAt, message);
            }

            private InvalidPrice(@NotNull ChatMatch match) {
                super(match);
            }
        }
    }

    /** Rejections emitted when claiming filled goods from an order. */
    public abstract static sealed class Claim extends OrderRejectionEvent
            permits Claim.NotEnoughSpace,
            Claim.SacksFull,
            Claim.NothingToClaim,
            Claim.ErrorClaiming {

        protected Claim(long receivedAt, @NotNull String message) {
            super(receivedAt, message);
        }

        Claim(@NotNull ChatMatch match) {
            super(match);
        }

        /** "[Bazaar] You don't have the space required to claim that!" */
        public static final class NotEnoughSpace extends Claim {
            public NotEnoughSpace(long receivedAt, @NotNull String message) {
                super(receivedAt, message);
            }

            private NotEnoughSpace(@NotNull ChatMatch match) {
                super(match);
            }
        }

        /** "[Bazaar] Your Sacks are full!" */
        public static final class SacksFull extends Claim {
            public SacksFull(long receivedAt, @NotNull String message) {
                super(receivedAt, message);
            }

            private SacksFull(@NotNull ChatMatch match) {
                super(match);
            }
        }

        /** "[Bazaar] Somehow, there was nothing to claim!" / "[Bazaar] There is nothing to claim!" */
        public static final class NothingToClaim extends Claim {
            public NothingToClaim(long receivedAt, @NotNull String message) {
                super(receivedAt, message);
            }

            private NothingToClaim(@NotNull ChatMatch match) {
                super(match);
            }
        }

        /** "[Bazaar] There was an error claiming that order!" */
        public static final class ErrorClaiming extends Claim {
            public ErrorClaiming(long receivedAt, @NotNull String message) {
                super(receivedAt, message);
            }

            private ErrorClaiming(@NotNull ChatMatch match) {
                super(match);
            }
        }
    }

    /** Rejections emitted when cancelling an order from Order Options. */
    public abstract static sealed class Cancel extends OrderRejectionEvent
            permits Cancel.UnclaimedGoods,
            Cancel.AlreadyCancelled {

        protected Cancel(long receivedAt, @NotNull String message) {
            super(receivedAt, message);
        }

        Cancel(@NotNull ChatMatch match) {
            super(match);
        }

        /** "[Bazaar] You have goods to claim on this order!" */
        public static final class UnclaimedGoods extends Cancel {
            public UnclaimedGoods(long receivedAt, @NotNull String message) {
                super(receivedAt, message);
            }

            private UnclaimedGoods(@NotNull ChatMatch match) {
                super(match);
            }
        }

        /** "[Bazaar] Apparently, this order is already cancelled! Weird!" */
        public static final class AlreadyCancelled extends Cancel {
            public AlreadyCancelled(long receivedAt, @NotNull String message) {
                super(receivedAt, message);
            }

            private AlreadyCancelled(@NotNull ChatMatch match) {
                super(match);
            }
        }
    }

    /** Side-specific daily Bazaar order limit rejections. */
    public abstract static sealed class DailyLimitReached extends OrderRejectionEvent
            permits DailyLimitReached.BuyCoins,
            DailyLimitReached.SellItemsValue {

        protected DailyLimitReached(long receivedAt, @NotNull String message) {
            super(receivedAt, message);
        }

        DailyLimitReached(@NotNull ChatMatch match) {
            super(match);
        }

        /** "[Bazaar] You reached the daily limit of coins you may create orders for on the Bazaar!" */
        public static final class BuyCoins extends DailyLimitReached {
            public BuyCoins(long receivedAt, @NotNull String message) {
                super(receivedAt, message);
            }

            private BuyCoins(@NotNull ChatMatch match) {
                super(match);
            }
        }

        /** "[Bazaar] You reached the daily limit in items value that you may sell on the bazaar!" */
        public static final class SellItemsValue extends DailyLimitReached {
            public SellItemsValue(long receivedAt, @NotNull String message) {
                super(receivedAt, message);
            }

            private SellItemsValue(@NotNull ChatMatch match) {
                super(match);
            }
        }
    }

    /** "[Bazaar] Couldn't find that order!" */
    public static final class OrderNotFound extends OrderRejectionEvent {
        public OrderNotFound(long receivedAt, @NotNull String message) {
            super(receivedAt, message);
        }

        private OrderNotFound(@NotNull ChatMatch match) {
            super(match);
        }
    }
}
