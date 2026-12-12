package com.github.mkram17.bazaarutils.events.bazaar.chat;

import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.RegexSwitch;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.dumps.ErrorReport;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.api.events.chat.ChatReceivedEvent;

import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.github.mkram17.bazaarutils.BazaarUtils.EVENT_BUS;

/**
 * Matches incoming Hypixel Bazaar chat messages against anchored patterns and posts the
 * corresponding {@link BazaarChatEvent} subtype.
 *
 * <p>Owns pattern matching and raw value extraction only. Handler methods extract the
 * literal captured groups — display names, coin totals, item counts — and post the event
 * with no further interpretation. Product ID resolution, tax arithmetic, price derivation,
 * and order matching are deferred to the consuming data sources.
 *
 * <p>All Hypixel Bazaar chat notifications begin with {@code "[Bazaar] "}; messages
 * without that prefix (including public, party, guild, and direct-message chat) are
 * fast-rejected before any regex runs, and all patterns are anchored on {@code ^\[Bazaar\] }.
 */
@Module
public final class BazaarChatHandler extends BUListener {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(BazaarChatHandler.class);

    private static final String BAZAAR_PREFIX = "[Bazaar] ";

    private static final Pattern BUY_ORDER_CREATED = Pattern.compile("^\\[Bazaar\\] Buy Order Setup! (?<amount>[\\d,]+)x (?<item>.+?) for (?<price>[\\d,.]+) coins");
    private static final Pattern SELL_OFFER_CREATED = Pattern.compile("^\\[Bazaar\\] Sell Offer Setup! (?<amount>[\\d,]+)x (?<item>.+?) for (?<price>[\\d,.]+) coins");
    private static final Pattern BUY_ORDER_CANCELLED = Pattern.compile("^\\[Bazaar\\] Cancelled! Refunded (?<coins>[\\d,.]+) coins from cancelling Buy Order");
    private static final Pattern SELL_OFFER_CANCELLED = Pattern.compile("^\\[Bazaar\\] Cancelled! Refunded (?<amount>[\\d,]+)x (?<item>.+?) from cancelling Sell Offer");
    private static final Pattern BUY_ORDER_FILLED = Pattern.compile("^\\[Bazaar\\] Your Buy Order for (?<amount>[\\d,]+)x (?<item>.+?) was filled");
    private static final Pattern SELL_OFFER_FILLED = Pattern.compile("^\\[Bazaar\\] Your Sell Offer for (?<amount>[\\d,]+)x (?<item>.+?) was filled");
    private static final Pattern BUY_ORDER_CLAIMED = Pattern.compile("^\\[Bazaar\\] Claimed (?<amount>[\\d,]+)x (?<item>.+?) worth (?<coins>[\\d,.]+) coins bought for (?<price>[\\d,.]+) each");
    private static final Pattern SELL_OFFER_CLAIMED = Pattern.compile("^\\[Bazaar\\] Claimed (?<coins>[\\d,.]+) coins from selling (?<amount>[\\d,]+)x (?<item>.+?) at (?<price>[\\d,.]+) each");
    private static final Pattern INSTANT_BUY = Pattern.compile("^\\[Bazaar\\] Bought (?<amount>[\\d,]+)x (?<item>.+?) for (?<price>[\\d,.]+) coins");
    private static final Pattern INSTANT_SELL = Pattern.compile("^\\[Bazaar\\] Sold (?<amount>[\\d,]+)x (?<item>.+?) for (?<coins>[\\d,.]+) coins");
    private static final Pattern BUY_ORDER_FLIPPED = Pattern.compile("^\\[Bazaar\\] Order Flipped! (?<amount>[\\d,]+)x (?<item>.+?) for (?<profit>-?[\\d,.]+) coins of total expected profit");
    private static final Pattern FLIP_PRICE_TOO_LOW = Pattern.compile("^\\[Bazaar\\] This price of (?<price>[\\d,.]+)/unit is lower than the old price of (?<oldPrice>[\\d,.]+)/unit!");
    private static final Pattern FLIP_OVERBIDDING = Pattern.compile("^\\[Bazaar\\] You are overbidding too much!$");
    private static final Pattern FLIP_ALLOWED_UNIT_PRICE = Pattern.compile("^\\[Bazaar\\] Allowed unit price: (?<price>[\\d,.]+) coins\\.?$");
    private static final Pattern FLIP_INVALID_PRICE = Pattern.compile("^\\[Bazaar\\] Couldn't parse that price!$");
    private static final Pattern PLACEMENT_PRICE_NOT_COMPETITIVE = Pattern.compile("^\\[Bazaar\\] Your price isn't competitive enough with the best order/offer's price\\.?$");
    private static final Pattern PLACEMENT_OVERBIDDING = Pattern.compile("^\\[Bazaar\\] Your price is way over the best order/offer's price\\.?$");
    private static final Pattern PLACEMENT_INVALID_PRICE = Pattern.compile("^\\[Bazaar\\] This price doesn't work\\.?$");
    private static final Pattern PLACEMENT_NOT_ENOUGH_COINS = Pattern.compile("^\\[Bazaar\\] You cannot afford this quantity at this price!$");
    private static final Pattern PLACEMENT_MAX_ORDERS_REACHED = Pattern.compile("^\\[Bazaar\\] You reached your maximum of \\d+ Bazaar orders!$");
    private static final Pattern NOT_ENOUGH_SPACE_TO_CLAIM = Pattern.compile("^\\[Bazaar\\] You don't have the space required to claim that!$");
    private static final Pattern SACKS_FULL_TO_CLAIM = Pattern.compile("^\\[Bazaar\\] Your Sacks are full!$");
    private static final Pattern UNCLAIMED_GOODS_ON_CANCEL = Pattern.compile("^\\[Bazaar\\] You have goods to claim on this order!$");
    private static final Pattern DAILY_LIMIT_REACHED = Pattern.compile("^\\[Bazaar\\] You reached the daily limit (?:in items value that you may sell on the bazaar|of coins you may create orders for on the Bazaar)!$");
    private static final Pattern ORDER_NOT_FOUND = Pattern.compile("^\\[Bazaar\\] Couldn't find that order!$");

    private static final RegexSwitch.Switch DISPATCH = RegexSwitch.when()
            .on(BUY_ORDER_FLIPPED, BazaarChatHandler::handleBuyOrderFlip)
            .on(BUY_ORDER_CREATED, BazaarChatHandler::handleBuyOrderCreated)
            .on(SELL_OFFER_CREATED, BazaarChatHandler::handleSellOfferCreated)
            .on(BUY_ORDER_CANCELLED, BazaarChatHandler::handleBuyOrderCancelled)
            .on(SELL_OFFER_CANCELLED, BazaarChatHandler::handleSellOfferCancelled)
            .on(BUY_ORDER_FILLED, BazaarChatHandler::handleFilledBuyOrder)
            .on(SELL_OFFER_FILLED, BazaarChatHandler::handleFilledSellOffer)
            .on(BUY_ORDER_CLAIMED, BazaarChatHandler::handleBuyOrderClaim)
            .on(SELL_OFFER_CLAIMED, BazaarChatHandler::handleSellOfferClaim)
            .on(INSTANT_BUY, BazaarChatHandler::handleInstantBuyAction)
            .on(INSTANT_SELL, BazaarChatHandler::handleInstantSellAction)
            .on(FLIP_PRICE_TOO_LOW, BazaarChatHandler::handleFlipPriceTooLow)
            .on(FLIP_OVERBIDDING, simpleError("ERROR_FLIP_OVERBIDDING", BazaarChatEvent.Error.FlipOverbidding::new))
            .on(FLIP_ALLOWED_UNIT_PRICE, BazaarChatHandler::handleFlipAllowedUnitPrice)
            .on(FLIP_INVALID_PRICE, simpleError("ERROR_FLIP_INVALID_PRICE", BazaarChatEvent.Error.FlipInvalidPrice::new))
            .on(PLACEMENT_PRICE_NOT_COMPETITIVE, simpleError("ERROR_PRICE_NOT_COMPETITIVE", BazaarChatEvent.Error.PlacementPriceNotCompetitive::new))
            .on(PLACEMENT_OVERBIDDING, simpleError("ERROR_PLACEMENT_OVERBIDDING", BazaarChatEvent.Error.PlacementOverbidding::new))
            .on(PLACEMENT_INVALID_PRICE, simpleError("ERROR_PLACEMENT_INVALID_PRICE", BazaarChatEvent.Error.PlacementInvalidPrice::new))
            .on(PLACEMENT_NOT_ENOUGH_COINS, simpleError("ERROR_PLACEMENT_NOT_ENOUGH_COINS", BazaarChatEvent.Error.PlacementNotEnoughCoins::new))
            .on(PLACEMENT_MAX_ORDERS_REACHED, simpleError("ERROR_PLACEMENT_MAX_ORDERS_REACHED", BazaarChatEvent.Error.PlacementMaxOrdersReached::new))
            .on(NOT_ENOUGH_SPACE_TO_CLAIM, simpleError("ERROR_NOT_ENOUGH_SPACE_TO_CLAIM", BazaarChatEvent.Error.NotEnoughSpaceToClaim::new))
            .on(SACKS_FULL_TO_CLAIM, simpleError("ERROR_SACKS_FULL_TO_CLAIM", BazaarChatEvent.Error.SacksFullToClaim::new))
            .on(UNCLAIMED_GOODS_ON_CANCEL, simpleError("ERROR_UNCLAIMED_GOODS_ON_CANCEL", BazaarChatEvent.Error.UnclaimedGoodsOnCancel::new))
            .on(DAILY_LIMIT_REACHED, simpleError("ERROR_DAILY_LIMIT_REACHED", BazaarChatEvent.Error.DailyLimitReached::new))
            .on(ORDER_NOT_FOUND, simpleError("ERROR_ORDER_NOT_FOUND", BazaarChatEvent.Error.OrderNotFound::new));

    @Subscription(priority = Priority.HIGHEST)
    @OnlyOnSkyBlock
    public void onChat(ChatReceivedEvent.Pre event) {
        String message = Util.stripFormatCodes(event.getComponent().getString());
        if (!message.startsWith(BAZAAR_PREFIX)) return;

        if (isErrorMessage(message)) {
            LOG.debug("Chat message filtered (contains 'Error'): {}", message);

            post(new BazaarChatEvent.Error.Generic(now(), message));

            return;
        }

        try {
            DISPATCH.against(message);
        } catch (NumberFormatException exception) {
            PlayerChat.error(
                    LOG,
                    "bazaar-chat-parse",
                    "Failed to parse numeric values in Bazaar chat message",
                    exception,
                    ErrorReport.create().field("chat", message));
        }
    }

    private static void handleBuyOrderCreated(Matcher matcher) {
        LOG.debug("BUY_ORDER_CREATED — item={} price={} amount={}", matcher.group("item"), matcher.group("price"), matcher.group("amount"));

        post(new BazaarChatEvent.BuyOrderCreated(now(), itemName(matcher.group("item")), coins(matcher.group("price")), amount(matcher.group("amount"))));
    }

    private static void handleSellOfferCreated(Matcher matcher) {
        LOG.debug("SELL_OFFER_CREATED — item={} price={} amount={}", matcher.group("item"), matcher.group("price"), matcher.group("amount"));

        post(new BazaarChatEvent.SellOfferCreated(now(), itemName(matcher.group("item")), coins(matcher.group("price")), amount(matcher.group("amount"))));
    }

    private static void handleBuyOrderCancelled(Matcher matcher) {
        LOG.debug("BUY_ORDER_CANCELLED — coins={}", matcher.group("coins"));

        post(new BazaarChatEvent.BuyOrderCancelled(now(), coins(matcher.group("coins"))));
    }

    private static void handleSellOfferCancelled(Matcher matcher) {
        LOG.debug("SELL_OFFER_CANCELLED — item={} amount={}", matcher.group("item"), matcher.group("amount"));

        post(new BazaarChatEvent.SellOfferCancelled(now(), itemName(matcher.group("item")), amount(matcher.group("amount"))));
    }

    private static void handleFilledBuyOrder(Matcher matcher) {
        LOG.debug("BUY_ORDER_FILLED — item={} amount={}", matcher.group("item"), matcher.group("amount"));

        post(new BazaarChatEvent.BuyOrderFilled(now(), itemName(matcher.group("item")), amount(matcher.group("amount"))));
    }

    private static void handleFilledSellOffer(Matcher matcher) {
        LOG.debug("SELL_OFFER_FILLED — item={} amount={}", matcher.group("item"), matcher.group("amount"));

        post(new BazaarChatEvent.SellOfferFilled(now(), itemName(matcher.group("item")), amount(matcher.group("amount"))));
    }

    private static void handleBuyOrderClaim(Matcher matcher) {
        LOG.debug("BUY_ORDER_CLAIMED — item={} price={} amount={} coins={}", matcher.group("item"), matcher.group("price"), matcher.group("amount"), matcher.group("coins"));

        post(new BazaarChatEvent.BuyOrderClaimed(now(), itemName(matcher.group("item")), amount(matcher.group("amount")), coins(matcher.group("coins")), coins(matcher.group("price"))));
    }

    private static void handleSellOfferClaim(Matcher matcher) {
        LOG.debug("SELL_OFFER_CLAIMED — item={} price={} amount={} coins={}", matcher.group("item"), matcher.group("price"), matcher.group("amount"), matcher.group("coins"));

        post(new BazaarChatEvent.SellOfferClaimed(now(), itemName(matcher.group("item")), amount(matcher.group("amount")), coins(matcher.group("coins")), coins(matcher.group("price"))));
    }

    private static void handleInstantBuyAction(Matcher matcher) {
        LOG.debug("INSTANT_BUY — item={} price={} amount={}", matcher.group("item"), matcher.group("price"), matcher.group("amount"));

        post(new BazaarChatEvent.InstantBuy(now(), itemName(matcher.group("item")), coins(matcher.group("price")), amount(matcher.group("amount"))));
    }

    private static void handleInstantSellAction(Matcher matcher) {
        LOG.debug("INSTANT_SELL — item={} amount={} coins={}", matcher.group("item"), matcher.group("amount"), matcher.group("coins"));

        post(new BazaarChatEvent.InstantSell(now(), itemName(matcher.group("item")), coins(matcher.group("coins")), amount(matcher.group("amount"))));
    }

    private static void handleBuyOrderFlip(Matcher matcher) {
        LOG.debug("ORDER_FLIPPED — item={} profit={} amount={}", matcher.group("item"), matcher.group("profit"), matcher.group("amount"));

        post(new BazaarChatEvent.BuyOrderFlipped(now(), itemName(matcher.group("item")), amount(matcher.group("amount")), coins(matcher.group("profit"))));
    }

    private static void handleFlipPriceTooLow(Matcher matcher) {
        LOG.debug("ERROR_FLIP_PRICE_TOO_LOW — price={} oldPrice={}", matcher.group("price"), matcher.group("oldPrice"));

        post(new BazaarChatEvent.Error.FlipPriceTooLow(now(), matcher.group(0), coins(matcher.group("price")), coins(matcher.group("oldPrice"))));
    }

    private static void handleFlipAllowedUnitPrice(Matcher matcher) {
        LOG.debug("ERROR_FLIP_ALLOWED_UNIT_PRICE — price={}", matcher.group("price"));

        post(new BazaarChatEvent.Error.FlipAllowedUnitPrice(now(), matcher.group(0), coins(matcher.group("price"))));
    }

    private static Consumer<Matcher> simpleError(String tag, BiFunction<Long, String, BazaarChatEvent.Error> factory) {
        return matcher -> {
            LOG.debug("{} — {}", tag, matcher.group(0));

            post(factory.apply(now(), matcher.group(0)));
        };
    }

    private static boolean isErrorMessage(String message) {
        return message.contains("Error");
    }

    private static void post(BazaarChatEvent event) {
        event.post(EVENT_BUS);
    }

    private static long now() {
        return System.currentTimeMillis();
    }

    private static String itemName(String s) {
        return s.trim();
    }

    private static int amount(String s) {
        return Integer.parseInt(s.replace(",", "").trim());
    }

    private static double coins(String s) {
        return Double.parseDouble(s.replace(",", "").trim());
    }
}
