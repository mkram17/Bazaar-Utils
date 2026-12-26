package com.github.mkram17.bazaarutils.data.bazaar.sources.chat;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.*;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.BUListener;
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
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderRefund;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;

@DataSource
public final class OrderCancelledDataSource extends BUListener {
    @Subscription(priority = Priority.FIRST)
    private void onBuyOrderCancelled(@NotNull OrderChatEvent.BuyOrderCancelled event) {
        var origin = new BazaarDataOrigin.OrderCancelled(event.receivedAt);

        applyCancel(null, TransactionType.BUY_ORDER, new OrderRefund.Coins(event.refundedCoins), origin);
    }

    @Subscription(priority = Priority.FIRST)
    private void onSellOfferCancelled(@NotNull OrderChatEvent.SellOfferCancelled event) {
        var origin = new BazaarDataOrigin.OrderCancelled(event.receivedAt);

        var product = ProductInfo.fromDisplayName(event.product).orElse(null);
        if (product == null) {
            Util.logMessage("%s — Cancel skipped (unknown product): %s".formatted(origin.describe(), event.product));
            return;
        }

        applyCancel(product.getProductId(), TransactionType.SELL_OFFER, new OrderRefund.Items(event.amount), origin);
    }

    /**
     * Resolves the cancelled order via {@link OrderResolver#resolveTarget} with fallback to
     * {@link OrderMatcher#matchCancel}, and evicts it.
     *
     * @param productId the resolved product ID, or {@code null} for a buy cancellation, which
     *                  reports only the coins refunded
     * @param refunded  typed refund reported by the message: {@link OrderRefund.Coins} for a buy
     *                  order, {@link OrderRefund.Items} for a sell offer
     */
    private void applyCancel(
            @Nullable String productId,
            @NotNull TransactionType transaction,
            @NotNull OrderRefund refunded,
            @NotNull BazaarDataOrigin.OrderCancelled origin) {
        var key = ProfileKey.requireProfile(origin.describe());
        if (key == null) return;

        var storage = UserOrdersStorage.orders(key);

        var resolution = OrderResolver.resolveTarget(
                key,
                storage,
                OrderRequest.Cancel.class,
                request -> request.matches(productId, transaction, refunded),
                () -> OrderMatcher.matchCancel(storage, productId, transaction, refunded),
                origin,
                OrderCancelledDataSource.class);

        var matchedResolution = switch (resolution) {
            case OrderResolver.Resolution.AlreadyReconciled(var bySource) -> {
                Util.logMessage("%s — Cancel already reconciled by %s: %s (%s)"
                        .formatted(origin.describe(), bySource.getSimpleName(), transaction.getPriceType(), refunded.describe()));

                yield null;
            }
            case OrderResolver.Resolution.Skipped(var reason, var discarded) -> {
                switch (reason) {
                    case STALE_REQUEST_NO_FALLBACK ->
                            Util.logMessage("%s — Cancel skipped (pending request target missing & no fallback): request=%s"
                                    .formatted(origin.describe(), discarded != null ? discarded.describe() : "none"));
                    case NO_CANDIDATE ->
                            Util.logMessage("%s — Cancel skipped (no request & no candidate — already screen-reconciled or untracked): type=%s refunded=%s"
                                    .formatted(origin.describe(), transaction.getPriceType(), refunded.describe()));
                }

                yield null;
            }
            case OrderResolver.Resolution.Resolved<Order> r -> {
                if (r.isAmbiguous()) {
                    Util.logMessage("%s — Cancel ambiguous among %d candidates, choice: %s".formatted(
                            origin.describe(), r.candidateCount(), r.value().describe()));
                }

                switch (r.path()) {
                    case REQUEST -> Util.logMessage("%s — Cancel resolved via request [%s]: %s"
                            .formatted(origin.describe(), r.request().describe(), r.value().describe()));
                    case STALE_REQUEST_FALLBACK -> Util.logMessage("%s — Cancel request target stale [%s], resolved via fallback: %s"
                            .formatted(origin.describe(), r.request().describe(), r.value().describe()));
                    case FALLBACK -> Util.logMessage("%s — Cancel resolved via fallback (no request): %s"
                            .formatted(origin.describe(), r.value().describe()));
                }

                yield r;
            }
        };
        if (matchedResolution == null) return;

        var matched = matchedResolution.value();
        var requestId = matchedResolution.requestId();

        var delta = OrderRequest.Cancel.compose(matched, origin, refunded);

        PlayerActionUtil.notifyAll("%s — Cancelled: %s".formatted(origin.describe(), delta.after().describe()), NotificationType.ORDERDATA);

        var result = OrderSettlement.commit(key, delta, origin);

        if (result.bookChanged(delta.productId()) && delta.mutation() instanceof BookMutation.Decrement<?> decrement) {
            PlayerActionUtil.notifyAll("%s — Book decrement: %s %s Δ%d @ %.4f (cancelled)".formatted(
                    origin.describe(),
                    transaction.getPriceType(),
                    matched.productId(), decrement.amount(), matched.pricePerItem()), NotificationType.BAZAARDATA);
        }

        if (requestId != null) {
            OrderRequestAPI.reconcile(key, requestId, origin, OrderCancelledDataSource.class);
        }

        delta.events(key).forEach(e -> e.post(BazaarUtils.EVENT_BUS));
        result.postInferredEvents();

        if (result.anyChanged()) {
            new BazaarDataUpdateEvent(delta.productId(), origin).post(BazaarUtils.EVENT_BUS);
        }
    }
}
