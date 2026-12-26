package com.github.mkram17.bazaarutils.utils.storage;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.lifecycle.OnClientStopping;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsWorkerExecutor;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import net.fabricmc.loader.api.FabricLoader;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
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
public final class OffHeapFolderStorage<E extends OffHeapFolderStorage.Entry> {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OffHeapFolderStorage.class);
    private static final long PENDING_IO_WAIT_SECONDS = 2L;
    private static final Set<OffHeapFolderStorage<?>> PERSISTENT_INSTANCES = ConcurrentHashMap.newKeySet();

    /**
     * Highest-priority shutdown listener so {@link OnClientStopping.Dispatcher}'s reverse-order
     * shutdown drains persistent off-heap folders strictly last with {@code captureReport = false}.
     */
    @BazaarUtilsBinding(priority = Priority.FIRST)
    public static final OnClientStopping ON_STOPPING = ignored -> JsonStorageIO.flushSafely(LOG, "OffHeapFolderStorage", OffHeapFolderStorage::flushAllPersistent, false);

    public interface Entry {
        @NotNull String id();

        long storedAtMs();

        @NotNull Path filePath();
    }

    @FunctionalInterface
    public interface PersistedFileParser<E extends Entry> {
        @Nullable E parse(@NotNull Path filePath);
    }

    private final String label;
    private final Path directory;
    private final int capacity;
    @Nullable private final PersistedFileParser<E> persistedFileParser;
    private final Executor executor;

    private final Object initLock = new Object();
    private volatile boolean initialized;

    private final Object indexLock = new Object();
    private final LinkedHashMap<String, E> index;
    private final ConcurrentHashMap<String, CompletableFuture<Boolean>> pendingWrites = new ConcurrentHashMap<>();

    private OffHeapFolderStorage(
            @NotNull String label,
            @NotNull Path directory,
            int capacity,
            @Nullable PersistedFileParser<E> persistedFileParser
    ) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Folder storage capacity must be positive: " + capacity);
        }
        this.label = label;
        this.directory = directory;
        this.capacity = capacity;
        this.persistedFileParser = persistedFileParser;
        this.index = new LinkedHashMap<>(capacity + 1, 0.75f, false);
        this.executor = BazaarUtilsWorkerExecutor.newSequentialIo();
        if (persistedFileParser != null) {
            PERSISTENT_INSTANCES.add(this);
        }
    }

    /** Synchronously flushes every persistent {@link OffHeapFolderStorage} instance within a bounded timeout. */
    public static void flushAllPersistent() {
        for (var instance : List.copyOf(PERSISTENT_INSTANCES)) {
            instance.flush();
        }
    }

    public static <E extends Entry> @NotNull OffHeapFolderStorage<E> ephemeral(
            @NotNull String label,
            @NotNull Path directory,
            int capacity
    ) {
        return new OffHeapFolderStorage<>(label, directory, capacity, null);
    }

    public static <E extends Entry> @NotNull OffHeapFolderStorage<E> persistent(
            @NotNull String label,
            @NotNull Path directory,
            int capacity,
            @NotNull PersistedFileParser<E> persistedFileParser
    ) {
        return new OffHeapFolderStorage<>(label, directory, capacity, persistedFileParser);
    }

    public static @NotNull Path modConfigDir() {
        try {
            return FabricLoader.getInstance().getConfigDir().resolve(BazaarUtils.MOD_ID);
        } catch (IllegalStateException | LinkageError ignored) {
            return Path.of(System.getProperty("java.io.tmpdir"), BazaarUtils.MOD_ID);
        }
    }

    public static @NotNull String sanitizeFilenameSegment(@Nullable String raw, @NotNull String fallback) {
        if (raw == null || raw.isBlank()) return fallback;

        String cleaned = raw.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]+", "-");
        cleaned = cleaned.replaceAll("^-+|-+$", "");

        return cleaned.isEmpty() ? fallback : cleaned;
    }

    public static long lastModifiedSafe(@NotNull Path path) {
        try {
            return Files.getLastModifiedTime(path).toMillis();
        } catch (IOException ignored) {
            return 0L;
        }
    }

    public static long fileSizeSafe(@NotNull Path path) {
        try {
            return Files.size(path);
        } catch (IOException ignored) {
            return 0L;
        }
    }

    public static void deleteQuietly(@NotNull Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException exception) {
            LOG.debug("Failed to delete stored file {}", path, exception);
        }
    }

    public @NotNull Path directory() {
        return directory;
    }

    /** Queues startup sweeping or persisted-file indexing onto the serial writer once. */
    public void initialize() {
        if (initialized) return;

        synchronized (initLock) {
            if (initialized) return;
            initialized = true;
            executor.execute(persistedFileParser == null ? this::sweepStaleFiles : this::indexPersistedFiles);
        }
    }

    public boolean containsId(@NotNull String id) {
        synchronized (indexLock) {
            return index.containsKey(id);
        }
    }

    public @NotNull E store(@NotNull E entry, @NotNull String content) {
        initialize();

        CompletableFuture<Boolean> writeFuture = new CompletableFuture<>();
        List<Path> evictedPaths;
        synchronized (indexLock) {
            // Register pendingWrites before exposing entry in index so get() -> readContent() always observes it.
            pendingWrites.put(entry.id(), writeFuture);
            E previous = index.put(entry.id(), entry);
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
                    evictedPaths.forEach(OffHeapFolderStorage::deleteQuietly);
                } finally {
                    writeFuture.complete(written);
                    pendingWrites.remove(entry.id(), writeFuture);
                }
            });
        } catch (RuntimeException submissionFailure) {
            writeFuture.complete(false);
            pendingWrites.remove(entry.id(), writeFuture);
            throw submissionFailure;
        }

        return entry;
    }

    public @NotNull Optional<E> get(@NotNull String id) {
        initialize();
        synchronized (indexLock) {
            return Optional.ofNullable(index.get(id));
        }
    }

    public @NotNull Optional<E> latest() {
        initialize();
        synchronized (indexLock) {
            var last = index.lastEntry();
            return last == null ? Optional.empty() : Optional.of(last.getValue());
        }
    }

    public @NotNull List<E> recentNewestFirst() {
        initialize();
        synchronized (indexLock) {
            List<E> result = new ArrayList<>(index.values());
            result.sort(Comparator.comparingLong(Entry::storedAtMs).reversed());
            return List.copyOf(result);
        }
    }

    public @NotNull Optional<String> readContent(@NotNull E entry) {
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

        try {
            if (!Files.isRegularFile(entry.filePath())) {
                return Optional.empty();
            }
            return Optional.of(Files.readString(entry.filePath(), StandardCharsets.UTF_8));
        } catch (IOException exception) {
            LOG.warn("Failed to read {} {} from {}", label, entry.id(), entry.filePath(), exception);
            return Optional.empty();
        }
    }

    /** Synchronously waits for queued I/O and in-flight writes to finish on disk within a bounded timeout. */
    public void flush() {
        if (!initialized && pendingWrites.isEmpty()) return;

        long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(PENDING_IO_WAIT_SECONDS);
        while (true) {
            if (!pendingWrites.isEmpty()) {
                var inFlight = pendingWrites.values().toArray(CompletableFuture[]::new);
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

        awaitBounded(
                CompletableFuture.runAsync(() -> clearDiskFiles(indexedPaths), executor),
                TimeUnit.SECONDS.toNanos(PENDING_IO_WAIT_SECONDS),
                "clearing files in " + directory);
    }

    private static long remainingNanos(long deadlineNanos) {
        return Math.max(1L, deadlineNanos - System.nanoTime());
    }

    private boolean awaitBounded(@NotNull CompletableFuture<?> future, long timeoutNanos, @NotNull String action) {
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

    private boolean writeEntryIfActive(@NotNull E entry, @NotNull String content) {
        synchronized (indexLock) {
            if (index.get(entry.id()) != entry) {
                return false;
            }
        }

        try {
            JsonStorageIO.writeStringAtomic(entry.filePath(), content);
            return true;
        } catch (IOException exception) {
            LOG.warn("Failed to persist {} {} to {}", label, entry.id(), entry.filePath(), exception);
            synchronized (indexLock) {
                index.remove(entry.id(), entry);
            }
            return false;
        }
    }

    private void clearDiskFiles(@NotNull List<Path> indexedPaths) {
        indexedPaths.forEach(OffHeapFolderStorage::deleteQuietly);

        if (Files.isDirectory(directory)) {
            try (Stream<Path> files = Files.list(directory)) {
                files.filter(Files::isRegularFile).forEach(OffHeapFolderStorage::deleteQuietly);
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
                        .forEach(OffHeapFolderStorage::deleteQuietly);
            } catch (IOException exception) {
                LOG.debug("Failed to sweep stale {} files in {}", label, directory, exception);
            }
        }
    }

    private void indexPersistedFiles() {
        if (persistedFileParser == null || !Files.isDirectory(directory)) return;

        List<Path> existingFiles;
        try (Stream<Path> files = Files.list(directory)) {
            existingFiles = files
                    .filter(Files::isRegularFile)
                    .toList();
        } catch (IOException exception) {
            LOG.debug("Failed to index persisted {} files in {}", label, directory, exception);
            return;
        }

        List<E> parsedEntries = new ArrayList<>(existingFiles.size());
        for (Path filePath : existingFiles) {
            E parsed = persistedFileParser.parse(filePath);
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

        evictedPaths.forEach(OffHeapFolderStorage::deleteQuietly);
    }

    private @NotNull List<Path> collectOverflowEvictions() {
        List<Path> evicted = new ArrayList<>();

        while (index.size() > capacity) {
            var eldest = index.pollFirstEntry();
            if (eldest == null) break;
            evicted.add(eldest.getValue().filePath());
        }

        return evicted;
    }
}
