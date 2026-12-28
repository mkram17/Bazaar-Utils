package com.github.mkram17.bazaarutils.features.notification.order;

import com.github.mkram17.bazaarutils.config.features.notification.NotificationsConfig;
import com.github.mkram17.bazaarutils.config.features.notification.OrderNotificationRule;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderPositionEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyWhenEnabled;
import com.github.mkram17.bazaarutils.utils.ToggleableFeature;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PricingPosition;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.features.notification.NotificationEngine;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationRoute;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;

import java.util.List;

/**
 * Bridges Bazaar order lifecycle & position events into {@link NotificationEngine}
 * using order-scoped filters and rules configured in {@link NotificationsConfig}.
 */
@Module
public final class OrderNotificationHandler extends BUListener implements ToggleableFeature {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OrderNotificationHandler.class);

    @Override
    public boolean isEnabled() {
        return NotificationsConfig.NOTIFICATIONS_TOGGLE && NotificationsConfig.ORDER_NOTIFICATIONS_TOGGLE;
    }

    @Subscription
    @OnlyWhenEnabled
    public void onOrderPosition(@NotNull UserOrderPositionEvent event) {
        Order order = event.getOrder();
        ProfileKey profileKey = event.getProfileKey();
        // Suppress initial observation alerts (no prior position to transition from).
        if (event.getPrevious() == null) {
            LOG.trace("Suppressed initial position observation for {} (profile={})",
                    order, profileKey.profileName());
            return;
        }
        if (NotificationsConfig.ORDER_IGNORE_COOP_PEERS && order.attribution().isConfirmedPeer()) {
            LOG.trace("Ignored co-op peer position update for {} (profile={})",
                    order, profileKey.profileName());
            return;
        }

        List<OrderNotificationRule> rules = List.copyOf(NotificationsConfig.ORDER_NOTIFICATIONS);
        for (OrderNotificationRule rule : rules) {
            if (rule == null || !rule.enabled || !rule.hasPositionTopic()) continue;

            PricingPosition previousPosition = event.getPrevious().classify(rule.selfOutbid);
            PricingPosition currentPosition = event.getCurrent().classify(rule.selfOutbid);
            if (currentPosition == previousPosition) {
                LOG.trace("Ignored unchanged position {} for {} under rule '{}' (profile={})",
                        currentPosition, order, rule.ruleId(), profileKey.profileName());
                continue;
            }

            OrderNotificationTopic topic = OrderNotificationTopic.fromPosition(currentPosition);
            NotificationEngine.evict(OrderNotificationSubject.class, order.id(), rule.ruleId()::equals, topic::supersedes);

            if (!rule.appliesToTopic(topic)) continue;
            submitForRule(rule, topic, order, profileKey, 0);
        }
    }

    @Subscription
    @OnlyWhenEnabled
    public void onOrderFilled(@NotNull UserOrderEvent.Filled event) {
        dispatchForEvent(OrderNotificationTopic.FILLED, event.getOrder(), event.getProfileKey(), 0);
    }

    @Subscription
    @OnlyWhenEnabled
    public void onOrderPartiallyFilled(@NotNull UserOrderEvent.PartiallyFilled event) {
        dispatchForEvent(OrderNotificationTopic.PARTIALLY_FILLED, event.getOrder(), event.getProfileKey(), event.getFilledDelta());
    }

    @Subscription
    @OnlyWhenEnabled
    public void onOrderExpired(@NotNull UserOrderEvent.Expired event) {
        dispatchForEvent(OrderNotificationTopic.EXPIRED, event.getOrder(), event.getProfileKey(), 0);
    }

    @Subscription
    @OnlyWhenEnabled
    public void onOrderCancelled(@NotNull UserOrderEvent.Cancelled event) {
        NotificationEngine.evict(
                OrderNotificationSubject.class,
                event.getOrder().id(),
                topic -> topic instanceof OrderNotificationTopic orderTopic && orderTopic.isOpenOrder()
        );
    }

    @Subscription
    @OnlyWhenEnabled
    public void onOrderClaimed(@NotNull UserOrderEvent.Claimed event) {
        if (!event.getOrder().isTerminal()) {
            return;
        }
        NotificationEngine.evict(
                OrderNotificationSubject.class,
                event.getOrder().id(),
                topic -> topic instanceof OrderNotificationTopic
        );
    }

    @Subscription
    @OnlyWhenEnabled
    public void onOrderFlipped(@NotNull UserOrderEvent.Flipped event) {
        NotificationEngine.evict(
                OrderNotificationSubject.class,
                event.getOrder().id(),
                topic -> topic instanceof OrderNotificationTopic
        );
    }

    private static void dispatchForEvent(
            @NotNull OrderNotificationTopic topic,
            @NotNull Order order,
            @NotNull ProfileKey profileKey,
            int filledDelta
    ) {
        if (NotificationsConfig.ORDER_IGNORE_COOP_PEERS && order.attribution().isConfirmedPeer()) {
            LOG.trace("Ignored co-op peer {} for {} (profile={})", topic, order, profileKey.profileName());
            return;
        }

        NotificationEngine.evict(OrderNotificationSubject.class, order.id(), topic::supersedes);

        List<OrderNotificationRule> rules = List.copyOf(NotificationsConfig.ORDER_NOTIFICATIONS);
        int matchedRules = 0;
        for (OrderNotificationRule rule : rules) {
            if (!isRuleEligible(rule, topic)) continue;
            matchedRules++;
            submitForRule(rule, topic, order, profileKey, filledDelta);
        }

        if (matchedRules == 0) {
            LOG.trace("Ignored {} for {} — no eligible rule matched (profile={})",
                    topic, order, profileKey.profileName());
        }
    }

    private static void submitForRule(
            @NotNull OrderNotificationRule rule,
            @NotNull OrderNotificationTopic topic,
            @NotNull Order order,
            @NotNull ProfileKey profileKey,
            int filledDelta
    ) {
        NotificationRoute route = rule.toRoute(topic);
        if (route.enabledBuses().isEmpty()) {
            LOG.trace("Skipped {} for {} — rule '{}' has no enabled/unmuted channels",
                    topic, order, rule.ruleId());
            return;
        }

        OrderNotificationSubject subject = new OrderNotificationSubject(
                topic,
                order,
                profileKey,
                filledDelta
        );
        NotificationEngine.submit(subject, route, OrderNotificationRenderer.snapshot(rule));
    }

    static boolean isRuleEligible(
            @Nullable OrderNotificationRule rule,
            @NotNull OrderNotificationTopic topic
    ) {
        return rule != null && rule.enabled && rule.appliesToTopic(topic);
    }
}
