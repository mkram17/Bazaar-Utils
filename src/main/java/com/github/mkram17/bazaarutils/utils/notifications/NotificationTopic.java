package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.utils.Describable;
import org.jetbrains.annotations.NotNull;

/**
 * Closed set of notification topics emitted across the mod.
 * New domains extend this hierarchy by adding their topic enum to {@code permits}.
 */
public sealed interface NotificationTopic extends Describable permits OrderNotificationTopic {
    /** Stable dot-delimited identifier for config persistence and debug dumps (e.g. {@code "order.outbid"}). */
    @NotNull String id();

    /**
     * Topic-level gate evaluated both at admission (before batching) and at dispatch.
     * Defaults to {@link NotificationCondition#always()}.
     */
    default @NotNull NotificationCondition<BusPayload> condition() {
        return NotificationCondition.always();
    }

    @Override
    default @NotNull String describe() {
        return id();
    }
}
