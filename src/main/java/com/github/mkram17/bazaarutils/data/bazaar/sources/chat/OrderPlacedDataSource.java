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
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderChatEvent;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DataSource;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxContext;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRate;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;

import java.util.Optional;

@DataSource
public final class OrderPlacedDataSource extends BUListener {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OrderPlacedDataSource.class);

    @Subscription(priority = Priority.FIRST)
    private void onBuyOrderCreated(@NotNull OrderChatEvent.BuyOrderCreated event) {
        applyPlacement(event.product, TransactionType.BUY_ORDER, event.totalCoins, event.amount, event.receivedAt);
    }

    @Subscription(priority = Priority.FIRST)
    private void onSellOfferCreated(@NotNull OrderChatEvent.SellOfferCreated event) {
        applyPlacement(event.product, TransactionType.SELL_OFFER, event.totalCoins, event.amount, event.receivedAt);
    }

    /**
     * Resolves price via {@link OrderRequestAPI} or chat total fallback, then builds and commits
     * a new tracked order for {@code productDisplayName} via {@link OrderRequest.Place#compose}.
     */
    private void applyPlacement(
            @NotNull String productDisplayName,
            @NotNull TransactionType transaction,
            double totalCoins,
            int volume,
            long receivedAt) {
        var origin = new BazaarDataOrigin.OrderPlaced(receivedAt);

        var key = ProfileKey.requireProfile(origin.describe());
        if (key == null) return;

        var product = ProductInfo.fromDisplayName(productDisplayName).orElse(null);
        if (product == null) {
            BazaarConversions.reportUnresolvedProduct(LOG, productDisplayName);

            return;
        }

        String productId = product.getProductId();
        var storage = UserOrdersStorage.orders(key);

        var resolution = OrderResolver.resolvePlacement(
                key,
                productId,
                transaction,
                volume,
                () -> {
                    if (transaction == TransactionType.BUY_ORDER) {
                        return Optional.of(PriceInfo.fromBuyOrderTotal(totalCoins, volume));
                    }
                    // Hypixel reports Sell Offer Setup totals post-tax, formatted HALF_EVEN to 0.1 below
                    // FOLDING_THRESHOLD (10,000 coins) and to whole coins at or above it.
                    TaxRate tax = TaxContext.effectiveTax(key);
                    var recovered = PriceInfo.fromSellOfferTotal(totalCoins, volume, tax.fraction());
                    if (recovered.isEmpty()) {
                        TaxContext.warnTaxMisconfiguration(
                                "Sell offer price recovery failed (totalCoins=%s, amount=%d, tax=%s)."
                                        .formatted(Describable.formatPrice(totalCoins), volume, tax.format()));
                    }
                    return recovered;
                },
                origin,
                OrderPlacedDataSource.class);

        var resolved = switch (resolution) {
            case OrderResolver.Resolution.AlreadyReconciled(var bySource) -> {
                LOG.debug("Place already reconciled earlier by {}: {} {} {}x",
                        bySource.getSimpleName(), productId, transaction.getSide(), volume);

                yield null;
            }
            case OrderResolver.Resolution.Skipped<?> ignored -> {
                LOG.warn("Placement skipped (no request & sell price recovery failed): {} vol={} totalCoins={}",
                        productId, volume, Describable.formatPrice(totalCoins));

                yield null;
            }
            case OrderResolver.Resolution.Resolved<PriceInfo> r -> {
                if (r.request() != null) {
                    LOG.debug("Placement resolved via request [{}]: price={}", r.request(), r.value());
                } else {
                    LOG.debug("Placement resolved via fallback (no request): price={}", r.value());
                }

                yield r;
            }
        };
        if (resolved == null) return;

        var price = resolved.value();
        var requestId = resolved.requestId();

        var attribution = OrderAttribution.self(ProfileFlagsStorage.isKnownCoop(key));

        var delta = OrderRequest.Place.compose(
                productId, transaction, price, volume, origin,
                BazaarDataRegistry.get(productId), storage, attribution);
        var order = delta.order();

        var type = transaction.getPriceType();
        var oppositeType = type.opposite();
        double pricePerUnit = price.pricePerItem();
        int crossed = order.filledAmount();
        int restingVolume = volume - crossed;

        LOG.info("Placed: {}", order);

        if (restingVolume > 0) {
            LOG.debug("Book place: {} {} Δ{} @ {}{}",
                    type, productId, restingVolume,
                    (Describable) () -> Describable.formatPrice(pricePerUnit), price.isExact() ? "" : "~");
        }

        if (crossed > 0) {
            LOG.debug("Book walk: {} {} Δ{} crossed ≤ {}",
                    oppositeType, productId, crossed,
                    (Describable) () -> Describable.formatPrice(pricePerUnit));
        }

        var result = OrderSettlement.commit(key, delta, origin);
        OrderResolutionAudit.record(
                key,
                OrderPlacedDataSource.class,
                "Placed %s %s %dx".formatted(productId, transaction.getSide(), volume),
                requestId != null ? "request(" + requestId.toString().substring(0, 8) + ")" : "fallback",
                order);

        if (requestId != null) {
            OrderRequestAPI.reconcile(key, requestId, origin, OrderPlacedDataSource.class);
        }

        var placed = Order.findById(result.primaryOrders(), order.id()).orElse(order);

        new UserOrderEvent.Placed(placed, key).post(BazaarUtils.EVENT_BUS);

        var fillEvent = delta.initialFillEvent(placed, key);
        if (fillEvent != null) fillEvent.post(BazaarUtils.EVENT_BUS);
        result.postInferredEvents();

        if (result.anyChanged()) {
            new BazaarDataUpdateEvent(delta.productId(), origin).post(BazaarUtils.EVENT_BUS);
        }
    }
}
