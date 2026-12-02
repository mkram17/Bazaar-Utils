package com.github.mkram17.bazaarutils.data.bazaar.sources.chat;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataRegistry;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversions;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.*;
import com.github.mkram17.bazaarutils.data.stored.ProfileFlagsStorage;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.events.bazaar.chat.BazaarChatEvent;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DataSource;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;

import java.util.List;
import java.util.UUID;

@DataSource
public final class OrderFlippedDataSource extends BUListener {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OrderFlippedDataSource.class);

    @Subscription(priority = Priority.FIRST)
    public void onOrderFlipped(BazaarChatEvent.BuyOrderFlipped event) {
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

        var lookup = OrderRequestAPI.resolve(
                key,
                OrderRequest.Flip.class,
                request -> OrderResolver.matches(request, productId, flipVolume),
                origin,
                OrderFlippedDataSource.class);

        ResolvedFlip resolution = switch (lookup) {
            case OrderRequestBuffer.Lookup.Reconciled(var ignored, var by, var source) -> {
                LOG.debug("Flip already reconciled earlier by {}: {} {}x",
                        source.getSimpleName(), productId, flipVolume);

                yield null;
            }
            case OrderRequestBuffer.Lookup.Pending(var flipRequest) -> {
                PriceInfo requestPrice = PriceInfo.exact(flipRequest.validSellPrice().orElseThrow());

                var exact = flipRequest.resolveTarget(storage).orElse(null);
                if (exact != null) {
                    LOG.debug("Flip resolved via request [{}]: {}", flipRequest, exact);

                    yield new ResolvedFlip(exact, requestPrice, flipRequest.id(), "request");
                }

                var candidates = OrderResolver.forFlipCandidates(productId, flipVolume, storage);
                var fallback = candidates.isEmpty() ? null : candidates.getFirst();
                if (fallback == null) {
                    OrderRequestAPI.discard(key, flipRequest.id());
                    LOG.warn("Flip skipped (pending request target missing & no fallback): request={}", flipRequest);

                    yield null;
                }
                if (candidates.size() > 1) {
                    LOG.warn("Flip ambiguous among {} candidates, choice: {}", candidates.size(), fallback);
                }

                LOG.warn("Flip request target stale [{}], resolved via fallback: {}", flipRequest, fallback);

                yield new ResolvedFlip(fallback, requestPrice, flipRequest.id(), "stale-request-fallback");
            }
            case OrderRequestBuffer.Lookup.None() -> {
                var candidates = OrderResolver.forFlipCandidates(productId, flipVolume, storage);
                var fallback = candidates.isEmpty() ? null : candidates.getFirst();
                if (fallback == null) {
                    LOG.debug("Flip skipped (no request & no matching buy order): {} vol={} profitPerUnit={}",
                            productId, flipVolume,
                            (Describable) () -> Describable.formatPrice(profitPerUnit));

                    yield null;
                }
                if (candidates.size() > 1) {
                    LOG.warn("Flip ambiguous among {} candidates, choice: {}", candidates.size(), fallback);
                }

                PriceInfo sellPrice = recoverFallbackSellPrice(fallback, event.totalProfit, flipVolume);
                LOG.debug("Flip resolved via fallback (no request): {}", fallback);

                yield new ResolvedFlip(fallback, sellPrice, null, "fallback");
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

        LOG.info("Flipped {} {}x: buy @ {} → sell @ {} (Δprofit/unit={})",
                productId, flipVolume,
                matchedBuy.price(), price, (Describable) () -> Describable.formatPrice(unitProfitDelta));
        OrderResolutionAudit.recordFlip(
                key,
                OrderFlippedDataSource.class,
                "Flipped %s %dx".formatted(productId, flipVolume),
                resolution.path(),
                delta.buyAfter(),
                delta.newSell());

        if (!(price instanceof PriceInfo.Unknown)) {
            double pricePerUnit = price.pricePerItem();

            if (restingVolume > 0) {
                LOG.debug("Book place: {} {} Δ{} @ {} (flip)",
                        type, productId, restingVolume,
                        (Describable) () -> Describable.formatPrice(pricePerUnit));
            }

            if (crossed > 0) {
                LOG.debug("Book walk: {} {} Δ{} crossed ≤ {} (flip)",
                        oppositeType, productId, crossed,
                        (Describable) () -> Describable.formatPrice(pricePerUnit));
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
            LOG.warn("Flip fallback sell price non-positive ({}) — using Unknown price for {}", raw, fallback);
            return PriceInfo.Unknown.INSTANCE;
        }

        return PriceInfo.implied(PriceInfo.truncateNum(raw), flipVolume);
    }

    private record ResolvedFlip(Order targetBuy, PriceInfo sellPrice, @Nullable UUID requestId, String path) {}
}