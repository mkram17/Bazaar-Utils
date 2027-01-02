package com.github.mkram17.bazaarutils.testsupport.core;

import com.github.mkram17.bazaarutils.core.BazaarUtilsWorkerExecutor;
import com.github.mkram17.bazaarutils.testsupport.FixtureCleanup;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Deterministic replacement for {@link BazaarUtilsWorkerExecutor} static lanes so tests never
 * spawn background threads or depend on {@code CountDownLatch} timeouts.
 */
public final class DirectWorkerExecutorFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private final Deque<Runnable> ioQueue = new ArrayDeque<>();
    private final AtomicInteger executedCount = new AtomicInteger();

    private @Nullable MockedStatic<BazaarUtilsWorkerExecutor> executorMock;
    private @Nullable ScheduledExecutorService sharedMock;
    private boolean deferIo;

    public DirectWorkerExecutorFixture() {
        this(true);
    }

    private DirectWorkerExecutorFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull DirectWorkerExecutorFixture extension() {
        return new DirectWorkerExecutorFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (executorMock != null) return;

        ioQueue.clear();
        executedCount.set(0);

        ExecutorService ioLane = new ConfigurableExecutorService();
        Executor sequentialLane = ioLane::execute;
        Executor marketLane = ioLane::execute;
        ScheduledExecutorService shared = Mockito.mock(
                ScheduledExecutorService.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        Mockito.lenient().doAnswer(invocation -> {
            ioLane.execute(invocation.getArgument(0, Runnable.class));
            return null;
        }).when(shared).execute(Mockito.any(Runnable.class));

        MockedStatic<BazaarUtilsWorkerExecutor> mock = Mockito.mockStatic(
                BazaarUtilsWorkerExecutor.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        this.sharedMock = shared;
        this.executorMock = mock;
        try {
            mock.when(BazaarUtilsWorkerExecutor::io).thenReturn(ioLane);
            mock.when(BazaarUtilsWorkerExecutor::newSequentialIo).thenReturn(sequentialLane);
            mock.when(BazaarUtilsWorkerExecutor::market).thenReturn(marketLane);
            mock.when(BazaarUtilsWorkerExecutor::shared).thenReturn(shared);
        } catch (Throwable failure) {
            close();
            throw failure;
        }
    }

    public @NotNull ScheduledExecutorService sharedMock() {
        if (sharedMock == null) {
            throw new IllegalStateException("DirectWorkerExecutorFixture is not started");
        }

        return sharedMock;
    }

    public @NotNull DirectWorkerExecutorFixture deferIo(boolean deferIo) {
        this.deferIo = deferIo;
        return this;
    }

    public int runIoQueue() {
        int ran = 0;
        while (!ioQueue.isEmpty()) {
            Runnable next = ioQueue.removeFirst();
            next.run();
            executedCount.incrementAndGet();
            ran++;
        }

        return ran;
    }

    public @NotNull DirectWorkerExecutorFixture clearIoQueue() {
        ioQueue.clear();
        return this;
    }

    public int pendingIoCount() {
        return ioQueue.size();
    }

    public int executedCount() {
        return executedCount.get();
    }

    // ── JUnit Callbacks ───────────────────────────────────────────────────

    @Override
    public void beforeEach(ExtensionContext context) {
        deferIo = false;
        start();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        close();
    }

    @Override
    public void close() {
        MockedStatic<BazaarUtilsWorkerExecutor> active = executorMock;
        executorMock = null;
        sharedMock = null;
        deferIo = false;
        ioQueue.clear();
        executedCount.set(0);
        FixtureCleanup.closeSafely(active);
    }

    // ── Internal Types ────────────────────────────────────────────────────

    private final class ConfigurableExecutorService extends AbstractExecutorService {
        private volatile boolean shutdown;

        @Override
        public void shutdown() {
            shutdown = true;
        }

        @Override
        public @NotNull List<Runnable> shutdownNow() {
            shutdown = true;
            var remaining = List.copyOf(ioQueue);
            ioQueue.clear();

            return remaining;
        }

        @Override
        public boolean isShutdown() {
            return shutdown;
        }

        @Override
        public boolean isTerminated() {
            return shutdown && ioQueue.isEmpty();
        }

        @Override
        public boolean awaitTermination(long timeout, @NotNull TimeUnit unit) {
            return isTerminated();
        }

        @Override
        public void execute(@NotNull Runnable command) {
            if (deferIo) {
                ioQueue.addLast(command);
            } else {
                command.run();
                executedCount.incrementAndGet();
            }
        }
    }
}
