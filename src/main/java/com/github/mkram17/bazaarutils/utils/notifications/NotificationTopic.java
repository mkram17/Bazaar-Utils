package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.core.Describable;
import net.minecraft.util.StringRepresentable;
import org.jetbrains.annotations.NotNull;

/**
 * Notification topic emitted across the mod.
 * Feature domains define their own topic enums implementing this interface.
 */
public interface NotificationTopic extends Describable, StringRepresentable {
    /** Stable dot-delimited identifier for config persistence and debug dumps (e.g. {@code "order.outbid"}). */
    @NotNull String id();

    /**
     * Topic-level gate evaluated both at admission (before batching) and at dispatch.
     * Defaults to {@link NotificationCondition#always()}.
     */
    default @NotNull NotificationCondition<BusPayload> condition() {
        return NotificationCondition.always();
    }

    /**
     * Whether an arrival on this topic supersedes any buffered notification for the same
     * {@link NotificationSubject#entityKey()} on {@code prior}.
     */
    default boolean supersedes(@NotNull NotificationTopic prior) {
        return false;
    }

    @Override
    default @NotNull String getSerializedName() {
        return id();
    }

    @Override
    default @NotNull String describe() {
        return id();
    }
}
