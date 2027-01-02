package com.github.mkram17.bazaarutils.utils.storage.profile;

import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.lifecycle.FlushableIO;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.core.module.InitPhase;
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

import com.mojang.serialization.Codec;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;
import tech.thatgravyboat.skyblockapi.helpers.McPlayer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * Active-profile versioned JSON storage backed by {@link AsyncWriter}.
 *
 * <p>Tracks the currently active {@code (playerUuid, profile)} slot lazily on access.
 * Writes stage immutable snapshots in O(1) for debounced off-thread persistence with
 * read-your-own-writes across rapid profile switches, and drain synchronously at client
 * shutdown via {@link #ON_STOPPING} ({@code Priority.NORMAL}).
 */
@NullMarked
public class ProfileStorage<T> implements FlushableIO {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(ProfileStorage.class);

    private static final ErrorSource.Scope ERRORS =
            ErrorSource.scopeIds("storage/profile", DebugDumpTopic.id("data/profile"));

    private static final Duration DRAIN_TIMEOUT = Duration.ofSeconds(5);

    private static final Set<ProfileStorage<?>> INSTANCES = ConcurrentHashMap.newKeySet();

    @BazaarUtilsModule(phase = InitPhase.PRE_INIT)
    public static final class Listener {
        @Subscription(priority = Priority.FIRST)
        private void onProfileSwitch(ProfileChangeEvent event) {
            LOG.info("Profile switch → {}", event.getName());
            currentProfile = event.getName();
        }
    }

    @FlushableIO.Managed
    public static final FlushableIO ON_STOPPING = FlushableIO.of("ProfileStorage", ProfileStorage::flushAll);

    private static volatile @Nullable String currentProfile = null;

    private final GenerationKeyed.Counter generation = GenerationKeyed.counter();
    private final int version;
    private final Supplier<T> defaultData;
    private final String fileName;
    private final Function<Integer, Codec<T>> codec;

    /** Receives freshly loaded data once it is the active slot. */
    private final @Nullable Consumer<T> onLoad;

    /** Receives data that is about to stop being the active slot, while it is still reachable. */
    private final @Nullable Consumer<T> onUnload;

    private final StoragePolicy policy;
    private final AsyncWriter<T> writer;
    private final Object updateLock = new Object();

    private volatile @Nullable Slot<T> slot;

    /** Re-entrancy guard for {@link #load()} calls made by codecs or lifecycle hooks that read this storage while loading. */
    private boolean loading = false;

    public ProfileStorage(
            int version,
            Supplier<T> defaultData,
            String fileName,
            Function<Integer, Codec<T>> codec,
            @Nullable Consumer<T> onLoad,
            @Nullable Consumer<T> onUnload,
            StoragePolicy policy
    ) {
        this.version = version;
        this.defaultData = defaultData;
        this.fileName = fileName;
        this.codec = codec;
        this.policy = policy;
        this.onLoad = onLoad;
        this.onUnload = onUnload;
        this.writer = JsonIO.asyncVersionedWriter(
                version,
                codec.apply(version),
                savedPath -> LOG.debug("Saved {} at {}", fileName, DataStorage.DEFAULT_PATH.relativize(savedPath)),
                this::reportSaveFailure
        );
        INSTANCES.add(this);
    }

    public ProfileStorage(
            int version,
            Supplier<T> defaultData,
            String fileName,
            Function<Integer, Codec<T>> codec,
            @Nullable Consumer<T> onLoad,
            @Nullable Consumer<T> onUnload
    ) {
        this(version, defaultData, fileName, codec, onLoad, onUnload, StoragePolicy.LAZY_DEFAULT);
    }

    public ProfileStorage(int version, Supplier<T> defaultData, String fileName, Function<Integer, Codec<T>> codec) {
        this(version, defaultData, fileName, codec, null, null, StoragePolicy.LAZY_DEFAULT);
    }

    public ProfileStorage(Supplier<T> defaultData, String fileName, Codec<T> codec) {
        this(0, defaultData, fileName, ignoredVersion -> codec, null, null, StoragePolicy.LAZY_DEFAULT);
    }

    @Override
    public String ioName() {
        return fileName;
    }

    @Override
    public void flush() {
        writer.drainSync(DRAIN_TIMEOUT);
    }

    /** Synchronously drains all live {@link ProfileStorage} instances to disk. */
    public static void flushAll() {
        for (ProfileStorage<?> storage : List.copyOf(INSTANCES)) {
            storage.flush();
        }
    }

    public Generation generation() {
        return Generation.of(generation);
    }

    public @Nullable T get() {
        if (isCurrentlyActive()) {
            Slot<T> current = slot;

            return current == null ? null : current.data();
        }

        synchronized (updateLock) {
            if (isCurrentlyActive() || loading) {
                Slot<T> current = slot;

                return current == null ? null : current.data();
            }

            load();

            Slot<T> current = slot;

            return current == null ? null : current.data();
        }
    }

    public void set(T newData) {
        synchronized (updateLock) {
            ensureActiveSlot();

            Slot<T> current = slot;
            if (current == null) {
                LOG.warn("Dropped a write to {} — no profile is loaded yet", fileName);

                return;
            }

            replaceSlot(new Slot<>(newData, current.path(), current.playerUuid(), current.profile()));
            writer.stage(current.path(), newData);
        }
    }

    public @Nullable T replace(UnaryOperator<T> updater) {
        synchronized (updateLock) {
            ensureActiveSlot();

            Slot<T> current = slot;
            if (current == null) {
                LOG.warn("Dropped a replace on {} — no profile is loaded yet", fileName);

                return null;
            }

            T next = updater.apply(current.data());
            replaceSlot(new Slot<>(next, current.path(), current.playerUuid(), current.profile()));
            writer.stage(current.path(), next);

            return next;
        }
    }

    public boolean replaceIfChanged(UnaryOperator<T> updater) {
        synchronized (updateLock) {
            ensureActiveSlot();

            Slot<T> current = slot;
            if (current == null) return false;

            T next = updater.apply(current.data());
            if (Objects.equals(current.data(), next)) return false;

            replaceSlot(new Slot<>(next, current.path(), current.playerUuid(), current.profile()));
            writer.stage(current.path(), next);

            return true;
        }
    }

    public void save() {
        synchronized (updateLock) {
            Slot<T> current = slot;
            if (current == null) return;

            writer.stage(current.path(), current.data());
        }
    }

    public void delete() {
        synchronized (updateLock) {
            Slot<T> current = slot;
            if (current == null) return;

            writer.delete(current.path());
            replaceSlot(null);
            LOG.info("Scheduled deletion for {}", DataStorage.DEFAULT_PATH.relativize(current.path()));
        }
    }

    private void ensureActiveSlot() {
        if (!isCurrentlyActive() && !loading) {
            load();
        }
    }

    private boolean isCurrentlyActive() {
        Slot<T> current = slot;
        UUID activeUuid = McPlayer.INSTANCE.getUuid();

        return current != null
                && Objects.equals(current.profile(), currentProfile)
                && Objects.equals(current.playerUuid(), activeUuid);
    }

    /**
     * The only place {@link #slot} is assigned, so every swap tears down the outgoing data and sets up the
     * incoming data. {@link #onUnload} runs while the outgoing data is still reachable; {@link #onLoad}
     * runs once the incoming data is the active slot, so hooks that read this storage see the new value.
     */
    private void replaceSlot(@Nullable Slot<T> next) {
        Slot<T> outgoing = slot;
        if (outgoing != null && onUnload != null) {
            onUnload.accept(outgoing.data());
        }

        slot = next;
        generation.bump();

        if (next != null && onLoad != null) {
            onLoad.accept(next.data());
        }
    }

    private void load() {
        String profile = currentProfile;
        UUID playerUuid = McPlayer.INSTANCE.getUuid();
        if (playerUuid == null || profile == null || profile.isBlank() || loading) return;

        loading = true;

        try {
            Path path = FileIO.Format.JSON.resolve(
                    DataStorage.DEFAULT_PATH.resolve(playerUuid.toString()).resolve(profile),
                    fileName);

            Optional<T> pending = writer.readThroughPending(path);
            if (pending.isPresent()) {
                replaceSlot(new Slot<>(pending.get(), path, playerUuid, profile));
                LOG.debug("Loaded pending snapshot {} for profile={}", fileName, profile);

                return;
            }

            if (!Files.exists(path)) {
                FileIO.ensureDirectory(path.getParent());
                LOG.debug("No existing data for profile={} file={} — initialising defaults", profile, fileName);

                T initial = defaultData.get();
                replaceSlot(new Slot<>(initial, path, playerUuid, profile));
                writer.stage(path, initial);
            } else {
                try {
                    // readAndMigrate runs before replaceSlot so a decode failure leaves the outgoing data in place.
                    var result = JsonIO.readAndMigrate(path, this.version, codec);

                    replaceSlot(new Slot<>(result.value(), path, playerUuid, profile));
                    if (result.migrated()) {
                        writer.stage(path, result.value());
                    }

                    LOG.debug("Loaded {} for profile={} (v{})", fileName, profile, this.version);
                } catch (Exception exception) {
                    PlayerChat.error(
                            LOG,
                            ERRORS.of("load"),
                            "Failed to load saved data for profile " + profile + " (" + fileName + ")",
                            exception,
                            ErrorReport.create()
                                    .field("profile", profile)
                                    .field("fileName", fileName));

                    // Never silently overwrite data we could not read — recover according to StoragePolicy.
                    T recovered = policy.corruption().recover(path, exception, defaultData);

                    replaceSlot(new Slot<>(recovered, path, playerUuid, profile));
                    writer.stage(path, recovered);
                }
            }
        } catch (IllegalStateException failFast) {
            throw failFast;
        } catch (Exception exception) {
            // Leaves the slot untouched so the next get() retries instead of latching onto stale/absent data.
            PlayerChat.error(
                    LOG,
                    ERRORS.of("resolve"),
                    "Failed to resolve profile data for " + profile + " (" + fileName + ")",
                    exception,
                    ErrorReport.create()
                            .field("profile", profile)
                            .field("fileName", fileName));
        } finally {
            loading = false;
        }
    }

    private void reportSaveFailure(Path failedPath, Exception exception) {
        Path relPath = DataStorage.DEFAULT_PATH.relativize(failedPath);

        PlayerChat.errorThrottled(
                LOG,
                ERRORS.of("save").with(relPath),
                Duration.ofSeconds(60),
                "Failed to write " + relPath + " — your progress may not be saved",
                exception,
                ErrorReport.create()
                        .field("fileName", fileName)
                        .field("path", failedPath));
    }

    /**
     * Immutable pairing of the loaded data with the player UUID, profile name, and file it came from.
     * Kept in a single field so the four can only ever be swapped together — nothing can observe one
     * player/profile's data alongside another's path.
     */
    private record Slot<T>(T data, Path path, UUID playerUuid, String profile) {}
}
