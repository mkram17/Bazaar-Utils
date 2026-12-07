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
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderChatEvent;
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
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import org.jetbrains.annotations.NotNull;

@DataSource
public final class OrderFlippedDataSource extends BUListener {
    @Subscription(priority = Priority.FIRST)
    private void onOrderFlipped(@NotNull OrderChatEvent.BuyOrderFlipped event) {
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

        var resolution = OrderResolver.resolveFlip(
                key, storage, productId, flipVolume, event.totalProfit, origin, OrderFlippedDataSource.class);

        var matchedResolution = switch (resolution) {
            case OrderResolver.Resolution.AlreadyReconciled(var bySource) -> {
                Util.logMessage("%s — Flip already reconciled by %s: %s %dx"
                        .formatted(origin.describe(), bySource.getSimpleName(), productId, flipVolume));

                yield null;
            }
            case OrderResolver.Resolution.Skipped(var reason, var discarded) -> {
                switch (reason) {
                    case STALE_REQUEST_NO_FALLBACK ->
                            Util.logMessage("%s — Flip skipped (pending request target missing & no fallback): request=%s"
                                    .formatted(origin.describe(), discarded != null ? discarded.describe() : "none"));
                    case NO_CANDIDATE ->
                            Util.logMessage("%s — Flip skipped (no request & no matching buy order): %s vol=%d profitPerUnit=%.4f"
                                    .formatted(origin.describe(), productId, flipVolume, profitPerUnit));
                }

                yield null;
            }
            case OrderResolver.Resolution.Resolved<OrderResolver.FlipTarget> r -> {
                var target = r.value();
                if (r.isAmbiguous()) {
                    Util.logMessage("%s — Flip ambiguous among %d candidates, choice: %s"
                            .formatted(origin.describe(), r.candidateCount(), target.buyOrder().describe()));
                }

                switch (r.path()) {
                    case REQUEST -> Util.logMessage("%s — Flip resolved via request [%s]: %s"
                            .formatted(origin.describe(), r.request().describe(), target.buyOrder().describe()));
                    case STALE_REQUEST_FALLBACK -> Util.logMessage("%s — Flip request target stale [%s], resolved via fallback: %s"
                            .formatted(origin.describe(), r.request().describe(), target.buyOrder().describe()));
                    case FALLBACK -> Util.logMessage("%s — Flip resolved via fallback (no request): %s"
                            .formatted(origin.describe(), target.buyOrder().describe()));
                }

                yield r;
            }
        };
        if (matchedResolution == null) return;

        var matchedBuy = matchedResolution.value().buyOrder();
        var price = matchedResolution.value().sellPrice();
        var requestId = matchedResolution.requestId();

        var attribution = OrderAttribution.self(ProfileFlagsStorage.isKnownCoop(key));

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

        var result = OrderSettlement.commit(key, delta, origin);

        if (requestId != null) {
            OrderRequestAPI.reconcile(key, requestId, origin, OrderFlippedDataSource.class);
        }

        var inserted = Order.findById(result.primaryOrders(), delta.newSell().id())
                .orElse(delta.newSell());

        new UserOrderEvent.Flipped(delta.buyAfter(), inserted, key).post(BazaarUtils.EVENT_BUS);

        var fillEvent = delta.initialFillEvent(inserted, key);
        if (fillEvent != null) fillEvent.post(BazaarUtils.EVENT_BUS);
        result.postInferredEvents();

        if (result.anyChanged()) {
            new BazaarDataUpdateEvent(delta.productId(), origin).post(BazaarUtils.EVENT_BUS);
        }
    }
}
