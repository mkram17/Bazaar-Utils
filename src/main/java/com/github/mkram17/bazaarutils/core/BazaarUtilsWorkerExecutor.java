package com.github.mkram17.bazaarutils.core;

import com.github.mkram17.bazaarutils.core.lifecycle.OnClientStopping;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import com.google.common.util.concurrent.MoreExecutors;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * Shared background executors for Bazaar Utils:
 * <ul>
 *   <li>{@link #shared()} — single daemon platform thread for scheduled polling tasks
 *       (e.g. {@code BazaarApiFetcher}). Shut down at {@link Priority#HIGHEST}.</li>
 *   <li>{@link #io()} / {@link #newSequentialIo()} — virtual-thread-per-task I/O lane (always daemon)
 *       for update checks, async notification dispatch, and off-heap storage writes.
 *       Intentionally left open during {@link OnClientStopping} so late {@link Priority#FIRST}
 *       shutdown hooks (such as {@code OffHeapFolderStorage}) can still persist and drain final error reports.</li>
 * </ul>
 */
public final class BazaarUtilsWorkerExecutor {
    private static final ScheduledExecutorService SHARED_EXECUTOR = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "BazaarUtils-Worker");
        thread.setDaemon(true);

        return thread;
    });

    private static final ExecutorService IO_EXECUTOR = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("BazaarUtils-IO-", 0).factory()
    );

    @BazaarUtilsBinding(priority = Priority.HIGHEST)
    public static final OnClientStopping ON_STOPPING = ignored -> SHARED_EXECUTOR.shutdown();

    private BazaarUtilsWorkerExecutor() {}

    public static @NotNull ScheduledExecutorService shared() {
        return SHARED_EXECUTOR;
    }

    public static @NotNull ExecutorService io() {
        return IO_EXECUTOR;
    }

    /** Returns a FIFO sequential executor backed by the shared virtual-thread {@link #io()} lane. */
    public static @NotNull Executor newSequentialIo() {
        return MoreExecutors.newSequentialExecutor(IO_EXECUTOR);
    }
}
