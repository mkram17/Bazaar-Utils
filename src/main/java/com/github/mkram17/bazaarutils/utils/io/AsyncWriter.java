package com.github.mkram17.bazaarutils.utils.io;

import com.github.mkram17.bazaarutils.core.BazaarUtilsWorkerExecutor;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Format-agnostic, path-keyed asynchronous writer backed by a {@link FileIO} peer and a
 * per-writer FIFO virtual-thread lane ({@link BazaarUtilsWorkerExecutor#newSequentialIo()})
 * with coalescing debounce on {@link BazaarUtilsWorkerExecutor#shared()}.
 *
 * <p>Callers stage immutable snapshots via {@link #stage(Path, Object)} in O(1) without holding
 * locks across encoding or disk I/O. {@link #readThroughPending(Path)} guarantees
 * read-your-own-writes consistency even while a write is queued or in flight. Format-specific
 * factories live on each {@link FileIO} peer ({@link JsonIO}, {@link MarkdownIO}, {@link YamlIO}).
 */
@NullMarked
public final class AsyncWriter<T> {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(AsyncWriter.class);

    private static final long READ_THROUGH_WAIT_SECONDS = 2L;

    public static final Duration DEFAULT_DEBOUNCE = Duration.ofSeconds(5);

    @FunctionalInterface
    public interface Encoder<T> {
        Optional<String> encode(T value);
    }

    record StagedWrite<T>(long sequence, T value) {}

    private final FileIO io;
    private final Encoder<T> encoder;
    private final Duration debounce;
    private final Executor sequentialLane;
    private final Consumer<Path> onWriteSuccess;
    private final BiConsumer<Path, Exception> onWriteFailure;

    private final AtomicLong nextSequence = new AtomicLong();
    private final ConcurrentHashMap<Path, StagedWrite<T>> pendingSnapshots = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Path, CompletableFuture<@Nullable Void>> pendingWrites = new ConcurrentHashMap<>();

    private final Object debounceLock = new Object();
    private @Nullable ScheduledFuture<?> debounceTask;

    public AsyncWriter(
            FileIO io,
            Encoder<T> encoder,
            Duration debounce,
            Consumer<Path> onWriteSuccess,
            BiConsumer<Path, Exception> onWriteFailure
    ) {
        this.io = io;
        this.encoder = encoder;
        this.debounce = debounce;
        this.sequentialLane = BazaarUtilsWorkerExecutor.newSequentialIo();
        this.onWriteSuccess = onWriteSuccess;
        this.onWriteFailure = onWriteFailure;
    }

    public AsyncWriter(
            FileIO io,
            Encoder<T> encoder,
            Consumer<Path> onWriteSuccess,
            BiConsumer<Path, Exception> onWriteFailure
    ) {
        this(io, encoder, DEFAULT_DEBOUNCE, onWriteSuccess, onWriteFailure);
    }

    /** Returns the backing {@link FileIO} format implementation. */
    public FileIO io() {
        return io;
    }

    /** Stages {@code value} for {@code path} monotonically by sequence and arms a coalesced debounce timer. */
    public void stage(Path path, T value) {
        long sequence = nextSequence.incrementAndGet();
        StagedWrite<T> incoming = new StagedWrite<>(sequence, value);

        pendingSnapshots.merge(
                path,
                incoming,
                (existing, candidate) -> candidate.sequence() > existing.sequence() ? candidate : existing
        );

        armDebounce();
    }

    /** Discards any staged (not yet flushed) snapshot for {@code path}. */
    public void cancel(Path path) {
        pendingSnapshots.remove(path);
    }

    /** Discards all staged (not yet flushed) snapshots and cancels any pending debounce timer. */
    public void cancelAll() {
        cancelDebounce();
        pendingSnapshots.clear();
    }

    /** Returns the currently staged value for {@code path} in O(1) without waiting on disk I/O. */
    public Optional<T> peekPending(Path path) {
        StagedWrite<T> staged = pendingSnapshots.get(path);

        return staged != null ? Optional.of(staged.value()) : Optional.empty();
    }

    /**
     * Read-your-own-writes barrier: returns the staged snapshot in 0 ms when present,
     * otherwise awaits any in-flight write for {@code path} (bounded to 2 s) before
     * returning empty so the caller may safely read from disk.
     */
    public Optional<T> readThroughPending(Path path) {
        StagedWrite<T> staged = pendingSnapshots.get(path);
        if (staged != null) return Optional.of(staged.value());

        CompletableFuture<@Nullable Void> inFlight = pendingWrites.get(path);
        if (inFlight != null) {
            awaitBounded(inFlight, TimeUnit.SECONDS.toNanos(READ_THROUGH_WAIT_SECONDS), "read-through " + path);

            StagedWrite<T> afterWait = pendingSnapshots.get(path);
            if (afterWait != null) return Optional.of(afterWait.value());
        }

        return Optional.empty();
    }

    /** Flushes the latest staged snapshot for {@code path} asynchronously on the sequential I/O lane. */
    public CompletableFuture<@Nullable Void> flushPath(Path path) {
        if (!pendingSnapshots.containsKey(path)) {
            CompletableFuture<@Nullable Void> inFlight = pendingWrites.get(path);

            return inFlight != null ? inFlight : CompletableFuture.completedFuture(null);
        }

        CompletableFuture<@Nullable Void> writeFuture = new CompletableFuture<>();
        pendingWrites.put(path, writeFuture);

        try {
            sequentialLane.execute(() -> {
                try {
                    writeStagedNow(path);
                } finally {
                    writeFuture.complete(null);
                    pendingWrites.remove(path, writeFuture);
                }
            });
        } catch (RejectedExecutionException rejected) {
            writeFuture.complete(null);
            pendingWrites.remove(path, writeFuture);
            onWriteFailure.accept(path, rejected);
        }

        return writeFuture;
    }

    /** Flushes every currently staged path asynchronously on the sequential I/O lane. */
    public CompletableFuture<@Nullable Void> flushAllAsync() {
        Set<Path> paths = Set.copyOf(pendingSnapshots.keySet());
        if (paths.isEmpty()) return CompletableFuture.completedFuture(null);

        List<CompletableFuture<@Nullable Void>> futures = new ArrayList<>(paths.size());
        for (Path path : paths) {
            futures.add(flushPath(path));
        }

        return CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new));
    }

    /** Clears any staged snapshot for {@code path} and deletes the file on the sequential I/O lane. */
    public CompletableFuture<@Nullable Void> delete(Path path) {
        pendingSnapshots.remove(path);

        CompletableFuture<@Nullable Void> deleteFuture = new CompletableFuture<>();
        pendingWrites.put(path, deleteFuture);

        try {
            sequentialLane.execute(() -> {
                try {
                    Files.deleteIfExists(path);
                } catch (Exception exception) {
                    onWriteFailure.accept(path, exception);
                } finally {
                    deleteFuture.complete(null);
                    pendingWrites.remove(path, deleteFuture);
                }
            });
        } catch (RejectedExecutionException rejected) {
            deleteFuture.complete(null);
            pendingWrites.remove(path, deleteFuture);
            onWriteFailure.accept(path, rejected);
        }

        return deleteFuture;
    }

    /**
     * Synchronously drains all staged snapshots and in-flight writes within {@code timeout}.
     * Safe to invoke during client shutdown ({@code OnClientStopping} {@code Priority.NORMAL}).
     */
    public void drainSync(Duration timeout) {
        cancelDebounce();

        long deadlineNanos = System.nanoTime() + Math.max(1L, timeout.toNanos());
        long lastObservedSeq = -1L;

        while (true) {
            long currentSeq = nextSequence.get();
            if (!pendingSnapshots.isEmpty() && currentSeq != lastObservedSeq) {
                lastObservedSeq = currentSeq;
                CompletableFuture<@Nullable Void> batch = flushAllAsync();
                if (!awaitBounded(batch, remainingNanos(deadlineNanos), "draining staged writes")) return;
            }

            if (!pendingWrites.isEmpty()) {
                CompletableFuture<?>[] inFlight = pendingWrites.values().toArray(CompletableFuture[]::new);
                if (!awaitBounded(CompletableFuture.allOf(inFlight), remainingNanos(deadlineNanos), "awaiting in-flight writes")) {
                    return;
                }
            }

            try {
                if (!awaitBounded(
                        CompletableFuture.runAsync(() -> {}, sequentialLane),
                        remainingNanos(deadlineNanos),
                        "draining sequential lane")) {
                    return;
                }
            } catch (RejectedExecutionException ignored) {
                return;
            }

            if (pendingSnapshots.isEmpty() || nextSequence.get() == lastObservedSeq || System.nanoTime() >= deadlineNanos) {
                return;
            }
        }
    }

    // ── Internals ─────────────────────────────────────────────────────────────

    private void armDebounce() {
        synchronized (debounceLock) {
            if (debounceTask != null) return;

            try {
                debounceTask = BazaarUtilsWorkerExecutor.shared().schedule(() -> {
                    synchronized (debounceLock) {
                        debounceTask = null;
                    }

                    flushAllAsync();
                }, debounce.toMillis(), TimeUnit.MILLISECONDS);
            } catch (RejectedExecutionException ignored) {
                debounceTask = null;
            }
        }
    }

    private void cancelDebounce() {
        ScheduledFuture<?> scheduled;

        synchronized (debounceLock) {
            scheduled = debounceTask;
            debounceTask = null;
        }

        if (scheduled != null) {
            scheduled.cancel(false);
        }
    }

    private void writeStagedNow(Path path) {
        StagedWrite<T> staged = pendingSnapshots.get(path);
        if (staged == null) return;

        try {
            Optional<String> encoded = encoder.encode(staged.value());
            if (encoded.isEmpty()) {
                onWriteFailure.accept(
                        path,
                        new IllegalStateException(
                                "Failed to encode " + io.format().extension() + " payload for " + path.getFileName()));

                return;
            }

            io.writeAtomic(path, encoded.get());
            pendingSnapshots.remove(path, staged);
            onWriteSuccess.accept(path);
        } catch (Exception exception) {
            onWriteFailure.accept(path, exception);
        }
    }

    private static long remainingNanos(long deadlineNanos) {
        return Math.max(1L, deadlineNanos - System.nanoTime());
    }

    private static boolean awaitBounded(CompletableFuture<?> future, long timeoutNanos, String action) {
        try {
            future.get(timeoutNanos, TimeUnit.NANOSECONDS);

            return true;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            LOG.debug("Interrupted while {}", action, exception);

            return false;
        } catch (TimeoutException | ExecutionException exception) {
            LOG.debug("Failed while {}", action, exception);

            return false;
        }
    }
}
