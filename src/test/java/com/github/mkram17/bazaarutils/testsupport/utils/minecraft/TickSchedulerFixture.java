package com.github.mkram17.bazaarutils.testsupport.utils.minecraft;

import com.github.mkram17.bazaarutils.utils.minecraft.TickScheduler;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.exceptions.base.MockitoException;
import org.mockito.quality.Strictness;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;

/**
 * Dual-mode fixture capturing {@link TickScheduler#schedule(int, Runnable)} calls for
 * deterministic tick progression and immediate draining without a live Minecraft client loop.
 */
public final class TickSchedulerFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private static final int MAX_RUN_ALL_ITERATIONS = 10_000;

    private final List<Entry> tasks = new ArrayList<>();
    private @Nullable MockedStatic<TickScheduler> tickSchedulerMock;

    public TickSchedulerFixture() {
        this(true);
    }

    private TickSchedulerFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull TickSchedulerFixture extension() {
        return new TickSchedulerFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (tickSchedulerMock != null) {
            throw new IllegalStateException("TickSchedulerFixture is already started");
        }

        tasks.clear();

        MockedStatic<TickScheduler> mock;
        try {
            mock = Mockito.mockStatic(
                    TickScheduler.class,
                    Mockito.withSettings().strictness(Strictness.LENIENT));
        } catch (MockitoException exception) {
            throw new IllegalStateException(
                    "TickScheduler static mock is already active on this thread", exception);
        }

        try {
            mock.when(() -> TickScheduler.schedule(anyInt(), any(Runnable.class))).thenAnswer(invocation -> {
                int ticks = invocation.getArgument(0, Integer.class);
                Runnable action = Objects.requireNonNull(
                        invocation.getArgument(1, Runnable.class),
                        "TickScheduler task action must not be null");
                tasks.add(new Entry(ticks, action));

                return null;
            });
            this.tickSchedulerMock = mock;
        } catch (Throwable failure) {
            if (!mock.isClosed()) {
                mock.close();
            }

            close();

            throw failure;
        }
    }

    public int pendingCount() {
        return tasks.size();
    }

    public @NotNull List<ScheduledTask> pending() {
        return tasks.stream()
                .map(entry -> new ScheduledTask(entry.remainingTicks, entry.action))
                .toList();
    }

    public @NotNull TickSchedulerFixture clear() {
        tasks.clear();
        return this;
    }

    /**
     * Decrements every queued task's remaining tick count by 1 and executes all tasks reaching
     * {@code <= 0} in FIFO order.
     */
    public @NotNull TickSchedulerFixture tick() {
        if (tasks.isEmpty()) {
            return this;
        }

        List<Runnable> due = null;
        Iterator<Entry> iterator = tasks.iterator();
        while (iterator.hasNext()) {
            Entry entry = iterator.next();
            entry.remainingTicks--;
            if (entry.remainingTicks <= 0) {
                if (due == null) {
                    due = new ArrayList<>();
                }

                due.add(entry.action);
                iterator.remove();
            }
        }

        if (due != null) {
            for (Runnable action : due) {
                action.run();
            }
        }

        return this;
    }

    public @NotNull TickSchedulerFixture tick(int count) {
        if (count < 0) {
            throw new IllegalArgumentException("Tick count must be non-negative: " + count);
        }

        for (int i = 0; i < count; i++) {
            tick();
        }

        return this;
    }

    /** Immediately runs the oldest pending task regardless of its remaining tick delay. */
    public @NotNull TickSchedulerFixture runNext() {
        if (!tasks.isEmpty()) {
            tasks.removeFirst().action.run();
        }

        return this;
    }

    /**
     * Immediately drains all pending tasks (including tasks newly scheduled during execution)
     * regardless of remaining tick delay, failing fast on runaway rescheduling loops.
     */
    public @NotNull TickSchedulerFixture runAll() {
        int executed = 0;
        while (!tasks.isEmpty()) {
            if (++executed > MAX_RUN_ALL_ITERATIONS) {
                throw new IllegalStateException(
                        "TickSchedulerFixture.runAll() exceeded " + MAX_RUN_ALL_ITERATIONS
                                + " tasks (possible infinite reschedule loop)");
            }

            tasks.removeFirst().action.run();
        }

        return this;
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
        MockedStatic<TickScheduler> activeMock = tickSchedulerMock;
        tickSchedulerMock = null;
        tasks.clear();
        if (activeMock != null && !activeMock.isClosed()) {
            activeMock.close();
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    public record ScheduledTask(int remainingTicks, @NotNull Runnable action) {}

    private static final class Entry {
        private int remainingTicks;
        private final @NotNull Runnable action;

        private Entry(int remainingTicks, @NotNull Runnable action) {
            this.remainingTicks = remainingTicks;
            this.action = action;
        }
    }
}
