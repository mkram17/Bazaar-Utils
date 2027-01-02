package com.github.mkram17.bazaarutils.data.bazaar.sources.chat;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataQuery;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataSource;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversions;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderResolutionAudit;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderResolver;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderSettlement;
import com.github.mkram17.bazaarutils.data.stored.ProfileFlagsStorage;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderChatEvent;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;

import org.jspecify.annotations.NullMarked;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;

@NullMarked
@BazaarDataSource.Source
public final class OrderFlippedDataSource implements BazaarDataSource {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OrderFlippedDataSource.class);

    @Subscription(priority = Priority.FIRST)
    private void onOrderFlipped(OrderChatEvent.BuyOrderFlipped event) {
        var origin = new BazaarDataOrigin.OrderFlipped(event.receivedAt);

        var key = ProfileKey.requireProfile(origin.describe());
        if (key == null) return;

        var product = ProductInfo.fromDisplayName(event.product).orElse(null);
        if (product == null) {
            BazaarConversions.reportUnresolvedProduct(LOG, event.product);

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
                LOG.debug("Flip already reconciled earlier by {}: {} {}x",
                        bySource.getSimpleName(), productId, flipVolume);

                yield null;
            }
            case OrderResolver.Resolution.Skipped(var reason, var discarded) -> {
                switch (reason) {
                    case STALE_REQUEST_NO_FALLBACK ->
                            LOG.warn("Flip skipped (pending request target missing & no fallback): request={}", discarded);
                    case NO_CANDIDATE ->
                            LOG.debug("Flip skipped (no request & no matching buy order): {} vol={} profitPerUnit={}",
                                    productId, flipVolume,
                                    Describable.price(profitPerUnit));
                }

                yield null;
            }
            case OrderResolver.Resolution.Resolved<OrderResolver.FlipTarget> r -> {
                var target = r.value();
                if (r.isAmbiguous()) {
                    LOG.warn("Flip ambiguous among {} candidates, choice: {}", r.candidateCount(), target.buyOrder());
                }

                switch (r.path()) {
                    case REQUEST -> LOG.debug("Flip resolved via request [{}]: {}", r.request(), target.buyOrder());
                    case STALE_REQUEST_FALLBACK -> LOG.warn("Flip request target stale [{}], resolved via fallback: {}", r.request(), target.buyOrder());
                    case FALLBACK -> LOG.debug("Flip resolved via fallback (no request): {}", target.buyOrder());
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
                matchedBuy, flipVolume, price, origin, BazaarDataQuery.product(productId).orElse(null), storage, attribution);

        int crossed = delta.newSell().filledAmount();
        int restingVolume = delta.newSell().originalAmount() - crossed;
        double unitProfitDelta = (matchedBuy.hasKnownPrice() && !(price instanceof PriceInfo.Unknown))
                ? price.pricePerItem() - matchedBuy.pricePerItem()
                : profitPerUnit;

        LOG.debug("Flipped {} {}x: buy @ {} → sell @ {} (Δprofit/unit={})",
                productId, flipVolume,
                matchedBuy.price(), price, Describable.price(unitProfitDelta));

        if (!(price instanceof PriceInfo.Unknown)) {
            double pricePerUnit = price.pricePerItem();

            if (restingVolume > 0) {
                LOG.debug("Book place: {} {} Δ{} @ {} (flip)",
                        type, productId, restingVolume,
                        Describable.price(pricePerUnit));
            }

            if (crossed > 0) {
                LOG.debug("Book walk: {} {} Δ{} crossed ≤ {} (flip)",
                        oppositeType, productId, crossed,
                        Describable.price(pricePerUnit));
            }
        }

        var result = OrderSettlement.commit(key, delta, origin);
        OrderResolutionAudit.recordFlip(
                key,
                OrderFlippedDataSource.class,
                "Flipped %dx".formatted(flipVolume),
                matchedResolution.path().label(),
                delta.buyAfter(),
                delta.newSell());

        if (requestId != null) {
            OrderRequestAPI.reconcile(key, requestId, origin, OrderFlippedDataSource.class);
        }

        var inserted = Order.findById(result.primaryOrders(), delta.newSell().id())
                .orElse(delta.newSell());

        new UserOrderEvent.Flipped(delta.buyAfter(), inserted, key).post(BazaarUtils.EVENT_BUS);

        var fillEvent = delta.initialFillEvent(inserted, key);
        if (fillEvent != null) {
            fillEvent.post(BazaarUtils.EVENT_BUS);
        }

        result.postInferredEvents();

        if (result.anyChanged()) {
            BazaarDataUpdateEvent.ofBook(delta.productId(), origin).post(BazaarUtils.EVENT_BUS);
        }
    }
}
