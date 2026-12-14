package com.github.mkram17.bazaarutils.features.notification.order;

import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemsRepo;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationSubject;
import com.github.mkram17.bazaarutils.utils.notifications.OrderNotificationTopic;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

public record OrderNotificationSubject(
        @NotNull OrderNotificationTopic topic,
        @NotNull Order order,
        @NotNull ProfileKey profileKey,
        @NotNull UUID ruleId,
        int filledDelta
) implements NotificationSubject {

    private record OrderBatchKey(
            @NotNull ProfileKey profileKey,
            @NotNull OrderNotificationTopic topic,
            @NotNull UUID ruleId,
            @NotNull String productId,
            @NotNull TransactionType.Side side
    ) {}

    @Override
    public @NotNull ProfileKey getProfileKey() {
        return profileKey;
    }

    @Override
    public @NotNull Object batchKey() {
        return new OrderBatchKey(profileKey, topic, ruleId, order.productId(), order.side());
    }

    @Override
    public @Nullable ItemStack icon() {
        return ItemsRepo.resolve(order.productId());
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
