package com.github.mkram17.bazaarutils.features.notification.order;

import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationSubject;
import org.jspecify.annotations.NullMarked;

import java.util.Optional;

@NullMarked
public record OrderNotificationSubject(
        OrderNotificationTopic topic,
        Order order,
        ProfileKey profileKey,
        int filledDelta
) implements NotificationSubject {

    private record OrderBatchKey(
            ProfileKey profileKey,
            String productId,
            TransactionType.Side side
    ) {}

    @Override
    public ProfileKey getProfileKey() {
        return profileKey;
    }

    @Override
    public Object batchKey() {
        return new OrderBatchKey(profileKey, order.productId(), order.side());
    }

    @Override
    public Optional<Object> entityKey() {
        return Optional.of(order.id());
    }

    @Override
    public NotificationSubject coalesceWith(NotificationSubject incoming) {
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

    public String productDisplayName() {
        return ProductInfo.fromProductId(order.productId())
                .map(ProductInfo::getName)
                .orElse(order.productId());
    }

    @Override
    public String describe() {
        return topic.id() + "(" + order.side().name().toLowerCase() + " " + order.originalAmount() + "x " + order.productId() + ")";
    }
}
