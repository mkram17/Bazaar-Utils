package com.github.mkram17.bazaarutils.features.notification.order;

import com.github.mkram17.bazaarutils.config.util.api.TranslatableEnum;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PricingPosition;
import com.github.mkram17.bazaarutils.utils.notifications.BusPayload;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationCondition;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationTopic;
import org.jetbrains.annotations.NotNull;

public enum OrderNotificationTopic implements NotificationTopic, TranslatableEnum.WithHint {
    COMPETITIVE("order.competitive"),
    MATCHED("order.matched"),
    OUTBID("order.outbid"),
    FILLED("order.filled"),
    PARTIALLY_FILLED("order.partially_filled"),
    EXPIRED("order.expired");

    private final @NotNull String id;
    private final @NotNull NotificationCondition<BusPayload> condition;

    OrderNotificationTopic(@NotNull String id) {
        this(id, NotificationCondition.always());
    }

    OrderNotificationTopic(@NotNull String id, @NotNull NotificationCondition<BusPayload> condition) {
        this.id = id;
        this.condition = condition;
    }

    public static @NotNull OrderNotificationTopic fromPosition(@NotNull PricingPosition position) {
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
    public boolean supersedes(@NotNull NotificationTopic prior) {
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
    public @NotNull String id() {
        return id;
    }

    @Override
    public @NotNull String getSerializedName() {
        return id;
    }

    @Override
    public @NotNull NotificationCondition<BusPayload> condition() {
        return condition;
    }

    @Override
    public @NotNull String translationPrefix() {
        return "bazaarutils.notifications.order.topic";
    }
}
