package com.github.mkram17.bazaarutils.utils.storage;

import com.github.mkram17.bazaarutils.core.BazaarUtilsWorkerExecutor;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.lifecycle.FlushableIO;
import com.github.mkram17.bazaarutils.core.lifecycle.OnClientStopping;
import com.github.mkram17.bazaarutils.utils.io.FileIO;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Off-heap, folder-backed storage whose entry contents live on disk while only bounded
 * metadata indices stay in memory.
 *
 * <p>All disk operations (startup sweep/index, writes, evictions, and clears) run sequentially
 * via a per-instance FIFO executor backed by the shared virtual-thread I/O lane so startup
 * housekeeping never races with concurrent writes, and {@code pendingWrites} is registered before
 * any entry becomes visible in the index.
 */
@NullMarked
public final class OffHeapFolderStorage<E extends OffHeapFolderStorage.Entry> implements FlushableIO {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OffHeapFolderStorage.class);
    private static final long PENDING_IO_WAIT_SECONDS = 2L;
    private static final Set<OffHeapFolderStorage<?>> PERSISTENT_INSTANCES = ConcurrentHashMap.newKeySet();

    /**
     * Highest-priority shutdown listener so {@link OnClientStopping.Dispatcher}'s reverse-order
     * shutdown drains persistent off-heap folders strictly last with {@code captureShutdownErrors = false}.
     */
    @FlushableIO.Managed(priority = Priority.FIRST)
    public static final FlushableIO ON_STOPPING =
            FlushableIO.of("off-heap-storage", false, OffHeapFolderStorage::flushAllPersistent);

    public interface Entry {
        String id();

        long storedAtMs();

        Path filePath();

        default FileIO.Format format() {
            return FileIO.Format.fromPath(filePath()).orElse(FileIO.Format.MARKDOWN);
        }
    }

    @FunctionalInterface
    public interface PersistedFileParser<E extends Entry> {
        @Nullable E parse(Path filePath);
    }

    /** Algebraic persistence mode replacing nullable parser mode flags. */
    public sealed interface PersistenceMode<E extends Entry>
            permits PersistenceMode.Ephemeral, PersistenceMode.Persistent {
        record Ephemeral<E extends Entry>() implements PersistenceMode<E> {}

        record Persistent<E extends Entry>(
                FileIO.Format format,
                PersistedFileParser<E> parser
        ) implements PersistenceMode<E> {}
    }

    private final String label;
    private final Path directory;
    private final StoragePolicy.RetentionPolicy.Bounded retention;
    private final int capacity;
    private final PersistenceMode<E> mode;
    private final Executor executor;

    private final Object initLock = new Object();
    private volatile boolean initialized;

    private final Object indexLock = new Object();
    private final LinkedHashMap<String, E> index;
    private final ConcurrentHashMap<String, CompletableFuture<Boolean>> pendingWrites = new ConcurrentHashMap<>();

    private OffHeapFolderStorage(
            String label,
            Path directory,
            StoragePolicy.RetentionPolicy.Bounded retention,
            PersistenceMode<E> mode
    ) {
        this.label = label;
        this.directory = directory;
        this.retention = retention;
        this.capacity = retention.maxEntriesInt();
        this.mode = mode;
        this.index = new LinkedHashMap<>(capacity + 1, 0.75f, false);
        this.executor = BazaarUtilsWorkerExecutor.newSequentialIo();
        if (mode instanceof PersistenceMode.Persistent<E>) {
            PERSISTENT_INSTANCES.add(this);
        }
    }

    @Override
    public String ioName() {
        return label;
    }

    @Override
    public boolean captureShutdownErrors() {
        return false;
    }

    /** Synchronously flushes every persistent {@link OffHeapFolderStorage} instance within a bounded timeout. */
    public static void flushAllPersistent() {
        for (var instance : List.copyOf(PERSISTENT_INSTANCES)) {
            instance.flush();
        }
    }

    public static <E extends Entry> OffHeapFolderStorage<E> ephemeral(
            String label,
            Path directory,
            int capacity
    ) {
        return ephemeral(label, directory, StoragePolicy.RetentionPolicy.bounded(capacity));
    }

    public static <E extends Entry> OffHeapFolderStorage<E> ephemeral(
            String label,
            Path directory,
            StoragePolicy.RetentionPolicy.Bounded retention
    ) {
        return new OffHeapFolderStorage<>(label, directory, retention, new PersistenceMode.Ephemeral<>());
    }

    public static <E extends Entry> OffHeapFolderStorage<E> persistent(
            String label,
            Path directory,
            int capacity,
            FileIO.Format format,
            PersistedFileParser<E> parser
    ) {
        return persistent(label, directory, StoragePolicy.RetentionPolicy.bounded(capacity), format, parser);
    }

    public static <E extends Entry> OffHeapFolderStorage<E> persistent(
            String label,
            Path directory,
            StoragePolicy.RetentionPolicy.Bounded retention,
            FileIO.Format format,
            PersistedFileParser<E> parser
    ) {
        return new OffHeapFolderStorage<>(label, directory, retention, new PersistenceMode.Persistent<>(format, parser));
    }

    public StoragePolicy.RetentionPolicy.Bounded retention() {
        return retention;
    }

    public Path directory() {
        return directory;
    }

    /** Queues startup sweeping or persisted-file indexing onto the serial writer once. */
    public void initialize() {
        if (initialized) return;

        synchronized (initLock) {
            if (initialized) return;
            initialized = true;
            executor.execute(() -> {
                switch (mode) {
                    case PersistenceMode.Ephemeral<E> ignored -> sweepStaleFiles();
                    case PersistenceMode.Persistent<E> persistent -> indexPersistedFiles(persistent);
                }
            });
        }
    }

    public boolean containsId(String id) {
        synchronized (indexLock) {
            return index.containsKey(id);
        }
    }

    public E store(E entry, String content) {
        initialize();

        CompletableFuture<Boolean> writeFuture = new CompletableFuture<>();
        E previous;
        List<Path> evictedPaths;
        synchronized (indexLock) {
            // Register pendingWrites before exposing entry in index so get() -> readContent() always observes it.
            pendingWrites.put(entry.id(), writeFuture);
            previous = index.put(entry.id(), entry);
            List<Path> overflow = collectOverflowEvictions();
            if (previous != null && !previous.filePath().equals(entry.filePath())) {
                List<Path> combined = new ArrayList<>(overflow.size() + 1);
                combined.addAll(overflow);
                combined.add(previous.filePath());
                evictedPaths = combined;
            } else {
                evictedPaths = overflow;
            }
        }

        try {
            executor.execute(() -> {
                boolean written = false;
                try {
                    written = writeEntryIfActive(entry, content);
                    evictedPaths.forEach(FileIO::deleteQuietly);
                } finally {
                    writeFuture.complete(written);
                    pendingWrites.remove(entry.id(), writeFuture);
                }
            });
        } catch (RuntimeException submissionFailure) {
            synchronized (indexLock) {
                if (index.get(entry.id()) == entry) {
                    if (previous != null) {
                        index.put(entry.id(), previous);
                    } else {
                        index.remove(entry.id(), entry);
                    }
                }
            }

            writeFuture.complete(false);
            pendingWrites.remove(entry.id(), writeFuture);

            throw submissionFailure;
        }

        return entry;
    }

    public Optional<E> get(String id) {
        initialize();
        synchronized (indexLock) {
            return Optional.ofNullable(index.get(id));
        }
    }

    public Optional<E> latest() {
        initialize();
        synchronized (indexLock) {
            var last = index.lastEntry();
            return last == null ? Optional.empty() : Optional.of(last.getValue());
        }
    }

    public List<E> recentNewestFirst() {
        initialize();
        synchronized (indexLock) {
            List<E> result = new ArrayList<>(index.values());
            result.sort(Comparator.comparingLong(Entry::storedAtMs).reversed());

            return List.copyOf(result);
        }
    }

    public Optional<String> readContent(E entry) {
        CompletableFuture<Boolean> pendingWrite = pendingWrites.get(entry.id());
        if (pendingWrite != null) {
            try {
                Boolean written = pendingWrite.get(PENDING_IO_WAIT_SECONDS, TimeUnit.SECONDS);
                if (!Boolean.TRUE.equals(written)) return Optional.empty();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                LOG.warn("Interrupted while waiting for {} {} to finish writing", label, entry.id(), exception);

                return Optional.empty();
            } catch (TimeoutException exception) {
                LOG.warn("Timed out waiting for {} {} to finish writing", label, entry.id(), exception);
                return Optional.empty();
            } catch (ExecutionException exception) {
                Throwable cause = exception.getCause() != null ? exception.getCause() : exception;
                LOG.warn("Failed while writing {} {}", label, entry.id(), cause);

                return Optional.empty();
            }
        }

        return entry.format().io().readString(entry.filePath());
    }

    /** Synchronously waits for queued I/O and in-flight writes to finish on disk within a bounded timeout. */
    @Override
    public void flush() {
        if (!initialized && pendingWrites.isEmpty()) return;

        long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(PENDING_IO_WAIT_SECONDS);
        while (true) {
            if (!pendingWrites.isEmpty()) {
                var inFlight = pendingWrites.values().toArray(new CompletableFuture<?>[0]);
                if (!awaitBounded(CompletableFuture.allOf(inFlight), remainingNanos(deadlineNanos), "flushing pending writes")) {
                    return;
                }
            }

            try {
                if (!awaitBounded(CompletableFuture.runAsync(() -> {}, executor), remainingNanos(deadlineNanos), "draining I/O queue")) {
                    return;
                }
            } catch (RejectedExecutionException ignored) {
                return;
            }

            if (pendingWrites.isEmpty() || System.nanoTime() >= deadlineNanos) {
                return;
            }
        }
    }

    /** Clears the index and synchronously removes backing files on the serial I/O thread. */
    public void clear() {
        List<Path> indexedPaths;
        synchronized (indexLock) {
            indexedPaths = index.values().stream()
                    .map(Entry::filePath)
                    .toList();
            index.clear();
        }

        try {
            awaitBounded(
                    CompletableFuture.runAsync(() -> clearDiskFiles(indexedPaths), executor),
                    TimeUnit.SECONDS.toNanos(PENDING_IO_WAIT_SECONDS),
                    "clearing files in " + directory);
        } catch (RejectedExecutionException ignored) {
            LOG.debug("Skipping async clear for {} because executor is shut down", label);
        }
    }

    private static long remainingNanos(long deadlineNanos) {
        return Math.max(1L, deadlineNanos - System.nanoTime());
    }

    private boolean awaitBounded(CompletableFuture<?> future, long timeoutNanos, String action) {
        try {
            future.get(timeoutNanos, TimeUnit.NANOSECONDS);
            return true;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            LOG.debug("Interrupted while {} in {} ({})", action, label, directory, exception);

            return false;
        } catch (TimeoutException | ExecutionException exception) {
            LOG.debug("Failed while {} in {} ({})", action, label, directory, exception);
            return false;
        }
    }

    private boolean writeEntryIfActive(E entry, String content) {
        synchronized (indexLock) {
            if (index.get(entry.id()) != entry) {
                return false;
            }
        }

        try {
            entry.format().io().writeAtomic(entry.filePath(), content);
            return true;
        } catch (IOException exception) {
            LOG.warn("Failed to persist {} {} to {}", label, entry.id(), entry.filePath(), exception);
            synchronized (indexLock) {
                index.remove(entry.id(), entry);
            }

            return false;
        }
    }

    private void clearDiskFiles(List<Path> indexedPaths) {
        indexedPaths.forEach(FileIO::deleteQuietly);

        if (Files.isDirectory(directory)) {
            try (Stream<Path> files = Files.list(directory)) {
                files.filter(Files::isRegularFile).forEach(FileIO::deleteQuietly);
            } catch (IOException exception) {
                LOG.debug("Failed to clear {} directory {}", label, directory, exception);
            }
        }
    }

    private void sweepStaleFiles() {
        Set<Path> activeFiles;
        synchronized (indexLock) {
            activeFiles = index.values().stream()
                    .map(Entry::filePath)
                    .collect(Collectors.toUnmodifiableSet());
        }

        if (Files.isDirectory(directory)) {
            try (Stream<Path> files = Files.list(directory)) {
                files.filter(path -> Files.isRegularFile(path) && !activeFiles.contains(path))
                        .forEach(FileIO::deleteQuietly);
            } catch (IOException exception) {
                LOG.debug("Failed to sweep stale {} files in {}", label, directory, exception);
            }
        }
    }

    private void indexPersistedFiles(PersistenceMode.Persistent<E> persistent) {
        if (!Files.isDirectory(directory)) return;

        List<Path> existingFiles;
        try (Stream<Path> files = Files.list(directory)) {
            existingFiles = files
                    .filter(Files::isRegularFile)
                    .filter(persistent.format()::matches)
                    .toList();
        } catch (IOException exception) {
            LOG.debug("Failed to index persisted {} files in {}", label, directory, exception);
            return;
        }

        List<E> parsedEntries = new ArrayList<>(existingFiles.size());
        for (Path filePath : existingFiles) {
            E parsed = persistent.parser().parse(filePath);
            if (parsed != null) {
                parsedEntries.add(parsed);
            }
        }

        parsedEntries.sort(Comparator.comparingLong(Entry::storedAtMs).thenComparing(Entry::id));

        List<Path> evictedPaths;
        synchronized (indexLock) {
            LinkedHashMap<String, E> liveInSession = new LinkedHashMap<>(index);
            index.clear();

            for (E parsed : parsedEntries) {
                if (!liveInSession.containsKey(parsed.id())) {
                    index.put(parsed.id(), parsed);
                }
            }

            index.putAll(liveInSession);
            evictedPaths = collectOverflowEvictions();
        }

        evictedPaths.forEach(FileIO::deleteQuietly);
    }

    private List<Path> collectOverflowEvictions() {
        List<Path> evicted = new ArrayList<>();

        while (index.size() > capacity) {
            var eldest = index.pollFirstEntry();
            if (eldest == null) break;
            evicted.add(eldest.getValue().filePath());
        }

        return evicted;
    }
}
