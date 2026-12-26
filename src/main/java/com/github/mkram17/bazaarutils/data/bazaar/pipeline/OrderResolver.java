package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Logger-free outbox and fallback coordinator for chat order resolution. Bridges
 * {@link OrderRequestAPI} outbox lookups with {@link OrderMatcher} storage fallbacks
 * and {@link PriceInfo} inversion without owning logging or storage commit boundaries.
 */
public final class OrderResolver {
    private OrderResolver() {}

    /** Outcome of resolving a chat observation against the outbox and storage fallbacks. */
    public sealed interface Resolution<T>
            permits Resolution.AlreadyReconciled, Resolution.Resolved, Resolution.Skipped {

        enum Path {
            REQUEST("request"),
            STALE_REQUEST_FALLBACK("stale-request-fallback"),
            FALLBACK("fallback");

            private final String label;

            Path(@NotNull String label) {
                this.label = label;
            }

            public @NotNull String label() {
                return label;
            }
        }

        enum SkipReason {
            STALE_REQUEST_NO_FALLBACK,
            NO_CANDIDATE
        }

        record AlreadyReconciled<T>(@NotNull Class<?> bySource) implements Resolution<T> {}

        record Resolved<T>(
                @NotNull T value,
                @Nullable UUID requestId,
                @NotNull Path path,
                @Nullable OrderRequest<?> request,
                int candidateCount
        ) implements Resolution<T> {
            public boolean isAmbiguous() {
                return candidateCount > 1;
            }
        }

        record Skipped<T>(
                @NotNull SkipReason reason,
                @Nullable OrderRequest<?> discardedRequest
        ) implements Resolution<T> {}
    }

    /** Resolved buy-order target paired with the sell price for a flipped offer. */
    public record FlipTarget(@NotNull Order buyOrder, @NotNull PriceInfo sellPrice) {}

    /**
     * Resolves a targeted order event (claim or cancel) through the outbox first, falling
     * back to {@code fallback} when no pending request matches or its snapshot target is stale.
     */
    public static <R extends OrderRequest.Targeted<?>> @NotNull Resolution<Order> resolveTarget(
            @NotNull ProfileKey key,
            @NotNull List<Order> storage,
            @NotNull Class<R> requestType,
            @NotNull Predicate<R> requestMatch,
            @NotNull Supplier<Optional<OrderMatcher.Match>> fallback,
            @NotNull BazaarDataOrigin.UserPositionEvent origin,
            @NotNull Class<?> source) {
        var lookup = OrderRequestAPI.resolve(key, requestType, requestMatch, origin, source);

        return switch (lookup) {
            case OrderRequestBuffer.Lookup.Reconciled(var ignored, var by, var bySource) ->
                    new Resolution.AlreadyReconciled<>(bySource);
            case OrderRequestBuffer.Lookup.Pending(var request) -> {
                var exact = request.resolveTarget(storage).orElse(null);
                if (exact != null) {
                    yield new Resolution.Resolved<>(exact, request.id(), Resolution.Path.REQUEST, request, 1);
                }

                var matchOpt = fallback.get();
                if (matchOpt.isEmpty()) {
                    OrderRequestAPI.discard(key, request.id());
                    yield new Resolution.Skipped<>(Resolution.SkipReason.STALE_REQUEST_NO_FALLBACK, request);
                }

                var match = matchOpt.get();
                yield new Resolution.Resolved<>(
                        match.order(), request.id(), Resolution.Path.STALE_REQUEST_FALLBACK, request, match.candidateCount());
            }
            case OrderRequestBuffer.Lookup.None() -> {
                var matchOpt = fallback.get();
                if (matchOpt.isEmpty()) {
                    yield new Resolution.Skipped<>(Resolution.SkipReason.NO_CANDIDATE, null);
                }

                var match = matchOpt.get();
                yield new Resolution.Resolved<>(
                        match.order(), null, Resolution.Path.FALLBACK, null, match.candidateCount());
            }
        };
    }

    /**
     * Resolves a flip event's target buy order and resulting sell price through the outbox,
     * falling back to {@link OrderMatcher#matchFlip} and {@link PriceInfo#fromFlipProfit}.
     */
    public static @NotNull Resolution<FlipTarget> resolveFlip(
            @NotNull ProfileKey key,
            @NotNull List<Order> storage,
            @NotNull String productId,
            int flipVolume,
            double totalProfit,
            @NotNull BazaarDataOrigin.UserPositionEvent origin,
            @NotNull Class<?> source) {
        var lookup = OrderRequestAPI.resolve(
                key,
                OrderRequest.Flip.class,
                request -> request.matches(productId, flipVolume),
                origin,
                source);

        return switch (lookup) {
            case OrderRequestBuffer.Lookup.Reconciled(var ignored, var by, var bySource) ->
                    new Resolution.AlreadyReconciled<>(bySource);
            case OrderRequestBuffer.Lookup.Pending(var flipRequest) -> {
                PriceInfo requestPrice = PriceInfo.exact(flipRequest.validSellPrice().orElseThrow());
                var exact = flipRequest.resolveTarget(storage).orElse(null);
                if (exact != null) {
                    yield new Resolution.Resolved<>(
                            new FlipTarget(exact, requestPrice), flipRequest.id(), Resolution.Path.REQUEST, flipRequest, 1);
                }

                var matchOpt = OrderMatcher.matchFlip(storage, productId, flipVolume);
                if (matchOpt.isEmpty()) {
                    OrderRequestAPI.discard(key, flipRequest.id());
                    yield new Resolution.Skipped<>(Resolution.SkipReason.STALE_REQUEST_NO_FALLBACK, flipRequest);
                }

                var match = matchOpt.get();
                yield new Resolution.Resolved<>(
                        new FlipTarget(match.order(), requestPrice),
                        flipRequest.id(),
                        Resolution.Path.STALE_REQUEST_FALLBACK,
                        flipRequest,
                        match.candidateCount());
            }
            case OrderRequestBuffer.Lookup.None() -> {
                var matchOpt = OrderMatcher.matchFlip(storage, productId, flipVolume);
                if (matchOpt.isEmpty()) {
                    yield new Resolution.Skipped<>(Resolution.SkipReason.NO_CANDIDATE, null);
                }

                var match = matchOpt.get();
                PriceInfo sellPrice = PriceInfo.fromFlipProfit(
                        match.order().price(), match.order().originalAmount(), totalProfit, flipVolume);

                yield new Resolution.Resolved<>(
                        new FlipTarget(match.order(), sellPrice), null, Resolution.Path.FALLBACK, null, match.candidateCount());
            }
        };
    }

    /**
     * Resolves a new order placement's unit price through the outbox, falling back to
     * {@code fallbackPrice} when no pending placement request matches.
     */
    public static @NotNull Resolution<PriceInfo> resolvePlacement(
            @NotNull ProfileKey key,
            @NotNull String productId,
            @NotNull TransactionType transaction,
            int volume,
            @NotNull Supplier<Optional<PriceInfo>> fallbackPrice,
            @NotNull BazaarDataOrigin.UserPositionEvent origin,
            @NotNull Class<?> source) {
        var lookup = OrderRequestAPI.resolve(
                key,
                OrderRequest.Place.class,
                request -> request.matches(productId, transaction, volume),
                origin,
                source);

        return switch (lookup) {
            case OrderRequestBuffer.Lookup.Reconciled(var ignored, var by, var bySource) ->
                    new Resolution.AlreadyReconciled<>(bySource);
            case OrderRequestBuffer.Lookup.Pending(var placeRequest) -> {
                PriceInfo requestPrice = placeRequest.orderInfo().orElseThrow().price();
                yield new Resolution.Resolved<>(requestPrice, placeRequest.id(), Resolution.Path.REQUEST, placeRequest, 1);
            }
            case OrderRequestBuffer.Lookup.None() -> {
                var priceOpt = fallbackPrice.get();
                if (priceOpt.isEmpty()) {
                    yield new Resolution.Skipped<>(Resolution.SkipReason.NO_CANDIDATE, null);
                }

                yield new Resolution.Resolved<>(priceOpt.get(), null, Resolution.Path.FALLBACK, null, 1);
            }
        };
    }
}
