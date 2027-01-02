package com.github.mkram17.bazaarutils.data.bazaar.sources.chat;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataSource;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversions;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderMatcher;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderResolutionAudit;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderResolver;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderSettlement;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderChatEvent;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderProgress;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;

import org.jspecify.annotations.NullMarked;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;

import java.util.List;

@NullMarked
@BazaarDataSource.Source
public final class OrderClaimedDataSource implements BazaarDataSource {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OrderClaimedDataSource.class);

    @Subscription(priority = Priority.FIRST)
    private void onBuyOrderClaimed(OrderChatEvent.BuyOrderClaimed event) {
        applyClaim(event.product, TransactionType.BUY_ORDER, event.pricePerUnit, event.amount, event.receivedAt);
    }

    @Subscription(priority = Priority.FIRST)
    private void onSellOfferClaimed(OrderChatEvent.SellOfferClaimed event) {
        applyClaim(event.product, TransactionType.SELL_OFFER, event.pricePerUnit, event.amount, event.receivedAt);
    }

    private void applyClaim(String productDisplayName, TransactionType transaction, double pricePerUnit, int volume, long receivedAt) {
        var origin = new BazaarDataOrigin.OrderClaimed(receivedAt);

        var key = ProfileKey.requireProfile(origin.describe());
        if (key == null) return;

        var product = ProductInfo.fromDisplayName(productDisplayName).orElse(null);
        if (product == null) {
            BazaarConversions.reportUnresolvedProduct(LOG, productDisplayName);

            return;
        }

        String productId = product.getProductId();
        var storage = UserOrdersStorage.orders(key);
        var price = PriceInfo.displayed(pricePerUnit);

        var resolution = OrderResolver.resolveTarget(
                key,
                storage,
                OrderRequest.Claim.class,
                request -> request.matches(productId, transaction, price, volume),
                () -> OrderMatcher.matchClaim(storage, productId, transaction, price, volume),
                origin,
                OrderClaimedDataSource.class);

        var matchedResolution = switch (resolution) {
            case OrderResolver.Resolution.AlreadyReconciled(var bySource) -> {
                LOG.debug("Claim already reconciled earlier by {}: {} {} {}x",
                        bySource.getSimpleName(), productId, transaction.getSide(), volume);

                yield null;
            }
            case OrderResolver.Resolution.Skipped(var reason, var discarded) -> {
                switch (reason) {
                    case STALE_REQUEST_NO_FALLBACK ->
                            LOG.warn("Claim skipped (pending request target missing & no fallback): request={}", discarded);
                    case NO_CANDIDATE ->
                            LOG.debug("Claim skipped (no request & no candidate — already screen-reconciled or untracked): product={} type={} price={} volume={}",
                                    productId, transaction.getPriceType(),
                                    Describable.price(pricePerUnit), volume);
                }

                yield null;
            }
            case OrderResolver.Resolution.Resolved<Order> r -> {
                if (r.isAmbiguous()) {
                    LOG.warn("Claim ambiguous among {} candidates, choice: {}", r.candidateCount(), r.value());
                }

                switch (r.path()) {
                    case REQUEST -> LOG.debug("Claim resolved via request [{}]: {}", r.request(), r.value());
                    case STALE_REQUEST_FALLBACK -> LOG.warn("Claim request target stale [{}], resolved via fallback: {}", r.request(), r.value());
                    case FALLBACK -> LOG.debug("Claim resolved via fallback (no request): {}", r.value());
                }

                yield r;
            }
        };
        if (matchedResolution == null) return;

        var matched = matchedResolution.value();
        var requestId = matchedResolution.requestId();

        OrderProgress.ClaimDrain drain = matchedResolution.request() instanceof OrderRequest.Claim claim && !claim.covers(matched)
                ? OrderProgress.ClaimDrain.PARTIAL
                : OrderProgress.ClaimDrain.FULL;
        var delta = OrderRequest.Claim.compose(matched, volume, drain, origin);
        int fillGap = delta.after().filledAmount() - matched.filledAmount();

        if (fillGap > 0) {
            LOG.debug("Claim Δ+{} (unclaimed={}, inferred fillGap=+{}): {}",
                    volume, matched.unclaimedFilled(), fillGap, matched);
        } else {
            LOG.debug("Claim Δ+{} (unclaimed={}): {}",
                    volume, matched.unclaimedFilled(), matched);
        }
        var result = OrderSettlement.commit(key, delta, origin);
        OrderResolutionAudit.record(
                key,
                OrderClaimedDataSource.class,
                "Claimed +%dx".formatted(volume),
                matchedResolution.path().label(),
                delta.after());
        List<Order> committed = result.primaryOrders();

        if (requestId != null) {
            OrderRequestAPI.reconcile(key, requestId, origin, OrderClaimedDataSource.class);
        }

        var resolved = Order.findById(committed, delta.before().id()).orElse(delta.after());
        delta.events(resolved, key).forEach(event -> event.post(BazaarUtils.EVENT_BUS));
        result.postInferredEvents();

        if (result.anyChanged()) {
            BazaarDataUpdateEvent.ofBook(delta.productId(), origin).post(BazaarUtils.EVENT_BUS);
        }
    }
}
