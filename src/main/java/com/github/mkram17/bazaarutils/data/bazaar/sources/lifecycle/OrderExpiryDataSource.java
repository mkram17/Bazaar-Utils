package com.github.mkram17.bazaarutils.data.bazaar.sources.lifecycle;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.BookMutation;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.FillInference;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderDelta;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderResolutionAudit;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.misc.NotificationType;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DataSource;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.google.common.collect.Maps;
import com.google.common.collect.Multimaps;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.TimePassed;
import tech.thatgravyboat.skyblockapi.api.events.time.TickEvent;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Periodically scans every known profile's active book orders and transitions any that
 * have passed their 7-day Hypixel expiry timestamp to {@link OrderStatus.Expired},
 * withdrawing their unfilled remainder from the order book.
 */
@DataSource
public final class OrderExpiryDataSource extends BUListener {
    public OrderExpiryDataSource() {}

    @Subscription
    @OnlyOnSkyBlock
    @TimePassed(duration = "1m")
    public void onTick(TickEvent ignored) {
        var origin = new BazaarDataOrigin.OrderExpired(System.currentTimeMillis());
        var changedProducts = new LinkedHashSet<String>();

        for (var profileEntry : UserOrdersStorage.allKnown().entrySet()) {
            ProfileKey key = profileEntry.getKey();
            List<Order> storage = profileEntry.getValue();

            var toExpire = storage.stream()
                    .filter(order -> order.status() instanceof OrderStatus.BookState)
                    .filter(order -> order.effectiveExpiresAt() <= origin.timestamp())
                    .toList();

            if (toExpire.isEmpty()) continue;

            var expiredById = Maps.uniqueIndex(
                    toExpire.stream().map(order -> order.expired(origin)).toList(),
                    Order::id);
            List<Order> postExpiry = storage.stream()
                    .map(order -> expiredById.getOrDefault(order.id(), order))
                    .toList();

            var outcomes = Multimaps.index(toExpire, Order::productId).asMap().entrySet().stream()
                    .map(entry -> {
                        List<OrderDelta<BazaarDataOrigin.OrderExpired>> initial = entry.getValue().stream()
                                .map(order -> {
                                    Order expired = expiredById.get(order.id());
                                    var transaction = TransactionType.of(order.side(), TransactionType.Method.ORDER);
                                    BookMutation<BazaarDataOrigin.OrderExpired> withdraw = order.unfilledAmount() > 0
                                            ? BookMutation.withdrawn(transaction, order.pricePerItem(), order.unfilledAmount())
                                            : BookMutation.none();
                                    return (OrderDelta<BazaarDataOrigin.OrderExpired>) OrderDelta.Update.expiry(order, expired, withdraw);
                                })
                                .toList();
                        var productDeltas = OrderDelta.reconcileWithBook(initial, postExpiry);
                        BookMutation<BazaarDataOrigin.OrderExpired> mutation = productDeltas.stream()
                                .map(OrderDelta::mutation)
                                .reduce(BookMutation.none(), BookMutation::then);

                        var outcome = mutation.apply(entry.getKey(), origin);
                        if (outcome.changed()) {
                            changedProducts.add(entry.getKey());
                            for (var delta : productDeltas) {
                                if (delta instanceof OrderDelta.Update<?> update
                                        && update.mutation() instanceof BookMutation.Decrement<?> decrement) {
                                    var order = update.before();
                                    PlayerChat.info("%s — Book decrement: %s %s Δ%d @ %.4f (order expired)".formatted(
                                                    origin.describe(),
                                                    decrement.type(),
                                                    order.productId(), decrement.amount(), order.pricePerItem()),
                                            NotificationType.BAZAARDATA);
                                }
                            }
                        }

                        return outcome;
                    })
                    .toList();

            var result = FillInference.applyAndSettle(key, outcomes, origin, current -> current.stream()
                    .map(order -> expiredById.getOrDefault(order.id(), order))
                    .collect(Collectors.toCollection(ArrayList::new)));

            changedProducts.addAll(result.changedProducts());

            var committed = result.ordersOrElse(key, List.of());

            committed.stream()
                    .filter(order -> expiredById.containsKey(order.id()))
                    .forEach(order -> {
                        new UserOrderEvent.Expired(order, key).post(BazaarUtils.EVENT_BUS);

                        OrderResolutionAudit.record(
                                key,
                                OrderExpiryDataSource.class,
                                "Expired %s %s".formatted(order.productId(), order.side()),
                                "time-based",
                                order.describe());

                        PlayerChat.info("%s — Expired (time-based): %s".formatted(
                                        origin.describe(), order.describe()),
                                NotificationType.ORDERDATA);
                    });
        }

        // One event per distinct product whose book or inferred orders actually changed.
        changedProducts.forEach(productId -> new BazaarDataUpdateEvent(productId, origin).post(BazaarUtils.EVENT_BUS));
    }
}