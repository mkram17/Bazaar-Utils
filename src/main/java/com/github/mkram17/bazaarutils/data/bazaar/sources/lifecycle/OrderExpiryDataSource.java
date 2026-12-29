package com.github.mkram17.bazaarutils.data.bazaar.sources.lifecycle;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataSource;
import com.github.mkram17.bazaarutils.data.bazaar.DataSource;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.BookMutation;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderDelta;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderResolutionAudit;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderSettlement;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.TimePassed;
import tech.thatgravyboat.skyblockapi.api.events.time.TickEvent;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;

/**
 * Periodically scans every known profile's active book orders and transitions any that
 * have passed their 7-day Hypixel expiry timestamp to {@link OrderStatus.Expired},
 * withdrawing their unfilled remainder from the order book.
 */
@DataSource
public final class OrderExpiryDataSource implements BazaarDataSource {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OrderExpiryDataSource.class);

    private final @NotNull LongSupplier clock;

    public OrderExpiryDataSource() {
        this(System::currentTimeMillis);
    }

    OrderExpiryDataSource(@NotNull LongSupplier clock) {
        this.clock = clock;
    }

    @Subscription
    @OnlyOnSkyBlock
    @TimePassed(duration = "1m")
    private void onTick(@NotNull TickEvent ignored) {
        var origin = new BazaarDataOrigin.OrderExpired(clock.getAsLong());
        var changedProducts = new LinkedHashSet<String>();

        var profileKeys = List.copyOf(UserOrdersStorage.allKnown().keySet());

        for (ProfileKey key : profileKeys) {
            List<Order> storage = UserOrdersStorage.orders(key);

            var toExpire = storage.stream()
                    .filter(order -> order.status() instanceof OrderStatus.BookState)
                    .filter(order -> order.effectiveExpiresAt() <= origin.timestamp())
                    .toList();

            if (toExpire.isEmpty()) continue;

            var expiredIds = toExpire.stream().map(Order::id).collect(Collectors.toSet());

            List<OrderDelta<BazaarDataOrigin.OrderExpired>> deltas = toExpire.stream()
                    .map(order -> {
                        Order expired = order.expired(origin);
                        var transaction = TransactionType.of(order.side(), TransactionType.Method.ORDER);
                        BookMutation<BazaarDataOrigin.OrderExpired> withdraw = order.unfilledAmount() > 0 && order.hasKnownPrice()
                                ? BookMutation.withdrawn(transaction, order.pricePerItem(), order.unfilledAmount())
                                : BookMutation.none();
                        return (OrderDelta<BazaarDataOrigin.OrderExpired>) OrderDelta.Update.expiry(order, expired, withdraw);
                    })
                    .toList();

            var result = OrderSettlement.commit(
                    key,
                    deltas,
                    origin,
                    current -> current.stream()
                            .map(order -> expiredIds.contains(order.id()) && order.status() instanceof OrderStatus.BookState
                                    ? order.expired(origin)
                                    : order)
                            .collect(Collectors.toCollection(ArrayList::new)));

            for (var delta : deltas) {
                if (delta instanceof OrderDelta.Update<?> update) {
                    OrderResolutionAudit.record(
                            key,
                            OrderExpiryDataSource.class,
                            "Expired",
                            "time-based",
                            update.after());
                }

                if (result.bookChanged(delta.productId())
                        && delta instanceof OrderDelta.Update<?> update
                        && update.mutation() instanceof BookMutation.Decrement<?> decrement) {
                    var order = update.before();
                    LOG.debug("Book decrement: {} {} Δ{} @ {} (order expired)",
                            decrement.type(),
                            order.productId(),
                            decrement.amount(),
                            Describable.price(order.pricePerItem()));
                }
            }

            changedProducts.addAll(result.changedProducts());

            var committed = result.primaryOrders();

            committed.stream()
                    .filter(order -> expiredIds.contains(order.id()) && order.hasExpired())
                    .forEach(order -> {
                        new UserOrderEvent.Expired(order, key).post(BazaarUtils.EVENT_BUS);
                        LOG.debug("Expired (time-based): {}", order);
                    });
            result.postInferredEvents();
        }

        // One event per distinct product whose book or inferred orders actually changed.
        changedProducts.forEach(productId -> new BazaarDataUpdateEvent(productId, origin).post(BazaarUtils.EVENT_BUS));
    }
}
