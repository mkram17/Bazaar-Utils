package com.github.mkram17.bazaarutils.data.bazaar.sources.chat;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataRegistry;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.*;
import com.github.mkram17.bazaarutils.data.stored.ProfileFlagsStorage;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.events.bazaar.chat.BazaarChatEvent;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.misc.NotificationType;
import com.github.mkram17.bazaarutils.utils.PlayerActionUtil;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DataSource;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;

import java.util.List;
import java.util.UUID;

@DataSource
public final class OrderFlippedDataSource extends BUListener {
    @Subscription(priority = Priority.FIRST)
    public void onOrderFlipped(BazaarChatEvent.BuyOrderFlipped event) {
        var origin = new BazaarDataOrigin.OrderFlipped(event.receivedAt);

        var key = ProfileKey.requireProfile(origin.describe());
        if (key == null) return;

        var product = ProductInfo.fromDisplayName(event.product).orElse(null);
        if (product == null) {
            Util.logMessage("%s — Flip skipped (unknown product): %s".formatted(origin.describe(), event.product));

            return;
        }

        var transaction = TransactionType.SELL_OFFER;
        var type = transaction.getPriceType();
        var oppositeType = type.opposite();

        String productId = product.getProductId();
        var storage = UserOrdersStorage.orders(key);
        int flipVolume = event.amount;
        double profitPerUnit = event.totalProfit / event.amount;

        var lookup = OrderRequestAPI.resolve(
                key,
                OrderRequest.Flip.class,
                request -> OrderResolver.matches(request, productId, flipVolume),
                origin,
                OrderFlippedDataSource.class);

        var resolved = switch (lookup) {
            case OrderRequestBuffer.Lookup.Reconciled(var ignored, var by, var source) -> {
                Util.logMessage("%s — Flip already reconciled by %s: %s %dx"
                        .formatted(origin.describe(), source.getSimpleName(), productId, flipVolume));

                yield null;
            }
            case OrderRequestBuffer.Lookup.Pending(var flipRequest) -> {
                PriceInfo requestPrice = PriceInfo.exact(flipRequest.validSellPrice().orElseThrow());

                var exact = flipRequest.resolveTarget(storage).orElse(null);
                if (exact != null) {
                    Util.logMessage("%s — Flip resolved via request [%s]: %s"
                            .formatted(origin.describe(), flipRequest.describe(), exact.describe()));

                    yield new ResolvedFlip(exact, requestPrice, flipRequest.id());
                }

                var candidates = OrderResolver.forFlipCandidates(productId, flipVolume, storage);
                var fallback = candidates.isEmpty() ? null : candidates.getFirst();
                if (fallback == null) {
                    OrderRequestAPI.discard(key, flipRequest.id());
                    Util.logMessage("%s — Flip skipped (pending request target missing & no fallback): request=%s"
                            .formatted(origin.describe(), flipRequest.describe()));

                    yield null;
                }
                if (candidates.size() > 1) {
                    Util.logMessage("%s — Flip ambiguous among %d candidates, choice: %s"
                            .formatted(origin.describe(), candidates.size(), fallback.describe()));
                }

                Util.logMessage("%s — Flip request target stale [%s], resolved via fallback: %s"
                        .formatted(origin.describe(), flipRequest.describe(), fallback.describe()));

                yield new ResolvedFlip(fallback, requestPrice, flipRequest.id());
            }
            case OrderRequestBuffer.Lookup.None() -> {
                var candidates = OrderResolver.forFlipCandidates(productId, flipVolume, storage);
                var fallback = candidates.isEmpty() ? null : candidates.getFirst();
                if (fallback == null) {
                    Util.logMessage("%s — Flip skipped (no request & no matching buy order): %s vol=%d profitPerUnit=%.4f"
                            .formatted(origin.describe(), productId, flipVolume, profitPerUnit));

                    yield null;
                }
                if (candidates.size() > 1) {
                    Util.logMessage("%s — Flip ambiguous among %d candidates, choice: %s"
                            .formatted(origin.describe(), candidates.size(), fallback.describe()));
                }

                PriceInfo sellPrice = recoverFallbackSellPrice(fallback, event.totalProfit, flipVolume);
                Util.logMessage("%s — Flip resolved via fallback (no request): %s"
                        .formatted(origin.describe(), fallback.describe()));

                yield new ResolvedFlip(fallback, sellPrice, null);
            }
        };
        if (resolution == null) return;

        var matchedBuy = resolution.targetBuy();
        var price = resolution.sellPrice();
        var requestId = resolution.requestId();

        var attribution = ProfileFlagsStorage.isKnownCoop(key)
                ? OrderAttribution.SelfInCoop.INSTANCE
                : OrderAttribution.Self.INSTANCE;

        var delta = OrderRequest.Flip.compose(
                matchedBuy, flipVolume, price, origin, BazaarDataRegistry.get(productId), storage, attribution);

        int crossed = delta.newSell().filledAmount();
        int restingVolume = delta.newSell().originalAmount() - crossed;
        double unitProfitDelta = (matchedBuy.hasKnownPrice() && !(price instanceof PriceInfo.Unknown))
                ? price.pricePerItem() - matchedBuy.pricePerItem()
                : profitPerUnit;

        PlayerActionUtil.notifyAll("%s — Flipped %s %dx: buy @ %s → sell @ %s (Δprofit/unit=%.4f)".formatted(
                origin.describe(), productId, flipVolume,
                matchedBuy.price().describe(), price.describe(), unitProfitDelta), NotificationType.ORDERDATA);

        if (!(price instanceof PriceInfo.Unknown)) {
            double pricePerUnit = price.pricePerItem();

            if (restingVolume > 0) {
                PlayerActionUtil.notifyAll("%s — Book place: %s %s Δ%d @ %.4f (flip)".formatted(
                        origin.describe(), type,
                        productId, restingVolume, pricePerUnit), NotificationType.BAZAARDATA);
            }

            if (crossed > 0) {
                PlayerActionUtil.notifyAll("%s — Book walk: %s %s Δ%d crossed ≤ %.4f (flip)".formatted(
                        origin.describe(), oppositeType,
                        productId, crossed, pricePerUnit), NotificationType.BAZAARDATA);
            }
        }

        var outcome = delta.mutation().apply(delta.productId(), origin);

        var result = FillInference.applyAndSettle(
                key, List.of(outcome), origin,
                UserOrdersStorage.StorageOp.replace(delta.buyBefore(), ignored -> delta.buyAfter())
                        .then(UserOrdersStorage.StorageOp.add(delta.newSell()))
                        .then(UserOrdersStorage.StorageOp.reindex()));

        if (requestId != null) {
            OrderRequestAPI.reconcile(key, requestId, origin, OrderFlippedDataSource.class);
        }

        var inserted = Order.findById(result.ordersOrElse(key, List.of()), delta.newSell().id())
                .orElse(delta.newSell());

        new UserOrderEvent.Flipped(delta.buyAfter(), inserted, key).post(BazaarUtils.EVENT_BUS);

        var fillEvent = delta.initialFillEvent(inserted, key);
        if (fillEvent != null) fillEvent.post(BazaarUtils.EVENT_BUS);

        if (outcome.changed() || !result.changedProducts().isEmpty()) {
            new BazaarDataUpdateEvent(delta.productId(), origin).post(BazaarUtils.EVENT_BUS);
        }
    }

    private static PriceInfo recoverFallbackSellPrice(Order fallback, double totalProfit, int flipVolume) {
        if (!fallback.hasKnownPrice()) return PriceInfo.Unknown.INSTANCE;

        // Hypixel reports Order Flipped! expected profit pre-tax against the original buy
        // order cost: flipVolume * sellPrice - originalAmount * buyPrice.
        if (fallback.isPriceExact()) {
            var recovered = PriceInfo.fromDisplayedFlipProfit(
                    totalProfit, flipVolume, fallback.pricePerItem(), fallback.originalAmount());
            if (recovered.isPresent()) return recovered.get();
        }

        double raw = (totalProfit + fallback.pricePerItem() * fallback.originalAmount()) / flipVolume;
        if (!Double.isFinite(raw) || raw <= 0.0) {
            Util.logMessage("Flip fallback sell price non-positive (%.4f) — using Unknown price for %s"
                    .formatted(raw, fallback.describe()));
            return PriceInfo.Unknown.INSTANCE;
        }

        return PriceInfo.implied(PriceInfo.truncateNum(raw), flipVolume);
    }

    private record ResolvedFlip(Order targetBuy, PriceInfo sellPrice, @Nullable UUID requestId) {}
}
