package com.github.mkram17.bazaarutils.testsupport.features.notification;

import com.github.mkram17.bazaarutils.features.notification.NotificationEngine;
import com.github.mkram17.bazaarutils.testsupport.FixtureCleanup;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationBatchBuffer;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationRoute;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationSubject;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationTopic;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;

/**
 * Typed recording fixture isolating static {@link NotificationEngine#submit} and
 * {@link NotificationEngine#evict} calls so notification handler tests can inspect emitted
 * subjects, routes, renderers, and evictions declaratively, or delegate static calls into an
 * isolated {@link NotificationEngine.State} for vertical-slice tests.
 */
public final class NotificationEngineFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private final List<SubmittedCall<?>> submissions = new CopyOnWriteArrayList<>();
    private final List<EvictionCall> evictions = new CopyOnWriteArrayList<>();

    private @Nullable Supplier<NotificationEngine.State> delegateSupplier;

    private @Nullable MockedStatic<NotificationEngine> engineMock;

    public NotificationEngineFixture() {
        this(true, null);
    }

    private NotificationEngineFixture(boolean startImmediately, @Nullable Supplier<NotificationEngine.State> delegateSupplier) {
        this.delegateSupplier = delegateSupplier;
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull NotificationEngineFixture extension() {
        return new NotificationEngineFixture(false, null);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public @NotNull NotificationEngineFixture delegateTo(@Nullable NotificationEngine.State state) {
        this.delegateSupplier = state == null ? null : () -> state;
        return this;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public void start() {
        if (engineMock != null) return;

        clear();
        MockedStatic<NotificationEngine> mock = Mockito.mockStatic(
                NotificationEngine.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        this.engineMock = mock;
        try {
            mock.when(() -> NotificationEngine.submit(any(), any(), any())).thenAnswer(invocation -> {
                NotificationSubject subject = invocation.getArgument(0, NotificationSubject.class);
                NotificationRoute route = invocation.getArgument(1, NotificationRoute.class);
                NotificationBatchBuffer.Renderer renderer = invocation.getArgument(2, NotificationBatchBuffer.Renderer.class);
                submissions.add(new SubmittedCall(subject, route, renderer));
                NotificationEngine.State delegate = delegateSupplier != null ? delegateSupplier.get() : null;
                if (delegate != null) {
                    delegate.submit(subject, route, renderer);
                }

                return null;
            });
            mock.when(() -> NotificationEngine.evict(any(), any(), any())).thenAnswer(invocation -> {
                Class<? extends NotificationSubject> subjectType = invocation.getArgument(0);
                Object entityKey = invocation.getArgument(1);
                Predicate<NotificationTopic> topicFilter = invocation.getArgument(2);
                evictions.add(new EvictionCall(subjectType, entityKey, routeKey -> true, topicFilter));
                NotificationEngine.State delegate = delegateSupplier != null ? delegateSupplier.get() : null;
                if (delegate != null) {
                    delegate.evict(subjectType, entityKey, topicFilter);
                }

                return null;
            });
            mock.when(() -> NotificationEngine.evict(any(), any(), any(), any())).thenAnswer(invocation -> {
                Class<? extends NotificationSubject> subjectType = invocation.getArgument(0);
                Object entityKey = invocation.getArgument(1);
                Predicate<Object> routeKeyFilter = invocation.getArgument(2);
                Predicate<NotificationTopic> topicFilter = invocation.getArgument(3);
                evictions.add(new EvictionCall(subjectType, entityKey, routeKeyFilter, topicFilter));
                NotificationEngine.State delegate = delegateSupplier != null ? delegateSupplier.get() : null;
                if (delegate != null) {
                    delegate.evict(subjectType, entityKey, routeKeyFilter, topicFilter);
                }

                return null;
            });
            mock.when(NotificationEngine::flushAll).thenAnswer(invocation -> {
                NotificationEngine.State delegate = delegateSupplier != null ? delegateSupplier.get() : null;
                if (delegate != null) {
                    delegate.flushAll();
                }

                return null;
            });
        } catch (Throwable failure) {
            this.engineMock = null;
            if (!mock.isClosed()) {
                mock.close();
            }

            throw failure;
        }
    }

    public @NotNull List<SubmittedCall<?>> submissions() {
        return List.copyOf(submissions);
    }

    @SuppressWarnings("unchecked")
    public <S extends NotificationSubject> @NotNull List<SubmittedCall<S>> submissions(@NotNull Class<S> subjectType) {
        return submissions.stream()
                .filter(call -> subjectType.isInstance(call.subject()))
                .map(call -> (SubmittedCall<S>) call)
                .toList();
    }

    public @NotNull List<EvictionCall> evictions() {
        return List.copyOf(evictions);
    }

    public void clear() {
        submissions.clear();
        evictions.clear();
    }

    public void assertNoSubmissions() {
        assertTrue(submissions.isEmpty(), () -> "Expected no NotificationEngine.submit calls but recorded: " + submissions);
    }

    public @NotNull MockedStatic<NotificationEngine> mock() {
        if (engineMock == null) {
            throw new IllegalStateException("NotificationEngineFixture is not started");
        }

        return engineMock;
    }

    // ── JUnit Callbacks ───────────────────────────────────────────────────

    @Override
    public void beforeEach(ExtensionContext context) {
        start();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        close();
    }

    @Override
    public void close() {
        MockedStatic<NotificationEngine> activeMock = engineMock;
        engineMock = null;
        clear();
        FixtureCleanup.closeSafely(activeMock);
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    public record SubmittedCall<S extends NotificationSubject>(
            @NotNull S subject,
            @NotNull NotificationRoute route,
            @NotNull NotificationBatchBuffer.Renderer<S> renderer
    ) {}

    public record EvictionCall(
            @NotNull Class<? extends NotificationSubject> subjectType,
            @NotNull Object entityKey,
            @NotNull Predicate<Object> routeKeyFilter,
            @NotNull Predicate<NotificationTopic> topicFilter
    ) {}
}
