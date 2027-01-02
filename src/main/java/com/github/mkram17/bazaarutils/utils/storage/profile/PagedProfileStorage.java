package com.github.mkram17.bazaarutils.utils.storage.profile;

import com.github.mkram17.bazaarutils.core.lifecycle.FlushableIO;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.core.module.InitPhase;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.github.mkram17.bazaarutils.utils.io.FileIO;
import com.github.mkram17.bazaarutils.utils.io.JsonIO;
import com.github.mkram17.bazaarutils.utils.storage.DataStorage;
import com.github.mkram17.bazaarutils.utils.storage.StoragePolicy;
import com.google.common.cache.*;
import com.google.common.util.concurrent.Striped;
import com.mojang.serialization.Codec;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.TimePassed;
import tech.thatgravyboat.skyblockapi.api.events.time.TickEvent;
import org.jspecify.annotations.NullMarked;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.Lock;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Generic per-(player, profile) storage engine backed by a Guava {@link LoadingCache} and
 * one JSON file per identity on disk.
 *
 * <p>Reads are cache-first, loading from disk on first touch per identity. Writes are
 * deferred: {@link #set}/{@link #edit}/{@link #editIfChanged}/{@link #replaceIfChanged}
 * mark the identity dirty and leave the actual disk write to {@link #flushNow}, called
 * every 5 seconds by {@link Listener} across every live instance, on client shutdown via
 * {@link #ON_STOPPING}, or immediately if a dirty entry is evicted
 * from the cache before that.
 *
 * <p>Every flush — periodic, shutdown, or eviction-triggered — runs SYNCHRONOUSLY while
 * holding the identity's striped lock so encoding can never race with in-place mutation.
 *
 * <p>Each file records its own schema version and is migrated forward one step at a time on
 * load via {@link JsonIO#readAndMigrate}. Corrupted or future-version files are
 * handled per {@link StoragePolicy.CorruptionPolicy}.
 */
@NullMarked
public final class PagedProfileStorage<T> implements FlushableIO {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(PagedProfileStorage.class);
    private final ErrorSource.Scope errors =
            ErrorSource.scopeIds("storage/profile/paged", DebugDumpTopic.id("data/profile"));

    private static final Set<PagedProfileStorage<?>> INSTANCES = ConcurrentHashMap.newKeySet();

    @BazaarUtilsModule(phase = InitPhase.PRE_INIT)
    public static final class Listener {
        @Subscription
        @TimePassed(duration = "5s")
        private void onTick(TickEvent ignored) {
            flushAll();
        }
    }

    @BazaarUtilsBinding
    public static final FlushableIO ON_STOPPING = FlushableIO.of("PagedProfileStorage", PagedProfileStorage::flushAll);

    private final int version;
    private final String fileName;
    private final Supplier<T> defaultValue;
    private final Function<Integer, Codec<T>> codec;
    private final StoragePolicy policy;

    private final LoadingCache<ProfileIdentity, T> cache;
    private final Set<ProfileIdentity> knownIdentities = ConcurrentHashMap.newKeySet();
    private final Set<ProfileIdentity> dirty = ConcurrentHashMap.newKeySet();
    private final Striped<Lock> locks = Striped.lock(64);

    /**
     * @param version      current schema version; {@code codec} must be able to decode
     *                     every version from the oldest file still on disk up through this one
     * @param fileName     the JSON file name (without extension) written under each
     *                     identity's own directory
     * @param defaultValue supplies a fresh value for an identity with no persisted file, or
     *                     one that failed to load under quarantine policy. If {@code T} is a
     *                     mutable collection, this MUST supply a genuinely mutable instance
     *                     (e.g. {@code ArrayList::new}, never {@code List::of}).
     * @param codec        the {@link Codec} for a given schema version, used both to read
     *                     an existing file at its recorded version and to write at {@code version}
     * @param policy       retention, load timing, and corruption handling for this instance
     */
    public PagedProfileStorage(int version, String fileName, Supplier<T> defaultValue,
                               Function<Integer, Codec<T>> codec, StoragePolicy policy) {
        this.version = version;
        this.fileName = fileName;
        this.defaultValue = defaultValue;
        this.codec = codec;
        this.policy = policy;

        RemovalListener<ProfileIdentity, T> removalListener = notification -> {
            // A REPLACED cause fires on every ordinary update() too — the old value is
            // being swapped for a newer one already in the cache, not lost. Only SIZE
            // (capacity eviction) or EXPLICIT genuinely removes a value with nothing
            // to replace it.
            var cause = notification.getCause();
            if (cause != RemovalCause.SIZE && cause != RemovalCause.EXPLICIT) return;

            var identity = notification.getKey();
            var value = notification.getValue();
            if (identity == null || value == null) return;

            Lock lock = locks.get(identity);
            lock.lock();
            try {
                if (dirty.contains(identity) && saveToSystem(identity, value)) {
                    dirty.remove(identity);
                }
            } finally {
                lock.unlock();
            }
        };

        CacheBuilder<ProfileIdentity, T> builder = CacheBuilder.newBuilder().removalListener(removalListener);
        if (policy.retention() instanceof StoragePolicy.RetentionPolicy.Bounded(long maxEntries)) {
            builder.maximumSize(maxEntries);
        }

        this.cache = builder.build(new CacheLoader<>() {
            @Override
            public T load(ProfileIdentity identity) {
                return loadFromDisk(identity);
            }
        });

        this.knownIdentities.addAll(scanDiskKeys());
        INSTANCES.add(this);

        if (policy.load() == StoragePolicy.LoadPolicy.EAGER) {
            CompletableFuture.runAsync(() -> {
                for (var identity : Set.copyOf(knownIdentities)) {
                    try {
                        cache.getUnchecked(identity);
                    } catch (Exception exception) {
                        if (policy.corruption() == StoragePolicy.CorruptionPolicy.FAIL_FAST
                                && exception.getCause() instanceof IllegalStateException) {
                            LOG.debug("Skipping duplicate error banner for FAIL_FAST warm failure on {} ({})", fileName, identity);

                            continue;
                        }

                        PlayerChat.error(
                                LOG,
                                errors.of("warm"),
                                "Failed to load " + fileName + " for profile " + identity,
                                exception,
                                ErrorReport.create()
                                        .field("fileName", fileName)
                                        .field("identity", identity.toString()));
                    }
                }
            });
        }
    }

    /** @see #PagedProfileStorage(int, String, Supplier, Function, StoragePolicy) — version 0, {@link StoragePolicy#DEFAULT}. */
    public PagedProfileStorage(String fileName, Supplier<T> defaultValue, Codec<T> codec) {
        this(0, fileName, defaultValue, ignoredVersion -> codec, StoragePolicy.DEFAULT);
    }

    @Override
    public String ioName() {
        return fileName;
    }

    @Override
    public void flush() {
        flushNow();
    }

    /** Flushes every live instance's dirty entries. Synchronous — see the class doc for why. */
    public static void flushAll() {
        for (var instance : List.copyOf(INSTANCES)) instance.flush();
    }

    /** Returns the currently cached value for {@code identity} without triggering disk I/O or mutation. */
    public Optional<T> peek(ProfileIdentity identity) {
        return Optional.ofNullable(cache.getIfPresent(identity));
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

    /** Replaces this identity's value outright, unconditionally marking it dirty. */
    public void set(ProfileIdentity identity, T value) {
        Lock lock = locks.get(identity);
        lock.lock();
        try {
            knownIdentities.add(identity);
            cache.put(identity, value);
            dirty.add(identity);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Loads (if absent) this identity's value and hands it to {@code modifier} for IN-PLACE
     * mutation, then unconditionally marks it dirty.
     */
    public void edit(ProfileIdentity identity, Consumer<T> modifier) {
        Lock lock = locks.get(identity);
        lock.lock();
        try {
            knownIdentities.add(identity);
            T current = cache.getUnchecked(identity);
            modifier.accept(current);
            dirty.add(identity);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Loads (if absent) this identity's value and hands it to {@code modifier} for conditional
     * in-place mutation, marking the identity dirty only when {@code modifier} returns {@code true}.
     */
    public boolean editIfChanged(ProfileIdentity identity, Predicate<T> modifier) {
        Lock lock = locks.get(identity);
        lock.lock();
        try {
            knownIdentities.add(identity);
            T current = cache.getUnchecked(identity);
            if (!modifier.test(current)) return false;

            dirty.add(identity);
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Atomically computes a replacement value for {@code identity} under its per-identity lock,
     * updating the cache and marking dirty only if the returned value differs from the prior one
     * per {@link Objects#equals}. Ideal for immutable {@code record} values.
     */
    public boolean replaceIfChanged(ProfileIdentity identity, UnaryOperator<T> updater) {
        Lock lock = locks.get(identity);
        lock.lock();
        try {
            knownIdentities.add(identity);
            T current = cache.getUnchecked(identity);
            T next = updater.apply(current);
            if (Objects.equals(current, next)) return false;

            cache.put(identity, next);
            dirty.add(identity);
            return true;
        } finally {
            lock.unlock();
        }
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
                    errors.of("scan").with(fileName),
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
     * Reads and decodes the file for {@code identity}, or returns a fresh default when no
     * file exists. A read, decode, or future-version failure is handled per
     * {@link StoragePolicy.CorruptionPolicy}.
     */
    private T loadFromDisk(ProfileIdentity identity) {
        Path path = pathFor(identity);
        if (!Files.exists(path)) return defaultValue.get();

        try {
            var result = JsonIO.readAndMigrate(path, version, codec);
            if (result.migrated()) dirty.add(identity);

            return result.value();
        } catch (Exception exception) {
            PlayerChat.error(
                    LOG,
                    errors.of("load"),
                    "Failed to load " + fileName + " for profile " + identity,
                    exception,
                    ErrorReport.create()
                            .field("fileName", fileName)
                            .field("identity", identity.toString()));

            return policy.corruption().recover(path, exception, defaultValue);
        }
    }

    /**
     * Writes every currently-dirty identity for this instance to disk, synchronously under
     * each identity's lock, clearing the dirty flag only when persistence succeeds.
     */
    public void flushNow() {
        for (var identity : Set.copyOf(dirty)) {
            Lock lock = locks.get(identity);
            lock.lock();
            try {
                if (!dirty.contains(identity)) continue;

                T value = cache.getIfPresent(identity);
                if (value == null) {
                    dirty.remove(identity);
                    continue;
                }

                if (saveToSystem(identity, value)) {
                    dirty.remove(identity);
                }
            } finally {
                lock.unlock();
            }
        }
    }

    private boolean saveToSystem(ProfileIdentity identity, T value) {
        Path path = pathFor(identity);

        try {
            JsonIO.writeAtomic(path, version, codec.apply(version), value);
            LOG.debug("Saved {} for {}", fileName, identity);

            return true;
        } catch (Exception exception) {
            PlayerChat.errorThrottled(
                    LOG,
                    errors.of("save").with(fileName, identity.toString()),
                    Duration.ofSeconds(60),
                    "Failed to write " + fileName + " for " + identity + " — your progress may not be saved",
                    exception,
                    ErrorReport.create()
                            .field("fileName", fileName)
                            .field("identity", identity.toString())
                            .field("path", path));

            return false;
        }
    }
}
