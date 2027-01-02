package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.utils.BoundedHistory;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.debug.DebugBuilder;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.Debuggable;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;

import net.minecraft.util.StringRepresentable;
import org.jspecify.annotations.NullMarked;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/**
 * Clock-injected, thread-safe batching buffer keyed by {@code (routeKey, topic, subjectType, batchKey)}.
 * Supports immediate pass-through, per-entity coalescing, cross-window supersession/eviction,
 * debounce windowing, max-wait ceiling, and max-batch-size flushes.
 * Condition evaluation and rendering always run outside the buffer lock.
 */
@NullMarked
public final class NotificationBatchBuffer {
    public static final int ADMISSION_SKIP_HISTORY_CAPACITY = 16;

    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(NotificationBatchBuffer.class);

    /**
     * Renders one or more coalesced {@link NotificationSubject}s into a {@link NotificationArtifact}
     * containing payloads for the buses enabled on {@code route}.
     */
    @FunctionalInterface
    public interface Renderer<S extends NotificationSubject> {
        NotificationArtifact render(List<S> subjects, NotificationRoute route);
    }

    /** Immutable observability snapshot of an open batching window inside {@link NotificationBatchBuffer}. */
    public record Window(
            Object batchKey,
            NotificationTopic topic,
            NotificationRoute.BatchPolicy policy,
            Instant openedAt,
            Instant lastUpdatedAt,
            int subjectCount
    ) implements Describable, Debuggable.Item {
        @Override
        public String describe() {
            return topic.id() + "(" + batchKey + ", count=" + subjectCount + ", " + policy.describe() + ")";
        }

        @Override
        public Object debugHeader() {
            return describe();
        }

        @Override
        public void writeDebug(DebugBuilder item) {
            item.field("openedAt", TimeUtil.formatTimestampWithAge(openedAt.toEpochMilli()))
                    .field("lastUpdatedAt", TimeUtil.formatTimestampWithAge(lastUpdatedAt.toEpochMilli()))
                    .field("subjects", subjectCount);
        }
    }

    /** Immutable observability snapshot of a submission rejected at admission by a route condition. */
    public record AdmissionSkip(
            Instant skippedAt,
            NotificationTopic topic,
            String subject,
            String condition
    ) implements Describable, Debuggable.Item {
        @Override
        public String describe() {
            return topic.id() + "(" + subject + ", condition=" + condition + ")";
        }

        @Override
        public Object debugHeader() {
            return "[%s] %s".formatted(TimeUtil.formatTimestampWithAge(skippedAt.toEpochMilli()), topic.id());
        }

        @Override
        public void writeDebug(DebugBuilder item) {
            item.field("subject", subject)
                    .field("condition", condition);
        }
    }

    public record ReadyNotification(
            NotificationArtifact artifact,
            NotificationRoute route,
            FlushReason reason
    ) {}

    public enum FlushReason implements StringRepresentable {
        IMMEDIATE,
        MAX_BATCH_SIZE,
        WINDOW_ELAPSED,
        MAX_WAIT_ELAPSED,
        FORCED;

        private final String serializedName = name().toLowerCase(Locale.ROOT);

        @Override
        public String getSerializedName() {
            return serializedName;
        }
    }

    private record BatchSlot(
            Object routeKey,
            NotificationTopic topic,
            Class<?> subjectType,
            Object key
    ) {}

    private record DetachedWindow(PendingWindow<?> window, FlushReason reason) {}

    private final Clock clock;
    private final Map<BatchSlot, PendingWindow<?>> pendingWindows = new LinkedHashMap<>();
    private final BoundedHistory<AdmissionSkip> recentAdmissionSkips = new BoundedHistory<>(ADMISSION_SKIP_HISTORY_CAPACITY);
    private final AtomicLong totalAdmissionSkipped = new AtomicLong();

    public NotificationBatchBuffer(Clock clock) {
        this.clock = clock;
    }

    private static final class PendingWindow<S extends NotificationSubject> {
        final Object batchKey;
        final NotificationRoute route;
        final Renderer<S> renderer;
        final Instant openedAt;
        final Map<Object, S> subjectsByEntity = new LinkedHashMap<>();
        Instant lastUpdatedAt;

        PendingWindow(
                Object batchKey,
                NotificationRoute route,
                Renderer<S> renderer,
                Instant openedAt,
                S firstSubject
        ) {
            this.batchKey = batchKey;
            this.route = route;
            this.renderer = renderer;
            this.openedAt = openedAt;
            this.lastUpdatedAt = openedAt;
            this.subjectsByEntity.put(entryKey(firstSubject), firstSubject);
        }

        private static Object entryKey(NotificationSubject subject) {
            return subject.entityKey().orElseGet(Object::new);
        }

        @SuppressWarnings("unchecked")
        void append(NotificationSubject subject, Instant now) {
            Object key = entryKey(subject);
            S incoming = (S) subject;
            subjectsByEntity.merge(key, incoming, (existing, next) -> (S) existing.coalesceWith(next));
            lastUpdatedAt = now;
        }

        boolean removeEntity(Object entityKey) {
            return subjectsByEntity.remove(entityKey) != null;
        }

        boolean isEmpty() {
            return subjectsByEntity.isEmpty();
        }

        int subjectCount() {
            return subjectsByEntity.size();
        }

        ReadyNotification render(FlushReason reason) {
            List<S> immutableSubjects = List.copyOf(subjectsByEntity.values());
            NotificationArtifact artifact = renderer.render(immutableSubjects, route);

            return new ReadyNotification(artifact, route, reason);
        }

        Window snapshot() {
            return new Window(
                    batchKey,
                    route.topic(),
                    route.batchPolicy(),
                    openedAt,
                    lastUpdatedAt,
                    subjectsByEntity.size()
            );
        }
    }

    /**
     * Submits a subject into the buffer. When {@link NotificationSubject#entityKey()} is present,
     * evicts any buffered entries across open windows whose topic is superseded by {@code subject.topic()}.
     * Returns a {@link ReadyNotification} immediately when batching is disabled or when the active
     * window reaches {@link NotificationRoute.BatchPolicy#maxBatchSize()}.
     */
    public <S extends NotificationSubject> Optional<ReadyNotification> submit(
            S subject,
            NotificationRoute route,
            Renderer<S> renderer
    ) {
        if (!route.routeCondition().testSubject(subject)) {
            totalAdmissionSkipped.incrementAndGet();
            recentAdmissionSkips.record(new AdmissionSkip(
                    clock.instant(),
                    route.topic(),
                    subject.describe(),
                    route.routeCondition().describe()));
            LOG.trace("Skipped {} at admission (condition={})", subject, route.routeCondition());

            return Optional.empty();
        }

        Object entityKey = subject.entityKey().orElse(null);
        NotificationRoute.BatchPolicy policy = route.batchPolicy();
        if (!policy.enabled()) {
            if (entityKey != null) {
                synchronized (this) {
                    evictLocked(subject.getClass(), entityKey, route.routeKey()::equals, subject.topic()::supersedes);
                }
            }

            NotificationArtifact artifact = renderer.render(List.of(subject), route);

            return Optional.of(new ReadyNotification(artifact, route, FlushReason.IMMEDIATE));
        }

        PendingWindow<?> readyToRender = null;
        synchronized (this) {
            if (entityKey != null) {
                evictLocked(subject.getClass(), entityKey, route.routeKey()::equals, subject.topic()::supersedes);
            }

            Instant now = clock.instant();
            BatchSlot slot = new BatchSlot(route.routeKey(), route.topic(), subject.getClass(), subject.batchKey());
            PendingWindow<?> existing = pendingWindows.get(slot);
            if (existing == null) {
                pendingWindows.put(slot, new PendingWindow<>(subject.batchKey(), route, renderer, now, subject));
                return Optional.empty();
            }

            existing.append(subject, now);
            if (existing.subjectCount() >= existing.route.batchPolicy().maxBatchSize()) {
                pendingWindows.remove(slot);
                readyToRender = existing;
            }
        }

        return readyToRender == null
                ? Optional.empty()
                : Optional.of(readyToRender.render(FlushReason.MAX_BATCH_SIZE));
    }

    /**
     * Removes any buffered entries matching {@code subjectType} and {@code entityKey} from open
     * windows whose topic satisfies {@code topicFilter}, dropping windows that become empty.
     *
     * @return the number of buffered entity entries removed
     */
    public synchronized int evict(
            Class<? extends NotificationSubject> subjectType,
            Object entityKey,
            Predicate<NotificationTopic> topicFilter
    ) {
        return evictLocked(subjectType, entityKey, routeKey -> true, topicFilter);
    }

    /**
     * Removes any buffered entries matching {@code subjectType} and {@code entityKey} from open
     * windows whose {@code routeKey} satisfies {@code routeKeyFilter} and whose topic satisfies
     * {@code topicFilter}, dropping windows that become empty.
     *
     * @return the number of buffered entity entries removed
     */
    public synchronized int evict(
            Class<? extends NotificationSubject> subjectType,
            Object entityKey,
            Predicate<Object> routeKeyFilter,
            Predicate<NotificationTopic> topicFilter
    ) {
        return evictLocked(subjectType, entityKey, routeKeyFilter, topicFilter);
    }

    private int evictLocked(
            Class<? extends NotificationSubject> subjectType,
            Object entityKey,
            Predicate<Object> routeKeyFilter,
            Predicate<NotificationTopic> topicFilter
    ) {
        if (pendingWindows.isEmpty()) return 0;

        int removed = 0;
        Iterator<Map.Entry<BatchSlot, PendingWindow<?>>> iterator = pendingWindows.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<BatchSlot, PendingWindow<?>> entry = iterator.next();
            BatchSlot slot = entry.getKey();
            if (!slot.subjectType().equals(subjectType)
                    || !routeKeyFilter.test(slot.routeKey())
                    || !topicFilter.test(slot.topic())) {
                continue;
            }

            PendingWindow<?> window = entry.getValue();
            if (window.removeEntity(entityKey)) {
                removed++;
                if (window.isEmpty()) {
                    iterator.remove();
                }
            }
        }

        return removed;
    }

    /** Drains all windows whose debounce {@code window} or {@code maxWait} ceiling has elapsed. */
    public List<ReadyNotification> drainExpired() {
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
    public List<ReadyNotification> flushAll() {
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

    private static List<ReadyNotification> renderDetached(List<DetachedWindow> detached) {
        if (detached.isEmpty()) return List.of();
        List<ReadyNotification> ready = new ArrayList<>(detached.size());
        for (DetachedWindow entry : detached) {
            try {
                ready.add(entry.window().render(entry.reason()));
            } catch (Exception exception) {
                NotificationTopic topic = entry.window().route.topic();
                PlayerChat.error(
                        LOG,
                        ErrorSource.ofIds("notifications/batch/render", DebugDumpTopic.id("system/notifications")).with(topic),
                        "Failed to render batched notification for " + topic.id(),
                        exception,
                        ErrorReport.create()
                                .field("topic", topic.id())
                                .field("reason", entry.reason())
                                .field("subjectCount", entry.window().subjectCount()));
            }
        }

        return ready;
    }

    public synchronized List<Window> activeWindows() {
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

    public List<AdmissionSkip> recentAdmissionSkips() {
        return recentAdmissionSkips.snapshot();
    }
}
