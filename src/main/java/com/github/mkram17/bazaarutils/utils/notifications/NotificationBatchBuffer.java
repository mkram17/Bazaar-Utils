package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.dumps.ErrorReport;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import org.jetbrains.annotations.NotNull;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Clock-injected, thread-safe batching buffer keyed by {@code (topic, batchKey)}.
 * Supports immediate pass-through, debounce windowing, max-wait ceiling, and max-batch-size flushes.
 * Condition evaluation and rendering always run outside the buffer lock.
 */
public final class NotificationBatchBuffer {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(NotificationBatchBuffer.class);

    /**
     * Renders one or more coalesced {@link NotificationSubject}s into a {@link NotificationArtifact}
     * containing payloads for the buses enabled on {@code route}.
     */
    @FunctionalInterface
    public interface Renderer<S extends NotificationSubject> {
        @NotNull NotificationArtifact render(@NotNull List<S> subjects, @NotNull NotificationRoute route);
    }

    /** Immutable observability snapshot of an open batching window inside {@link NotificationBatchBuffer}. */
    public record Window(
            @NotNull Object batchKey,
            @NotNull NotificationTopic topic,
            @NotNull NotificationRoute.BatchPolicy policy,
            @NotNull Instant openedAt,
            @NotNull Instant lastUpdatedAt,
            int subjectCount
    ) implements Describable {
        @Override
        public @NotNull String describe() {
            return topic.id() + "(" + batchKey + ", count=" + subjectCount + ", " + policy.describe() + ")";
        }
    }

    public record ReadyNotification(
            @NotNull NotificationArtifact artifact,
            @NotNull NotificationRoute route,
            @NotNull FlushReason reason
    ) {}

    public enum FlushReason {
        IMMEDIATE,
        MAX_BATCH_SIZE,
        WINDOW_ELAPSED,
        MAX_WAIT_ELAPSED,
        FORCED
    }

    private record BatchSlot(
            @NotNull NotificationTopic topic,
            @NotNull Class<?> subjectType,
            @NotNull Object key
    ) {}

    private record DetachedWindow(@NotNull PendingWindow<?> window, @NotNull FlushReason reason) {}

    private final @NotNull Clock clock;
    private final @NotNull Map<BatchSlot, PendingWindow<?>> pendingWindows = new LinkedHashMap<>();
    private final AtomicLong totalAdmissionSkipped = new AtomicLong();

    public NotificationBatchBuffer(@NotNull Clock clock) {
        this.clock = clock;
    }

    private static final class PendingWindow<S extends NotificationSubject> {
        final @NotNull Object batchKey;
        final @NotNull NotificationRoute route;
        final @NotNull Renderer<S> renderer;
        final @NotNull Instant openedAt;
        @NotNull Instant lastUpdatedAt;
        final @NotNull List<S> subjects = new ArrayList<>();

        PendingWindow(
                @NotNull Object batchKey,
                @NotNull NotificationRoute route,
                @NotNull Renderer<S> renderer,
                @NotNull Instant openedAt,
                @NotNull S firstSubject
        ) {
            this.batchKey = batchKey;
            this.route = route;
            this.renderer = renderer;
            this.openedAt = openedAt;
            this.lastUpdatedAt = openedAt;
            this.subjects.add(firstSubject);
        }

        @SuppressWarnings("unchecked")
        void append(@NotNull NotificationSubject subject, @NotNull Instant now) {
            subjects.add((S) subject);
            lastUpdatedAt = now;
        }

        @NotNull ReadyNotification render(@NotNull FlushReason reason) {
            List<S> immutableSubjects = List.copyOf(subjects);
            NotificationArtifact artifact = renderer.render(immutableSubjects, route);
            return new ReadyNotification(artifact, route, reason);
        }

        @NotNull Window snapshot() {
            return new Window(
                    batchKey,
                    route.topic(),
                    route.batchPolicy(),
                    openedAt,
                    lastUpdatedAt,
                    subjects.size()
            );
        }
    }

    /**
     * Submits a subject into the buffer. Returns a {@link ReadyNotification} immediately when
     * batching is disabled or when the active window reaches {@link NotificationRoute.BatchPolicy#maxBatchSize()}.
     */
    public <S extends NotificationSubject> @NotNull Optional<ReadyNotification> submit(
            @NotNull S subject,
            @NotNull NotificationRoute route,
            @NotNull Renderer<S> renderer
    ) {
        if (!route.routeCondition().testSubject(subject)) {
            totalAdmissionSkipped.incrementAndGet();
            LOG.trace("Skipped {} at admission (condition={})", subject, route.routeCondition());
            return Optional.empty();
        }

        NotificationRoute.BatchPolicy policy = route.batchPolicy();
        if (!policy.enabled()) {
            NotificationArtifact artifact = renderer.render(List.of(subject), route);
            return Optional.of(new ReadyNotification(artifact, route, FlushReason.IMMEDIATE));
        }

        PendingWindow<?> readyToRender = null;
        synchronized (this) {
            Instant now = clock.instant();
            BatchSlot slot = new BatchSlot(route.topic(), subject.getClass(), subject.batchKey());
            PendingWindow<?> existing = pendingWindows.get(slot);

            if (existing == null) {
                pendingWindows.put(slot, new PendingWindow<>(subject.batchKey(), route, renderer, now, subject));
                return Optional.empty();
            }

            existing.append(subject, now);
            if (existing.subjects.size() >= existing.route.batchPolicy().maxBatchSize()) {
                pendingWindows.remove(slot);
                readyToRender = existing;
            }
        }

        return readyToRender == null
                ? Optional.empty()
                : Optional.of(readyToRender.render(FlushReason.MAX_BATCH_SIZE));
    }

    /** Drains all windows whose debounce {@code window} or {@code maxWait} ceiling has elapsed. */
    public @NotNull List<ReadyNotification> drainExpired() {
        List<DetachedWindow> detached = new ArrayList<>();
        synchronized (this) {
            if (pendingWindows.isEmpty()) return List.of();

            Instant now = clock.instant();
            Iterator<Map.Entry<BatchSlot, PendingWindow<?>>> iterator = pendingWindows.entrySet().iterator();

            while (iterator.hasNext()) {
                PendingWindow<?> window = iterator.next().getValue();
                NotificationRoute.BatchPolicy policy = window.route.batchPolicy();

                Instant debounceDeadline = window.lastUpdatedAt.plus(policy.window());
                Instant maxWaitDeadline = window.openedAt.plus(policy.maxWait());

                boolean debounceElapsed = !now.isBefore(debounceDeadline);
                boolean maxWaitElapsed = !now.isBefore(maxWaitDeadline);

                if (debounceElapsed && (!maxWaitElapsed || debounceDeadline.equals(maxWaitDeadline))) {
                    iterator.remove();
                    detached.add(new DetachedWindow(window, FlushReason.WINDOW_ELAPSED));
                } else if (maxWaitElapsed) {
                    iterator.remove();
                    detached.add(new DetachedWindow(window, FlushReason.MAX_WAIT_ELAPSED));
                }
            }
        }

        return renderDetached(detached);
    }

    /** Drains and renders all open windows unconditionally (e.g. on profile swap). */
    public @NotNull List<ReadyNotification> flushAll() {
        List<DetachedWindow> detached;
        synchronized (this) {
            if (pendingWindows.isEmpty()) return List.of();
            detached = new ArrayList<>(pendingWindows.size());
            for (PendingWindow<?> window : pendingWindows.values()) {
                detached.add(new DetachedWindow(window, FlushReason.FORCED));
            }
            pendingWindows.clear();
        }
        return renderDetached(detached);
    }

    /** Drops all open windows without rendering (e.g. on client shutdown). */
    public synchronized void clear() {
        pendingWindows.clear();
    }

    private static @NotNull List<ReadyNotification> renderDetached(@NotNull List<DetachedWindow> detached) {
        if (detached.isEmpty()) return List.of();
        List<ReadyNotification> ready = new ArrayList<>(detached.size());
        for (DetachedWindow entry : detached) {
            try {
                ready.add(entry.window().render(entry.reason()));
            } catch (Exception exception) {
                NotificationTopic topic = entry.window().route.topic();
                PlayerChat.error(
                        LOG,
                        "notification-render:" + topic.id(),
                        "Failed to render batched notification for " + topic.id(),
                        exception,
                        ErrorReport.create()
                                .field("topic", topic.id())
                                .field("reason", entry.reason().name().toLowerCase())
                                .field("subjectCount", entry.window().subjects.size())
                                .attach(DebugDumpTopic.NOTIFICATIONS));
            }
        }
        return ready;
    }

    public synchronized @NotNull List<Window> activeWindows() {
        if (pendingWindows.isEmpty()) return List.of();
        List<Window> snapshots = new ArrayList<>(pendingWindows.size());
        for (PendingWindow<?> window : pendingWindows.values()) {
            snapshots.add(window.snapshot());
        }
        return List.copyOf(snapshots);
    }

    public synchronized int pendingWindowCount() {
        return pendingWindows.size();
    }

    public long totalAdmissionSkipped() {
        return totalAdmissionSkipped.get();
    }
}
