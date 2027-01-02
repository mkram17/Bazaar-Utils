package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.data.stored.ProfileScoped;

import org.jspecify.annotations.NullMarked;

import java.util.Optional;

/**
 * Domain event normalized for notification batching, routing, and rendering.
 */
@NullMarked
public interface NotificationSubject extends Describable, ProfileScoped {
    NotificationTopic topic();

    /**
     * Grouping key used by the notification batch buffer.
     * Subjects with equal {@code batchKey()} coalesce within the same active batch window.
     */
    Object batchKey();

    /**
     * Optional identity of the underlying domain entity (for example, an order UUID).
     * When present, {@link NotificationBatchBuffer} folds repeated arrivals for the same entity
     * within a window via {@link #coalesceWith(NotificationSubject)} and evicts superseded
     * buffered entries across windows.
     */
    default Optional<Object> entityKey() {
        return Optional.empty();
    }

    /**
     * Folds an {@code incoming} arrival for the same {@link #entityKey()} within an active batch
     * window into this buffered subject. Defaults to replacing with {@code incoming}.
     */
    default NotificationSubject coalesceWith(NotificationSubject incoming) {
        return incoming;
    }
}
