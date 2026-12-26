package com.github.mkram17.bazaarutils.testsupport.utils.notifications;

import com.github.mkram17.bazaarutils.utils.notifications.BusPayload;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationBus;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationCondition;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationSubject;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Typed recording {@link NotificationBus} captor supporting custom conditions and injected
 * failures so dispatcher and pipeline tests avoid inline anonymous bus classes.
 */
public final class RecordingNotificationBus<P extends BusPayload> implements NotificationBus<P> {
    private final @NotNull BusPayload.Key<P> key;
    private final List<Delivery<P>> deliveries = new CopyOnWriteArrayList<>();

    private @NotNull NotificationCondition<P> condition = NotificationCondition.always();
    private @Nullable Supplier<? extends RuntimeException> failureSupplier;

    private RecordingNotificationBus(@NotNull BusPayload.Key<P> key) {
        this.key = key;
    }

    public static <P extends BusPayload> @NotNull RecordingNotificationBus<P> of(@NotNull BusPayload.Key<P> key) {
        return new RecordingNotificationBus<>(key);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public @NotNull RecordingNotificationBus<P> withCondition(@NotNull NotificationCondition<P> condition) {
        this.condition = condition;
        return this;
    }

    public @NotNull RecordingNotificationBus<P> failingWith(@NotNull Supplier<? extends RuntimeException> failureSupplier) {
        this.failureSupplier = failureSupplier;
        return this;
    }

    public @NotNull RecordingNotificationBus<P> failingWith(@NotNull RuntimeException exception) {
        this.failureSupplier = () -> exception;
        return this;
    }

    @Override
    public @NotNull BusPayload.Key<P> payloadKey() {
        return key;
    }

    @Override
    public @NotNull NotificationCondition<P> condition() {
        return condition;
    }

    @Override
    public void deliver(@NotNull NotificationSubject subject, @NotNull P payload) {
        if (failureSupplier != null) {
            throw failureSupplier.get();
        }
        deliveries.add(new Delivery<>(subject, payload));
    }

    public @NotNull List<Delivery<P>> deliveries() {
        return List.copyOf(deliveries);
    }

    public @NotNull List<P> payloads() {
        return deliveries.stream().map(Delivery::payload).toList();
    }

    public void clear() {
        deliveries.clear();
    }

    public void assertEmpty() {
        assertTrue(deliveries.isEmpty(), () -> "Expected no deliveries on " + key + " but recorded: " + deliveries);
    }

    public void assertDeliveredCount(int expected) {
        assertEquals(expected, deliveries.size(), () -> "Unexpected delivery count on " + key + ": " + deliveries);
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    public record Delivery<P extends BusPayload>(@NotNull NotificationSubject subject, @NotNull P payload) {}
}
