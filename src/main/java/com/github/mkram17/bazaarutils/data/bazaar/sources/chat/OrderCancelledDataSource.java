package com.github.mkram17.bazaarutils.data.bazaar.sources.chat;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversions;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.*;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderChatEvent;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DataSource;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderRefund;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;

@DataSource
public final class OrderCancelledDataSource extends BUListener {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OrderCancelledDataSource.class);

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
            BazaarConversions.reportUnresolvedProduct(LOG, event.product);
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
                LOG.debug("Cancel already reconciled earlier by {}: {} refunded={}",
                        bySource.getSimpleName(), transaction.getPriceType(), refunded);

                yield null;
            }
            case OrderResolver.Resolution.Skipped(var reason, var discarded) -> {
                switch (reason) {
                    case STALE_REQUEST_NO_FALLBACK ->
                            LOG.warn("Cancel skipped (pending request target missing & no fallback): request={}", discarded);
                    case NO_CANDIDATE ->
                            LOG.debug("Cancel skipped (no request & no candidate — already screen-reconciled or untracked): type={} refunded={}",
                                    transaction.getPriceType(), refunded);
                }

                yield null;
            }
            case OrderResolver.Resolution.Resolved<Order> r -> {
                if (r.isAmbiguous()) {
                    LOG.warn("Cancel ambiguous among {} candidates, choice: {}", r.candidateCount(), r.value());
                }

                switch (r.path()) {
                    case REQUEST -> LOG.debug("Cancel resolved via request [{}]: {}", r.request(), r.value());
                    case STALE_REQUEST_FALLBACK -> LOG.warn("Cancel request target stale [{}], resolved via fallback: {}", r.request(), r.value());
                    case FALLBACK -> LOG.debug("Cancel resolved via fallback (no request): {}", r.value());
                }

                yield r;
            }
        };
        if (matchedResolution == null) return;

        var matched = matchedResolution.value();
        var requestId = matchedResolution.requestId();

        var delta = OrderRequest.Cancel.compose(matched, origin, refunded);

        LOG.info("Cancelled: {}", delta.after());

        var result = OrderSettlement.commit(key, delta, origin);
        OrderResolutionAudit.record(
                key,
                OrderCancelledDataSource.class,
                "Cancelled %s %s".formatted(matched.productId(), transaction.getSide()),
                matchedResolution.path().label(),
                delta.after());

        if (result.bookChanged(delta.productId()) && delta.mutation() instanceof BookMutation.Decrement<?> decrement) {
            LOG.debug("Book decrement: {} {} Δ{} @ {} (cancelled)",
                    transaction.getPriceType(),
                    matched.productId(), decrement.amount(),
                    (Describable) () -> Describable.formatPrice(matched.pricePerItem()));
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
