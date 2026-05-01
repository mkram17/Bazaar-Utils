package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.HandledOrderAPI;
import com.github.mkram17.bazaarutils.data.TransactionAPI;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.bazaar.chat.BazaarChatEvent;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderQuantity;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderRefund;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.google.common.base.Preconditions;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.Predicate;

/**
 * Matches a Bazaar chat event's ({@link BazaarChatEvent}) approximate description of an order back
 * to one specific tracked {@link Order}, and picks the best available {@link PriceInfo} to record
 * for a newly placed or flipped one.
 *
 * <p>Fill, claim, and cancel resolution share one shape: {@code for*Candidates} narrows storage to
 * every order the event could describe, {@code select*Target} breaks any tie that remains.
 *
 * <p>Cancellation, claim, and flip resolution all check the screen-selection hint from
 * {@link HandledOrderAPI} first (re-looked up in {@code storage} so stale click snapshots cannot
 * be used) and only then fall back to matching on what the chat event reports. Those fallbacks
 * absorb two kinds of imprecision: unit counts the Orders screen shows k/M/B-truncated, carried
 * via {@link OrderQuantity} bounds, and prices derived from rounded displayed totals, tolerated
 * through {@link PriceInfo}. Fill resolution checks no hint at all: {@link #forFillCandidates}
 * returns every same-size candidate for {@link #selectFillTarget} to disambiguate.
 */
public final class OrderResolver {
    private OrderResolver() {}

    // ── Placement ───────────────────────────────────────────────────────────────

    /**
     * Atomically consumes {@link TransactionAPI}'s pending confirmation and returns its
     * exact price if (and only if) it matches {@code productId}, {@code transaction.getSide()},
     * and {@code volume}. Stale or mismatched pending confirmations are discarded and logged.
     */
    public static @NotNull Optional<PriceInfo.Exact> consumeMatchingPlacement(
            @NotNull String productId,
            @NotNull TransactionType transaction,
            int volume) {
        var pendingOpt = TransactionAPI.consume();
        if (pendingOpt.isEmpty()) return Optional.empty();

        var info = pendingOpt.get();
        if (info.getProductId().equals(productId)
                && info.side() == transaction.getSide()
                && info.getVolume() == volume) {
            return Optional.of(PriceInfo.exact(info.getPricePerItem()));
        }

        Util.logMessage("Discarded mismatched TransactionAPI confirmation — expected=%s %s %dx, pending=%s %s %dx"
                .formatted(productId, transaction.getSide(), volume, info.getProductId(), info.side(), info.getVolume()));

        return Optional.empty();
    }

    /**
     * Returns the {@link PriceInfo} a new placement should be recorded at: the exact price
     * {@link TransactionAPI} captured if it matches {@code productId}/{@code transaction}/{@code volume},
     * or {@link PriceInfo#implied(double, int)} over {@code chatPrice} otherwise.
     */
    public static @NotNull PriceInfo resolveForPlacement(
            @NotNull String productId,
            @NotNull TransactionType transaction,
            int volume,
            double chatPrice) {
        return consumeMatchingPlacement(productId, transaction, volume)
                .map(exact -> (PriceInfo) exact)
                .orElseGet(() -> PriceInfo.implied(chatPrice, volume));
    }

    // ── Fill ────────────────────────────────────────────────────────────────────

    /** Matches on original volume — the only attribute fill resolution is given besides product and side. */
    private static @NotNull Predicate<Order> filledOrder(int volume) {
        return order -> order.originalAmount() == volume;
    }

    /**
     * Returns every open order on this product and side whose original volume equals
     * {@code volume}. Fill resolution has no price to match on, so several same-size orders can
     * qualify; pass the result to {@link #selectFillTarget} to pick one.
     */
    public static @NotNull List<Order> forFillCandidates(@NotNull String productId, @NotNull TransactionType transaction, int volume, @NotNull List<Order> storage) {
        return storage.stream()
                .filter(Order::isOpen)
                .filter(Order.forProduct(productId, transaction.getSide()))
                .filter(filledOrder(volume))
                .toList();
    }

    /**
     * Picks the candidate the market would fill first, per {@link Order#byFillPriority} for
     * {@code transaction}'s price type.
     *
     * @throws NoSuchElementException if {@code candidates} is empty
     */
    public static @NotNull Order selectFillTarget(@NotNull List<Order> candidates, @NotNull TransactionType transaction) throws NoSuchElementException {
        return candidates.stream()
                .min(Order.byFillPriority(transaction.getPriceType()))
                .orElseThrow();
    }

    // ── Claim ───────────────────────────────────────────────────────────────────

    /**
     * Locates the order a claim advances. The screen-selection hint wins when its live
     * storage entry is actionable on this product and side. Otherwise every actionable order
     * there whose price matches {@code price} per {@link Order#forPrice(PriceInfo)} and whose
     * remaining claim capacity can cover {@code volume} is a candidate.
     */
    public static @NotNull List<Order> forClaimCandidates(
            @NotNull String productId,
            @NotNull TransactionType transaction,
            @NotNull PriceInfo price,
            int volume,
            @NotNull List<Order> storage) {
        var clicked = HandledOrderAPI.getForClaim()
                .flatMap(order -> UserOrdersStorage.findById(storage, order.id()))
                .filter(Order::isActionable)
                .filter(Order.forProduct(productId, transaction.getSide()));

        return clicked.map(List::of).orElseGet(() -> storage.stream()
                .filter(Order::isActionable)
                .filter(Order.forProduct(productId, transaction.getSide()))
                .filter(Order.forPrice(price))
                .filter(unclaimedCapacityAtLeast(volume))
                .toList());
    }

    private static @NotNull Predicate<Order> unclaimedCapacityAtLeast(int volume) {
        return order -> OrderQuantity.exact(order.originalAmount())
                .minus(order.claimed())
                .maxAmount() >= volume;
    }

    /**
     * Picks the best claim candidate when multiple match: closest {@code unclaimedFilled} to
     * {@code volume}, then closest {@code pricePerItem} to {@code price}, then oldest
     * {@code placedAt}.
     */
    public static @NotNull Order selectClaimTarget(@NotNull List<Order> candidates, @NotNull PriceInfo price, int volume) {
        return candidates.stream()
                .min(Comparator
                        .comparingInt((Order order) -> Math.abs(order.unclaimedFilled() - volume))
                        .thenComparingDouble(order -> Math.abs(order.pricePerItem() - price.pricePerItem()))
                        .thenComparingLong(Order::placedAt))
                .orElseThrow();
    }

    // ── Cancel ──────────────────────────────────────────────────────────────────

    /**
     * Unsigned distance between what cancelling {@code order} would refund and {@code refunded}, in
     * the refund's own unit — empty when the refund unit does not match {@code order}'s side or
     * a buy order's price is unknown.
     */
    private static @NotNull OptionalDouble refundError(@NotNull Order order, @NotNull OrderRefund refunded) {
        return switch (refunded) {
            case OrderRefund.Coins(double coins) when order.isBuyOrder() && order.hasKnownPrice() ->
                    OptionalDouble.of(Math.abs(order.unfilledAmount() * order.pricePerItem() - coins));
            case OrderRefund.Items(int items) when !order.isBuyOrder() ->
                    OptionalDouble.of(Math.abs(order.unfilledAmount() - items));
            default -> OptionalDouble.empty();
        };
    }

    private static boolean matchesRefund(@NotNull Order order, @NotNull OrderRefund refunded) {
        OrderQuantity unfilled = order.unfilled();
        int extra = order.fill().unconfirmedDelta();
        int minItems = Math.max(0, unfilled.minAmount() - extra);
        int maxItems = Math.min(order.originalAmount(), unfilled.maxAmount() + extra);

        return switch (refunded) {
            case OrderRefund.Coins(double coins) when order.isBuyOrder() && order.hasKnownPrice() -> {
                double minCoins = PriceInfo.hypixelDisplay(minItems * order.price().minPrice());
                double maxCoins = PriceInfo.hypixelDisplay(maxItems * order.price().maxPrice());
                yield coins >= minCoins && coins <= maxCoins;
            }
            case OrderRefund.Items(int items) when !order.isBuyOrder() ->
                    items >= minItems && items <= maxItems;
            default -> false;
        };
    }

    /** Matches an order whose expected refund interval covers {@code refunded}. */
    private static @NotNull Predicate<Order> refunds(@NotNull OrderRefund refunded) {
        return order -> matchesRefund(order, refunded);
    }

    /** Every order on {@code side}, narrowed to {@code productId} when the message names one. */
    private static @NotNull Predicate<Order> cancelScope(@Nullable String productId, @NotNull TransactionType.Side side) {
        if (productId == null) return order -> order.side() == side;

        return Order.forProduct(productId, side);
    }

    /**
     * Returns every order a cancellation could describe — the cancel counterpart of
     * {@link #forFillCandidates} and {@link #forClaimCandidates}, with {@link #selectCancelTarget}
     * breaking any tie. The screen-selection hint wins when its live storage entry is a
     * cancellable order in scope. Otherwise every cancellable order in scope whose expected
     * refund is within {@link #refundTolerance} of {@code refunded} is a candidate, and none may
     * qualify.
     *
     * @param productId the product the message names, or {@code null} when it names none: a buy
     *                  cancellation reports only coins, so every cancellable buy order is in scope
     * @param refunded  what the message reports refunded: {@link OrderRefund.Coins} for a buy order,
     *                  {@link OrderRefund.Items} for a sell offer
     */
    public static @NotNull List<Order> forCancelCandidates(
            @Nullable String productId,
            @NotNull TransactionType transaction,
            @NotNull OrderRefund refunded,
            @NotNull List<Order> storage) {
        Preconditions.checkArgument(refunded.matchesSide(transaction.getSide()),
                "Refund unit %s does not match transaction side %s", refunded.describe(), transaction.getSide());

        var inScope = cancelScope(productId, transaction.getSide());

        var clicked = HandledOrderAPI.getForOptions()
                .flatMap(order -> UserOrdersStorage.findById(storage, order.id()))
                .filter(Order::isCancellable)
                .filter(inScope);

        return clicked.map(List::of).orElseGet(() -> storage.stream()
                .filter(Order::isCancellable)
                .filter(inScope)
                .filter(refunds(refunded))
                .toList());
    }

    /**
     * Picks the candidate whose expected refund lies closest to {@code refunded}, oldest
     * {@code placedAt} on a tie — the tiebreak {@link #forCancelCandidates} leaves to it when
     * evidence alone leaves more than one.
     */
    public static @NotNull Order selectCancelTarget(@NotNull List<Order> candidates, @NotNull OrderRefund refunded) {
        return candidates.stream()
                .min(Comparator
                        .comparingDouble((Order order) -> refundError(order, refunded).orElse(Double.POSITIVE_INFINITY))
                        .thenComparingLong(Order::placedAt))
                .orElseThrow();
    }

    // ── Flip ────────────────────────────────────────────────────────────────────

    /**
     * Returns the {@link PriceInfo} a flip's resulting sell offer should be recorded at.
     *
     * <p>Prefers whatever {@link TransactionAPI} captured from the flip price sign when its
     * {@code matchedBuy} matches {@code matchedBuy.id()}, falling back to
     * {@link PriceInfo#implied(double, int)} over {@code chatPrice} otherwise.
     */
    public static @NotNull PriceInfo resolveForFlip(@NotNull Order matchedBuy, int volume, double chatPrice) {
        var pendingOpt = TransactionAPI.consumeFlip();
        if (pendingOpt.isPresent()) {
            var parsed = pendingOpt.get();
            if (parsed.matchedBuy().id().equals(matchedBuy.id())) {
                return PriceInfo.exact(parsed.sellPrice());
            }

            Util.logMessage("Discarded mismatched TransactionAPI pending flip — expected=%s, pending=%s"
                    .formatted(matchedBuy.id(), parsed.matchedBuy().id()));
        }

        return PriceInfo.implied(chatPrice, volume);
    }

    /**
     * Matches an order whose unclaimed fill is enough to cover {@code volume}, incorporating any
     * fill/claim interval slack and unconfirmed estimated fill delta.
     */
    private static @NotNull Predicate<Order> coversUnclaimedFill(int volume) {
        return order -> order.unclaimed().maxAmount() + order.fill().unconfirmedDelta() >= volume;
    }

    /**
     * Locates the buy order a flip claims and replaces. The screen-selection hint wins when its
     * live storage entry is a flippable buy order on {@code productId}. Otherwise, among flippable
     * buy orders there whose unclaimed fill covers {@code flipVolume}, picks the closest match on
     * {@code |unclaimedFilled - flipVolume|}, oldest {@code placedAt} on a tie.
     */
    public static @NotNull Optional<Order> forFlip(@NotNull String productId, int flipVolume, @NotNull List<Order> storage) {
        return HandledOrderAPI.getForOptions()
                .flatMap(order -> UserOrdersStorage.findById(storage, order.id()))
                .filter(Order::isFlippable)
                .filter(Order.forProduct(productId, TransactionType.Side.BUY))
                .or(() -> storage.stream()
                        .filter(Order::isFlippable)
                        .filter(Order.forProduct(productId, TransactionType.Side.BUY))
                        .filter(coversUnclaimedFill(flipVolume))
                        .min(Comparator
                                .comparingInt((Order order) -> Math.abs(order.unclaimedFilled() - flipVolume))
                                .thenComparingLong(Order::placedAt)));
    }
}
