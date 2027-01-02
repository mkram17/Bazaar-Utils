package com.github.mkram17.bazaarutils.features.notification.order;

import com.github.mkram17.bazaarutils.config.util.api.TranslatableEnum;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PricingPosition;
import com.github.mkram17.bazaarutils.utils.notifications.BusPayload;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationCondition;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationTopic;

import org.jspecify.annotations.NullMarked;

@NullMarked
public enum OrderNotificationTopic implements NotificationTopic, TranslatableEnum.WithHint {
    COMPETITIVE("order.competitive"),
    MATCHED("order.matched"),
    OUTBID("order.outbid"),
    FILLED("order.filled"),
    PARTIALLY_FILLED("order.partially_filled"),
    EXPIRED("order.expired");

    private final String id;
    private final NotificationCondition<BusPayload> condition;

    OrderNotificationTopic(String id) {
        this(id, NotificationCondition.always());
    }

    OrderNotificationTopic(String id, NotificationCondition<BusPayload> condition) {
        this.id = id;
        this.condition = condition;
    }

    public static OrderNotificationTopic fromPosition(PricingPosition position) {
        return switch (position) {
            case COMPETITIVE -> COMPETITIVE;
            case MATCHED -> MATCHED;
            case OUTBID -> OUTBID;
        };
    }

    public boolean isPosition() {
        return this == COMPETITIVE || this == MATCHED || this == OUTBID;
    }

    public boolean isOpenOrder() {
        return isPosition() || this == PARTIALLY_FILLED;
    }

    @Override
    public boolean supersedes(NotificationTopic prior) {
        if (!(prior instanceof OrderNotificationTopic other)) {
            return false;
        }

        return switch (this) {
            case COMPETITIVE, MATCHED, OUTBID -> other.isPosition() && other != this;
            case FILLED, EXPIRED -> other.isOpenOrder();
            case PARTIALLY_FILLED -> false;
        };
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public String getSerializedName() {
        return id;
    }

    @Override
    public NotificationCondition<BusPayload> condition() {
        return condition;
    }

    @Override
    public String translationPrefix() {
        return "bazaarutils.notifications.order.topic";
    }
}
