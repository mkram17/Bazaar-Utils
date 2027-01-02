package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.core.Describable;

import net.minecraft.util.StringRepresentable;
import org.jspecify.annotations.NullMarked;

/**
 * Notification topic emitted across the mod.
 * Feature domains define their own topic enums implementing this interface.
 */
@NullMarked
public interface NotificationTopic extends Describable, StringRepresentable {
    /** Stable dot-delimited identifier for config persistence and debug dumps (e.g. {@code "order.outbid"}). */
    String id();

    /**
     * Topic-level gate evaluated both at admission (before batching) and at dispatch.
     * Defaults to {@link NotificationCondition#always()}.
     */
    default NotificationCondition<BusPayload> condition() {
        return NotificationCondition.always();
    }

    /**
     * Whether an arrival on this topic supersedes any buffered notification for the same
     * {@link NotificationSubject#entityKey()} on {@code prior}.
     */
    default boolean supersedes(NotificationTopic prior) {
        return false;
    }

    @Override
    default String getSerializedName() {
        return id();
    }

    @Override
    default String describe() {
        return id();
    }
}
