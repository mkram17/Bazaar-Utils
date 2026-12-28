package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.data.stored.ProfileScoped;
import com.github.mkram17.bazaarutils.utils.Describable;
import org.jetbrains.annotations.NotNull;

import java.util.Optional;

/**
 * Domain event normalized for notification batching, routing, and rendering.
 */
public interface NotificationSubject extends Describable, ProfileScoped {
    @NotNull NotificationTopic topic();

    /**
     * Grouping key used by the notification batch buffer.
     * Subjects with equal {@code batchKey()} coalesce within the same active batch window.
     */
    @NotNull Object batchKey();

    /**
     * Optional identity of the underlying domain entity (for example, an order UUID).
     * When present, {@link NotificationBatchBuffer} folds repeated arrivals for the same entity
     * within a window via {@link #coalesceWith(NotificationSubject)} and evicts superseded
     * buffered entries across windows.
     */
    default @NotNull Optional<Object> entityKey() {
        return Optional.empty();
    }

    /**
     * Folds an {@code incoming} arrival for the same {@link #entityKey()} within an active batch
     * window into this buffered subject. Defaults to replacing with {@code incoming}.
     */
    default @NotNull NotificationSubject coalesceWith(@NotNull NotificationSubject incoming) {
        return incoming;
    }
}
