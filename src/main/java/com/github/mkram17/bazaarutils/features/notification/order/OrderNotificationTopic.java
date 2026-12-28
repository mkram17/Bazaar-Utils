package com.github.mkram17.bazaarutils.features.notification.order;

import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PricingPosition;
import com.github.mkram17.bazaarutils.utils.notifications.BusPayload;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationCondition;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationTopic;
import com.teamresourceful.resourcefulconfig.api.types.info.TooltipProvider;
import com.teamresourceful.resourcefulconfig.api.types.info.Translatable;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

import java.util.Locale;

public enum OrderNotificationTopic implements NotificationTopic, Translatable, TooltipProvider {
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
    public @NotNull NotificationCondition<BusPayload> condition() {
        return condition;
    }

    @Override
    public @NotNull String getTranslationKey() {
        return "bazaarutils.notifications.order.topic." + name().toLowerCase(Locale.ROOT) + ".label";
    }

    @Override
    public @NotNull Component getTooltip() {
        return Component.translatable("bazaarutils.notifications.order.topic." + name().toLowerCase(Locale.ROOT) + ".hint");
    }
}
