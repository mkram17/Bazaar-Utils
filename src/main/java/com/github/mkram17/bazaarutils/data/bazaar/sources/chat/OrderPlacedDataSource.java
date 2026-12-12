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
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.PlayerActionUtil;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DataSource;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxContext;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRate;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;

import java.util.List;
import java.util.UUID;

@DataSource
public final class OrderPlacedDataSource extends BUListener {
    @Subscription(priority = Priority.FIRST)
    public void onBuyOrderCreated(BazaarChatEvent.BuyOrderCreated event) {
        applyPlacement(event.product, TransactionType.BUY_ORDER, event.totalCoins, event.amount, event.receivedAt);
    }

    @Subscription(priority = Priority.FIRST)
    public void onSellOfferCreated(BazaarChatEvent.SellOfferCreated event) {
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
            Util.logMessage("%s — Placement skipped (unknown product): %s".formatted(origin.describe(), productDisplayName));

            return;
        }

        String productId = product.getProductId();
        var storage = UserOrdersStorage.orders(key);

        var lookup = OrderRequestAPI.resolve(
                key,
                OrderRequest.Place.class,
                request -> OrderResolver.matches(request, productId, transaction, volume),
                origin,
                OrderPlacedDataSource.class);

        var resolved = switch (lookup) {
            case OrderRequestBuffer.Lookup.Reconciled(var ignored, var by, var source) -> {
                Util.logMessage("%s — Placement already reconciled by %s: %s %s %dx"
                        .formatted(origin.describe(), source.getSimpleName(), productId, transaction.getSide(), volume));

                yield null;
            }
            case OrderRequestBuffer.Lookup.Pending(var placeRequest) -> {
                PriceInfo requestPrice = placeRequest.orderInfo().orElseThrow().price();

                Util.logMessage("%s — Placement resolved via request [%s]: price=%.4f"
                        .formatted(origin.describe(), placeRequest.describe(), requestPrice.pricePerItem()));

                yield new ResolvedPlacement(requestPrice, placeRequest.id());
            }
            case OrderRequestBuffer.Lookup.None() -> {
                PriceInfo fallbackPrice = transaction == TransactionType.BUY_ORDER
                        ? recoverBuyOrderPrice(totalCoins, volume, origin)
                        : recoverSellOfferPrice(key, totalCoins, volume);

                if (fallbackPrice == null) {
                    Util.logMessage("%s — Placement skipped (no request & sell price recovery failed): %s vol=%d totalCoins=%.4f"
                            .formatted(origin.describe(), productId, volume, totalCoins));

                    yield null;
                }

                Util.logMessage("%s — Placement resolved via fallback (no request): price=%.4f%s"
                        .formatted(origin.describe(), fallbackPrice.pricePerItem(), fallbackPrice.isExact() ? "" : "~"));

                yield new ResolvedPlacement(fallbackPrice, null);
            }
        };
        if (resolution == null) return;

        var price = resolution.price();
        var requestId = resolution.requestId();

        var attribution = ProfileFlagsStorage.isKnownCoop(key)
                ? OrderAttribution.SelfInCoop.INSTANCE
                : OrderAttribution.Self.INSTANCE;

        var delta = OrderRequest.Place.compose(
                productId, transaction, price, volume, origin,
                BazaarDataRegistry.get(productId), storage, attribution);
        var order = delta.order();

        var type = transaction.getPriceType();
        var oppositeType = type.opposite();
        double pricePerUnit = price.pricePerItem();
        int crossed = order.filledAmount();
        int restingVolume = volume - crossed;

        PlayerActionUtil.notifyAll("%s — Placed: %s".formatted(origin.describe(), order.describe()), NotificationType.ORDERDATA);

        if (restingVolume > 0) {
            PlayerActionUtil.notifyAll("%s — Book place: %s %s Δ%d @ %.4f%s".formatted(
                    origin.describe(), type,
                    productId, restingVolume, pricePerUnit, price.isExact() ? "" : "~"), NotificationType.BAZAARDATA);
        }

        if (crossed > 0) {
            PlayerActionUtil.notifyAll("%s — Book walk: %s %s Δ%d crossed ≤ %.4f".formatted(
                    origin.describe(), oppositeType,
                    productId, crossed, pricePerUnit), NotificationType.BAZAARDATA);
        }

        var outcome = delta.mutation().apply(delta.productId(), origin);

        var result = FillInference.applyAndSettle(
                key, List.of(outcome), origin,
                UserOrdersStorage.StorageOp.add(order)
                        .then(UserOrdersStorage.StorageOp.reindexIfOffsets(null, order)));

        if (requestId != null) {
            OrderRequestAPI.reconcile(key, requestId, origin, OrderPlacedDataSource.class);
        }

        var placed = Order.findById(result.ordersOrElse(key, List.of()), order.id())
                .orElse(order);

        new UserOrderEvent.Placed(placed, key).post(BazaarUtils.EVENT_BUS);

        var fillEvent = delta.initialFillEvent(placed, key);
        if (fillEvent != null) fillEvent.post(BazaarUtils.EVENT_BUS);

        if (outcome.changed() || !result.changedProducts().isEmpty()) {
            new BazaarDataUpdateEvent(delta.productId(), origin).post(BazaarUtils.EVENT_BUS);
        }
    }

    private static PriceInfo recoverBuyOrderPrice(double totalCoins, int volume, BazaarDataOrigin origin) {
        return PriceInfo.fromDisplayedTotal(totalCoins, volume)
                .orElseGet(() -> {
                    Util.logMessage("%s — Buy order price inversion found no matching 0.1-tick (totalCoins=%s, vol=%d) — falling back to implied"
                            .formatted(origin.describe(), Describable.formatPrice(totalCoins), volume));
                    return PriceInfo.implied(totalCoins / volume, volume);
                });
    }

    private static @Nullable PriceInfo recoverSellOfferPrice(ProfileKey key, double totalCoins, int amount) {
        // Hypixel reports Sell Offer Setup totals post-tax, formatted HALF_EVEN to 0.1 below
        // FOLDING_THRESHOLD (10,000 coins) and to whole coins at or above it.
        TaxRate tax = TaxContext.effectiveTax(key);
        var recovered = PriceInfo.fromDisplayedTotal(totalCoins, amount, tax.fraction());
        if (recovered.isEmpty()) {
            TaxContext.warnTaxMisconfiguration(
                    "Sell offer price recovery failed (totalCoins=%s, amount=%d, tax=%s)."
                            .formatted(Describable.formatPrice(totalCoins), amount, tax.format()));

            return null;
        }

        return recovered.get();
    }

    private record ResolvedPlacement(PriceInfo price, @Nullable UUID requestId) {}
}
