package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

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
 * Pure, stateless matching and fallback candidate resolution for Bazaar orders and
 * {@link OrderRequest}s.
 *
 * <p>Provides request predicates ({@code matches(...)}) for matching chat or screen
 * observations against pending/reconciled {@link OrderRequest}s, plus fallback storage
 * resolution ({@code for*Candidates} / {@code select*Target} / {@code forFlip}) when
 * no matching request is present.
 *
 * <p>Fallback matchers absorb two kinds of imprecision: unit counts the Orders screen shows
 * k/M/B-truncated, carried via {@link OrderQuantity} bounds, and prices derived from
 * rounded displayed totals, tolerated through {@link PriceInfo}.
 */
public final class OrderResolver {
    private OrderResolver() {}

    // ── Request matchers ────────────────────────────────────────────────────────

    /** Matches a {@link OrderRequest.Place} against product, side, and volume. */
    public static boolean matches(
            @NotNull OrderRequest.Place request,
            @NotNull String productId,
            @NotNull TransactionType transaction,
            int volume) {
        var info = request.orderInfo().orElse(null);
        if (info == null) return false;

        return info.productId().equals(productId)
                && info.side() == transaction.getSide()
                && info.volume() == volume;
    }

    /** Matches a {@link OrderRequest.Flip} against product and flipped volume (within truncation & estimate bounds). */
    public static boolean matches(
            @NotNull OrderRequest.Flip request,
            @NotNull String productId,
            int flipVolume) {
        if (request.expectsRejection()) return false;

        var targetBuy = request.target();
        return request.productId().equals(productId)
                && targetBuy.unclaimed().contains(flipVolume, targetBuy.fill().unconfirmedDelta());
    }

    /** Matches a {@link OrderRequest.Claim} against product, side, price, and claimed volume capacity. */
    public static boolean matches(
            @NotNull OrderRequest.Claim request,
            @NotNull String productId,
            @NotNull TransactionType transaction,
            @NotNull PriceInfo price,
            int volume) {
        if (request.expectsRejection()) return false;

        var target = request.target();

        return target.productId().equals(productId)
                && target.side() == transaction.getSide()
                && Order.forPrice(price).test(target)
                && unclaimedCapacityAtLeast(volume).test(target);
    }

    /** Matches a {@link OrderRequest.Cancel} against optional product, side, and refunded amount. */
    public static boolean matches(
            @NotNull OrderRequest.Cancel request,
            @Nullable String productId,
            @NotNull TransactionType transaction,
            @NotNull OrderRefund refunded) {
        if (request.expectsRejection()) return false;

        var target = request.target();

        return cancelScope(productId, transaction.getSide()).test(target) && refunds(refunded).test(target);
    }

    // ── Fill ────────────────────────────────────────────────────────────────────

    /** Matches on original volume — the only attribute fill resolution is given besides product and side. */
    private static Predicate<Order> filledOrder(int volume) {
        return order -> order.originalAmount() == volume;
    }

    /**
     * Returns every open order on this product and side whose original volume equals
     * {@code volume}. Fill resolution has no price to match on, so several same-size orders can
     * qualify; pass the result to {@link #selectFillTarget} to pick one.
     */
    public static List<Order> forFillCandidates(
            @NotNull String productId,
            @NotNull TransactionType transaction,
            int volume,
            @NotNull List<Order> storage) {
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
    public static Order selectFillTarget(@NotNull List<Order> candidates, @NotNull TransactionType transaction) throws NoSuchElementException {
        return candidates.stream()
                .min(Order.byFillPriority(transaction.getPriceType()))
                .orElseThrow();
    }

    // ── Claim ───────────────────────────────────────────────────────────────────

    /**
     * Locates every actionable order on {@code productId} and {@code transaction.getSide()}
     * whose price matches {@code price} per {@link Order#forPrice(PriceInfo)} and whose
     * remaining claim capacity can cover {@code volume}.
     */
    public static List<Order> forClaimCandidates(
            @NotNull String productId,
            @NotNull TransactionType transaction,
            @NotNull PriceInfo price,
            int volume,
            @NotNull List<Order> storage) {
        return storage.stream()
                .filter(Order::isActionable)
                .filter(Order.forProduct(productId, transaction.getSide()))
                .filter(Order.forPrice(price))
                .filter(unclaimedCapacityAtLeast(volume))
                .toList();
    }

    private static Predicate<Order> unclaimedCapacityAtLeast(int volume) {
        return order -> OrderQuantity.exact(order.originalAmount())
                .minus(order.claimed())
                .maxAmount() >= volume;
    }

    /**
     * Picks the best claim candidate when multiple match: closest {@code unclaimedFilled} to
     * {@code volume}, then closest {@code pricePerItem} to {@code price}, then oldest
     * {@code placedAt}.
     */
    public static Order selectClaimTarget(@NotNull List<Order> candidates, @NotNull PriceInfo price, int volume) {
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
    private static OptionalDouble refundError(Order order, OrderRefund refunded) {
        return switch (refunded) {
            case OrderRefund.Coins(double coins) when order.isBuyOrder() && order.hasKnownPrice() ->
                    OptionalDouble.of(Math.abs(order.unfilledAmount() * order.pricePerItem() - coins));
            case OrderRefund.Items(int items) when !order.isBuyOrder() ->
                    OptionalDouble.of(Math.abs(order.unfilledAmount() - items));
            default -> OptionalDouble.empty();
        };
    }

    private static boolean matchesRefund(Order order, OrderRefund refunded) {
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
    private static Predicate<Order> refunds(OrderRefund refunded) {
        return order -> matchesRefund(order, refunded);
    }

    /** Every order on {@code side}, narrowed to {@code productId} when the message names one. */
    private static Predicate<Order> cancelScope(@Nullable String productId, @NotNull TransactionType.Side side) {
        if (productId == null) return order -> order.side() == side;

        return Order.forProduct(productId, side);
    }

    /**
     * Returns every cancellable order in scope whose expected refund is within
     * {@link #refundTolerance} of {@code refunded}.
     *
     * @param productId the product the message names, or {@code null} when it names none: a buy
     *                  cancellation reports only coins, so every cancellable buy order is in scope
     * @param refunded  what the message reports refunded: {@link OrderRefund.Coins} for a buy order,
     *                  {@link OrderRefund.Items} for a sell offer
     */
    public static List<Order> forCancelCandidates(
            @Nullable String productId,
            @NotNull TransactionType transaction,
            @NotNull OrderRefund refunded,
            @NotNull List<Order> storage) {
        Preconditions.checkArgument(refunded.matchesSide(transaction.getSide()),
                "Refund unit %s does not match transaction side %s", refunded.describe(), transaction.getSide());

        var inScope = cancelScope(productId, transaction.getSide());

        return storage.stream()
                .filter(Order::isCancellable)
                .filter(inScope)
                .filter(refunds(refunded))
                .toList();
    }

    /**
     * Picks the candidate whose expected refund lies closest to {@code refunded}, oldest
     * {@code placedAt} on a tie — the tiebreak {@link #forCancelCandidates} leaves to it when
     * evidence alone leaves more than one.
     */
    public static Order selectCancelTarget(@NotNull List<Order> candidates, @NotNull OrderRefund refunded) {
        return candidates.stream()
                .min(Comparator
                        .comparingDouble((Order order) -> refundError(order, refunded).orElse(Double.POSITIVE_INFINITY))
                        .thenComparingLong(Order::placedAt))
                .orElseThrow();
    }

    // ── Flip ────────────────────────────────────────────────────────────────────

    /**
     * Matches an order whose unclaimed fill is enough to cover {@code volume}, incorporating any
     * fill/claim interval slack and unconfirmed estimated fill delta.
     */
    private static Predicate<Order> coversUnclaimedFill(int volume) {
        return order -> order.unclaimed().maxAmount() + order.fill().unconfirmedDelta() >= volume;
    }

    /**
     * Locates the flippable buy order on {@code productId} whose unclaimed fill covers
     * {@code flipVolume}, picking the closest match on {@code |unclaimedFilled - flipVolume|},
     * oldest {@code placedAt} on a tie.
     */
    public static List<Order> forFlipCandidates(@NotNull String productId, int flipVolume, @NotNull List<Order> storage) {
        return storage.stream()
                .filter(Order::isFlippable)
                .filter(Order.forProduct(productId, TransactionType.Side.BUY))
                .filter(coversUnclaimedFill(flipVolume))
                .sorted(Comparator
                        .comparingInt((Order order) -> Math.abs(order.unclaimedFilled() - flipVolume))
                        .thenComparingLong(Order::placedAt))
                .toList();
    }

    public static Optional<Order> forFlip(@NotNull String productId, int flipVolume, @NotNull List<Order> storage) {
        return forFlipCandidates(productId, flipVolume, storage).stream().findFirst();
    }
}
