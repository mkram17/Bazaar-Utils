package com.github.mkram17.bazaarutils.utils.storage.profile;

import com.github.mkram17.bazaarutils.core.BazaarUtilsWorkerExecutor;
import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.core.lifecycle.FlushableIO;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.io.AsyncWriter;
import com.github.mkram17.bazaarutils.utils.io.FileIO;
import com.github.mkram17.bazaarutils.utils.io.JsonIO;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.github.mkram17.bazaarutils.utils.storage.DataStorage;
import com.github.mkram17.bazaarutils.utils.storage.StoragePolicy;

import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import com.google.common.cache.RemovalCause;
import com.google.common.cache.RemovalListener;
import com.google.common.util.concurrent.Striped;
import com.mojang.serialization.Codec;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.Lock;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Generic per-(player, profile) storage engine backed by a Guava {@link LoadingCache} and
 * {@link AsyncWriter} with one JSON file per identity on disk.
 *
 * <p>Reads are cache-first, falling through {@link AsyncWriter#readThroughPending(Path)}
 * before touching disk so evicted dirty entries never lose state. Writes stage immutable
 * references in O(1) into {@link AsyncWriter} without holding locks during JSON encoding
 * or disk I/O, and drain synchronously on client shutdown via {@link #ON_STOPPING}.
 *
 * <p>Each file records its own schema version and is migrated forward one step at a time on
 * load via {@link JsonIO#readAndMigrate}. Corrupted or future-version files are handled per
 * {@link StoragePolicy.CorruptionPolicy}.
 */
@NullMarked
public final class PagedProfileStorage<T> implements FlushableIO {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(PagedProfileStorage.class);

    private static final ErrorSource.Scope ERRORS = ErrorSource.scopeIds("storage/profile/paged", DebugDumpTopic.id("data/profile"));

    private static final Duration DRAIN_TIMEOUT = Duration.ofSeconds(5);

    private static final Set<PagedProfileStorage<?>> INSTANCES = ConcurrentHashMap.newKeySet();

    @FlushableIO.Managed
    public static final FlushableIO ON_STOPPING = FlushableIO.of("PagedProfileStorage", PagedProfileStorage::flushAll);

    private final GenerationKeyed.Counter generation = GenerationKeyed.counter();

    private final int version;
    private final String fileName;
    private final Supplier<T> defaultValue;
    private final Function<Integer, Codec<T>> codec;
    private final StoragePolicy policy;

    private final AsyncWriter<T> writer;

    private final LoadingCache<ProfileIdentity, T> cache;

    private final Set<ProfileIdentity> knownIdentities = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<ProfileIdentity, CompletableFuture<@Nullable Void>> inflightPrefetches = new ConcurrentHashMap<>();

    private final Striped<Lock> locks = Striped.lock(64);

    /**
     * @param version      current schema version; {@code codec} must be able to decode
     *                     every version from the oldest file still on disk up through this one
     * @param fileName     the JSON file name (without extension) written under each
     *                     identity's own directory
     * @param defaultValue supplies a fresh value for an identity with no persisted file, or
     *                     one that failed to load under quarantine policy
     * @param codec        the {@link Codec} for a given schema version, used both to read
     *                     an existing file at its recorded version and to write at {@code version}
     * @param policy       retention, load timing, and corruption handling for this instance
     */
    public PagedProfileStorage(
            int version,
            String fileName,
            Supplier<T> defaultValue,
            Function<Integer, Codec<T>> codec,
            StoragePolicy policy
    ) {
        this.version = version;
        this.fileName = fileName;
        this.defaultValue = defaultValue;
        this.codec = codec;
        this.policy = policy;
        this.writer = JsonIO.asyncVersionedWriter(
                version,
                codec.apply(version),
                path -> LOG.debug("Saved {} at {}", fileName, path),
                this::reportSaveFailure
        );
        this.cache = buildCache();
        this.knownIdentities.addAll(scanDiskKeys());
        INSTANCES.add(this);

        if (policy.load() == StoragePolicy.LoadPolicy.EAGER) {
            warmEagerly();
        }
    }

    /** @see #PagedProfileStorage(int, String, Supplier, Function, StoragePolicy) — version 0, {@link StoragePolicy#DEFAULT}. */
    public PagedProfileStorage(String fileName, Supplier<T> defaultValue, Codec<T> codec) {
        this(0, fileName, defaultValue, ignoredVersion -> codec, StoragePolicy.DEFAULT);
    }

    // ── Public API ────────────────────────────────────────────────────────────

    /** Pull-only generation advancing whenever an entry changes or completes background loading. */
    public Generation generation() {
        return Generation.of(generation);
    }

    /** Advances the generation after a background load completes. */
    public void notifyLoaded() {
        generation.bump();
    }

    @Override
    public String ioName() {
        return fileName;
    }

    /** Synchronously drains every staged and in-flight write for this instance to disk. */
    @Override
    public void flush() {
        writer.drainSync(DRAIN_TIMEOUT);
    }

    /** Synchronously drains all live instances' staged and in-flight writes. */
    public static void flushAll() {
        for (var instance : List.copyOf(INSTANCES)) instance.flush();
    }

    /** Returns the currently cached value for {@code identity} without triggering disk I/O or mutation. */
    public Optional<T> peek(ProfileIdentity identity) {
        T cached = cache.getIfPresent(identity);
        if (cached != null) return Optional.of(cached);

        return writer.peekPending(pathFor(identity));
    }

    /**
     * Non-blocking lookup for UI/Render-thread readers: returns immediately if {@code identity}
     * is cached or has a pending staged snapshot; otherwise schedules a single-flight background
     * load on {@link BazaarUtilsWorkerExecutor#io()} that populates the cache and notifies
     * reactive observers asynchronously.
     */
    public Optional<T> peekOrPrefetch(ProfileIdentity identity) {
        Optional<T> present = peek(identity);
        if (present.isPresent()) return present;

        knownIdentities.add(identity);

        CompletableFuture<@Nullable Void> marker = new CompletableFuture<>();
        if (inflightPrefetches.putIfAbsent(identity, marker) != null) {
            return Optional.empty();
        }

        try {
            BazaarUtilsWorkerExecutor.io().execute(() -> {
                try {
                    cache.getUnchecked(identity);
                    generation.bump();
                } catch (Exception exception) {
                    LOG.warn("Failed to prefetch {} for {}", fileName, identity, exception);
                } finally {
                    inflightPrefetches.remove(identity, marker);
                    marker.complete(null);
                }
            });
        } catch (RuntimeException rejection) {
            inflightPrefetches.remove(identity, marker);
            marker.complete(null);

            throw rejection;
        }

        return Optional.empty();
    }

    /** Returns the value for {@code identity}, loading from disk if not yet cached. */
    public T get(ProfileIdentity identity) {
        knownIdentities.add(identity);

        return cache.getUnchecked(identity);
    }

    /**
     * Returns every known identity (persisted on disk or touched in memory this session),
     * each loaded to its current value, without performing directory scans on the caller thread.
     */
    public Map<ProfileIdentity, T> allKnown() {
        Map<ProfileIdentity, T> result = new LinkedHashMap<>();

        for (var identity : Set.copyOf(knownIdentities)) {
            result.put(identity, cache.getUnchecked(identity));
        }

        return Collections.unmodifiableMap(result);
    }

    /**
     * Returns every identity known to this storage (discovered on disk at startup plus
     * every identity touched in memory this session), without scanning the filesystem.
     */
    public Set<ProfileIdentity> knownKeys() {
        return Set.copyOf(knownIdentities);
    }

    /** Replaces this identity's value outright, staging an async write and bumping generation. */
    public void set(ProfileIdentity identity, T value) {
        Lock lock = locks.get(identity);
        lock.lock();

        try {
            commit(identity, value);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Atomically computes and commits a replacement value for {@code identity} under its
     * per-identity lock, staging an async write and bumping generation.
     */
    public T replace(ProfileIdentity identity, UnaryOperator<T> updater) {
        Lock lock = locks.get(identity);
        lock.lock();

        try {
            knownIdentities.add(identity);

            T next = updater.apply(cache.getUnchecked(identity));
            commit(identity, next);

            return next;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Atomically computes a replacement value for {@code identity} under its per-identity lock,
     * updating the cache, staging an async write, and bumping generation only if the returned
     * value differs from the prior one per {@link Objects#equals}. Ideal for immutable values.
     */
    public boolean replaceIfChanged(ProfileIdentity identity, UnaryOperator<T> updater) {
        Lock lock = locks.get(identity);
        lock.lock();

        try {
            knownIdentities.add(identity);

            T current = cache.getUnchecked(identity);
            T next = updater.apply(current);
            if (Objects.equals(current, next)) return false;

            commit(identity, next);

            return true;
        } finally {
            lock.unlock();
        }
    }

    // ── Internal Helpers ──────────────────────────────────────────────────────

    private void commit(ProfileIdentity identity, T value) {
        knownIdentities.add(identity);
        cache.put(identity, value);
        writer.stage(pathFor(identity), value);
        generation.bump();
    }

    private LoadingCache<ProfileIdentity, T> buildCache() {
        RemovalListener<ProfileIdentity, T> removalListener = notification -> {
            var cause = notification.getCause();
            if (cause != RemovalCause.SIZE && cause != RemovalCause.EXPLICIT) return;

            var identity = notification.getKey();
            if (identity == null || notification.getValue() == null) return;

            Path path = pathFor(identity);
            if (writer.peekPending(path).isPresent()) {
                // Flush the already-staged latest dirty snapshot off-thread so Bounded eviction
                // never drops dirty state or clobbers a newer staged snapshot.
                writer.flushPath(path);
            }
        };

        CacheBuilder<ProfileIdentity, T> builder = CacheBuilder.newBuilder().removalListener(removalListener);
        if (policy.retention() instanceof StoragePolicy.RetentionPolicy.Bounded(long maxEntries)) {
            builder.maximumSize(maxEntries);
        }

        return builder.build(new CacheLoader<>() {
            @Override
            public T load(ProfileIdentity identity) {
                return loadFromDisk(identity);
            }
        });
    }

    private void warmEagerly() {
        CompletableFuture.runAsync(() -> {
            for (var identity : Set.copyOf(knownIdentities)) {
                try {
                    cache.getUnchecked(identity);
                    generation.bump();
                } catch (Exception exception) {
                    if (policy.corruption() == StoragePolicy.CorruptionPolicy.FAIL_FAST && exception.getCause() instanceof IllegalStateException) {
                        LOG.debug("Skipping duplicate error banner for FAIL_FAST warm failure on {} ({})", fileName, identity);

                        continue;
                    }

                    PlayerChat.error(
                            LOG,
                            ERRORS.of("warm"),
                            "Failed to load " + fileName + " for profile " + identity,
                            exception,
                            ErrorReport.create()
                                    .field("fileName", fileName)
                                    .field("identity", identity.toString()));
                }
            }
        }, BazaarUtilsWorkerExecutor.io());
    }

    /** Walks the storage directory once at startup to discover all persisted identities for {@link #fileName}. */
    private Set<ProfileIdentity> scanDiskKeys() {
        if (!Files.isDirectory(DataStorage.DEFAULT_PATH)) return Set.of();

        try (Stream<Path> playerDirs = Files.list(DataStorage.DEFAULT_PATH)) {
            return playerDirs.filter(Files::isDirectory)
                    .flatMap(this::listProfilesFor)
                    .collect(Collectors.toUnmodifiableSet());
        } catch (IOException exception) {
            PlayerChat.errorSilent(
                    LOG,
                    ERRORS.of("scan").with(fileName),
                    "Failed to list known identities for " + fileName,
                    exception,
                    ErrorReport.create()
                            .field("fileName", fileName)
                            .field("path", DataStorage.DEFAULT_PATH));

            return Set.of();
        }
    }

    /** The identities under one player directory that have a persisted {@code fileName}.json. */
    private Stream<ProfileIdentity> listProfilesFor(Path playerDir) {
        UUID playerUuid;

        try {
            playerUuid = UUID.fromString(playerDir.getFileName().toString());
        } catch (IllegalArgumentException notAUuid) {
            return Stream.empty();
        }

        try (Stream<Path> profileDirs = Files.list(playerDir)) {
            return profileDirs.filter(Files::isDirectory)
                    .filter(profileDir -> Files.exists(FileIO.Format.JSON.resolve(profileDir, fileName)))
                    .map(profileDir -> profileDir.getFileName().toString())
                    .filter(name -> !name.isBlank())
                    .map(name -> new ProfileIdentity(playerUuid, name))
                    .toList().stream();
        } catch (IOException exception) {
            LOG.warn("Failed to list profiles in {} for {}", playerDir, fileName, exception);

            return Stream.empty();
        }
    }

    private Path pathFor(ProfileIdentity identity) {
        return FileIO.Format.JSON.resolve(
                DataStorage.DEFAULT_PATH
                        .resolve(identity.playerUuid().toString())
                        .resolve(identity.profileName()),
                fileName);
    }

    /**
     * Reads through any staged/in-flight write first, then reads and decodes the file for
     * {@code identity}, or returns a fresh default when no file exists.
     */
    private T loadFromDisk(ProfileIdentity identity) {
        Path path = pathFor(identity);

        Optional<T> pending = writer.readThroughPending(path);
        if (pending.isPresent()) {
            return pending.get();
        }

        if (!Files.exists(path)) return defaultValue.get();

        try {
            var result = JsonIO.readAndMigrate(path, version, codec);
            if (result.migrated()) {
                writer.stage(path, result.value());
            }

            return result.value();
        } catch (Exception exception) {
            PlayerChat.error(
                    LOG,
                    ERRORS.of("load"),
                    "Failed to load " + fileName + " for profile " + identity,
                    exception,
                    ErrorReport.create()
                            .field("fileName", fileName)
                            .field("identity", identity.toString()));

            return policy.corruption().recover(path, exception, defaultValue);
        }
    }

    private void reportSaveFailure(Path path, Exception exception) {
        PlayerChat.errorThrottled(
                LOG,
                ERRORS.of("save").with(fileName, path.toString()),
                Duration.ofSeconds(60),
                "Failed to write " + fileName + " — your progress may not be saved",
                exception,
                ErrorReport.create()
                        .field("fileName", fileName)
                        .field("path", path));
    }
}
