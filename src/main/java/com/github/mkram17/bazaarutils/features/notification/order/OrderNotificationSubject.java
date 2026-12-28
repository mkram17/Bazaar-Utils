package com.github.mkram17.bazaarutils.features.notification.order;

import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationSubject;
import org.jetbrains.annotations.NotNull;

import java.util.Optional;

public record OrderNotificationSubject(
        @NotNull OrderNotificationTopic topic,
        @NotNull Order order,
        @NotNull ProfileKey profileKey,
        int filledDelta
) implements NotificationSubject {

    private record OrderBatchKey(
            @NotNull ProfileKey profileKey,
            @NotNull String productId,
            @NotNull TransactionType.Side side
    ) {}

    @Override
    public @NotNull ProfileKey getProfileKey() {
        return profileKey;
    }

    @Override
    public @NotNull Object batchKey() {
        return new OrderBatchKey(profileKey, order.productId(), order.side());
    }

    @Override
    public @NotNull Optional<Object> entityKey() {
        return Optional.of(order.id());
    }

    @Override
    public @NotNull NotificationSubject coalesceWith(@NotNull NotificationSubject incoming) {
        if (!(incoming instanceof OrderNotificationSubject next)) {
            return incoming;
        }
        if (this.topic == OrderNotificationTopic.PARTIALLY_FILLED
                && next.topic == OrderNotificationTopic.PARTIALLY_FILLED) {
            return new OrderNotificationSubject(
                    next.topic,
                    next.order,
                    next.profileKey,
                    this.filledDelta + next.filledDelta
            );
        }
        return next;
    }

    public @NotNull String productDisplayName() {
        return ProductInfo.fromProductId(order.productId())
                .map(ProductInfo::getName)
                .orElse(order.productId());
    }

    @Override
    public @NotNull String describe() {
        return topic.id() + "(" + order.side().name().toLowerCase() + " " + order.originalAmount() + "x " + order.productId() + ")";
    }
}
