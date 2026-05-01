package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.UnitCount;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderRefund;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.google.common.base.Preconditions;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Pure, stateless storage matching for Bazaar orders across fill, claim, cancel, and flip
 * observations. Absorbs Orders-screen k/M/B unit truncation via {@link UnitCount} bounds
 * and rounded displayed prices via {@link PriceInfo}.
 */
public final class OrderMatcher {
    private OrderMatcher() {}

    /** Matched order paired with the total qualifying candidate count for ambiguity reporting. */
    public record Match(@NotNull Order order, int candidateCount) {
        public boolean isAmbiguous() {
            return candidateCount > 1;
        }
    }

    /**
     * Matches an open order on {@code productId}, {@code transaction.getSide()}, and compatible
     * {@code attribution} whose original volume equals {@code volume}, picking the market's
     * highest fill-priority candidate.
     */
    public static @NotNull Optional<Match> matchFill(
            @NotNull List<Order> storage,
            @NotNull String productId,
            @NotNull TransactionType transaction,
            int volume,
            @NotNull OrderAttribution attribution) {
        var candidates = storage.stream()
                .filter(Order::isOpen)
                .filter(Order.forProduct(productId, transaction.getSide()))
                .filter(order -> order.originalAmount() == volume)
                .filter(order -> order.attribution().compatibleWith(attribution))
                .toList();
        if (candidates.isEmpty()) return Optional.empty();

        var target = candidates.stream()
                .min(Order.byFillPriority(transaction.getPriceType()))
                .orElseThrow();

        return Optional.of(new Match(target, candidates.size()));
    }

    /**
     * Matches an actionable order on {@code productId} and {@code transaction.getSide()} whose price
     * matches {@code price} and remaining claim capacity covers {@code volume}, picking the closest
     * unclaimed fill, then closest price, then oldest {@code placedAt}.
     */
    public static @NotNull Optional<Match> matchClaim(
            @NotNull List<Order> storage,
            @NotNull String productId,
            @NotNull TransactionType transaction,
            @NotNull PriceInfo price,
            int volume) {
        var candidates = storage.stream()
                .filter(Order::isActionable)
                .filter(Order.forProduct(productId, transaction.getSide()))
                .filter(Order.forPrice(price))
                .filter(order -> hasUnclaimedCapacity(order, volume))
                .toList();
        if (candidates.isEmpty()) return Optional.empty();

        var target = candidates.stream()
                .min(Comparator
                        .comparingInt((Order order) -> Math.abs(order.unclaimedFilled() - volume))
                        .thenComparingDouble(order -> Math.abs(order.pricePerItem() - price.pricePerItem()))
                        .thenComparingLong(Order::placedAt))
                .orElseThrow();

        return Optional.of(new Match(target, candidates.size()));
    }

    /**
     * Matches a cancellable order in scope whose expected refund interval covers {@code refunded},
     * picking the closest expected refund, then oldest {@code placedAt}.
     */
    public static @NotNull Optional<Match> matchCancel(
            @NotNull List<Order> storage,
            @Nullable String productId,
            @NotNull TransactionType transaction,
            @NotNull OrderRefund refunded) {
        Preconditions.checkArgument(refunded.matchesSide(transaction.getSide()),
                "Refund unit %s does not match transaction side %s", refunded.describe(), transaction.getSide());

        var candidates = storage.stream()
                .filter(Order::isCancellable)
                .filter(order -> matchesCancelRefund(order, productId, transaction.getSide(), refunded))
                .toList();
        if (candidates.isEmpty()) return Optional.empty();

        var target = candidates.stream()
                .min(Comparator
                        .comparingDouble((Order order) -> refundError(order, refunded).orElse(Double.POSITIVE_INFINITY))
                        .thenComparingLong(Order::placedAt))
                .orElseThrow();

        return Optional.of(new Match(target, candidates.size()));
    }

    /**
     * Matches a flippable buy order on {@code productId} whose unclaimed fill covers
     * {@code flipVolume}, picking the closest {@code |unclaimedFilled - flipVolume|}, then
     * oldest {@code placedAt}.
     */
    public static @NotNull Optional<Match> matchFlip(
            @NotNull List<Order> storage,
            @NotNull String productId,
            int flipVolume) {
        var candidates = storage.stream()
                .filter(Order::isFlippable)
                .filter(Order.forProduct(productId, TransactionType.Side.BUY))
                .filter(order -> coversUnclaimedFill(order, flipVolume))
                .toList();
        if (candidates.isEmpty()) return Optional.empty();

        var target = candidates.stream()
                .min(Comparator
                        .comparingInt((Order order) -> Math.abs(order.unclaimedFilled() - flipVolume))
                        .thenComparingLong(Order::placedAt))
                .orElseThrow();

        return Optional.of(new Match(target, candidates.size()));
    }

    // ── Shared matching predicates ──────────────────────────────────────────────

    static boolean hasUnclaimedCapacity(@NotNull Order order, int volume) {
        return UnitCount.exact(order.originalAmount())
                .minus(order.progress().claimed())
                .max() >= volume;
    }

    static boolean matchesCancelRefund(
            @NotNull Order order,
            @Nullable String productId,
            @NotNull TransactionType.Side side,
            @NotNull OrderRefund refunded) {
        boolean inScope = productId == null
                ? order.side() == side
                : Order.forProduct(productId, side).test(order);
        if (!inScope) return false;

        UnitCount unfilled = order.unfilled();
        int extra = order.progress().unconfirmedDelta();
        int minItems = Math.max(0, unfilled.min() - extra);
        int maxItems = Math.min(order.originalAmount(), unfilled.max() + extra);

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

    static boolean coversUnclaimedFill(@NotNull Order order, int volume) {
        return order.progress().confirmedUnclaimed().spanWith(order.progress().predictedUnclaimed()).max() >= volume;
    }

    private static @NotNull OptionalDouble refundError(@NotNull Order order, @NotNull OrderRefund refunded) {
        return switch (refunded) {
            case OrderRefund.Coins(double coins) when order.isBuyOrder() && order.hasKnownPrice() ->
                    OptionalDouble.of(Math.abs(order.unfilledAmount() * order.pricePerItem() - coins));
            case OrderRefund.Items(int items) when !order.isBuyOrder() ->
                    OptionalDouble.of(Math.abs(order.unfilledAmount() - items));
            default -> OptionalDouble.empty();
        };
    }
}
