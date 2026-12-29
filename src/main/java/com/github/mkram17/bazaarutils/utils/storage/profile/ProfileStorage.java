package com.github.mkram17.bazaarutils.utils.storage.profile;

import com.github.mkram17.bazaarutils.core.Priority;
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
import com.mojang.serialization.Codec;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.TimePassed;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;
import tech.thatgravyboat.skyblockapi.api.events.time.TickEvent;
import tech.thatgravyboat.skyblockapi.helpers.McPlayer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

public class ProfileStorage<T> implements FlushableIO {
    private static final @NotNull BazaarUtilsLogger LOG = BazaarUtilsLogger.of(ProfileStorage.class);
    private final @NotNull ErrorSource.Scope errors =
            ErrorSource.scopeIds("storage/profile", DebugDumpTopic.id("data/profile"));

    private static final @NotNull Set<ProfileStorage<?>> REQUIRES_SAVE = ConcurrentHashMap.newKeySet();

    @BazaarUtilsModule(phase = InitPhase.PRE_INIT)
    public static final class Listener {
        @Subscription(priority = Priority.FIRST)
        private void onProfileSwitch(@NotNull ProfileChangeEvent event) {
            LOG.info("Profile switch → {}", event.getName());
            currentProfile = event.getName();
        }

        @Subscription(priority = Priority.LAST)
        @TimePassed(duration = "5s")
        private void onTick(@NotNull TickEvent ignored) {
            flushAll();
        }
    }

    @BazaarUtilsBinding
    public static final @NotNull FlushableIO ON_STOPPING = FlushableIO.of("ProfileStorage", ProfileStorage::flushAll);

    @Nullable
    private static volatile String currentProfile = null;

    private final int version;
    private final @NotNull Supplier<@NotNull T> defaultData;
    private final @NotNull String fileName;
    private final @NotNull Function<Integer, Codec<T>> codec;
    private final @NotNull StoragePolicy policy;

    @Nullable private volatile Slot<T> slot;
    /** Client-thread re-entrancy guard for {@link #load()} calls made by codecs that read this storage while decoding. */
    private boolean loading = false;
    /** Receives freshly loaded data once it is the active slot. */
    @Nullable private final Consumer<T> onLoad;
    /** Receives data that is about to stop being the active slot, while it is still reachable. */
    @Nullable private final Consumer<T> onUnload;

    public ProfileStorage(
            int version,
            @NotNull Supplier<@NotNull T> defaultData,
            @NotNull String fileName,
            @NotNull Function<Integer, Codec<T>> codec,
            @Nullable Consumer<T> onLoad,
            @Nullable Consumer<T> onUnload,
            @NotNull StoragePolicy policy
    ) {
        this.version = version;
        this.defaultData = defaultData;
        this.fileName = fileName;
        this.codec = codec;
        this.policy = policy;
        this.onLoad = onLoad;
        this.onUnload = onUnload;
    }

    public ProfileStorage(int version, @NotNull Supplier<@NotNull T> defaultData, @NotNull String fileName, @NotNull Function<Integer, Codec<T>> codec, @Nullable Consumer<T> onLoad, @Nullable Consumer<T> onUnload) {
        this(version, defaultData, fileName, codec, onLoad, onUnload, StoragePolicy.LAZY_DEFAULT);
    }

    public ProfileStorage(int version, @NotNull Supplier<T> defaultData, @NotNull String fileName, @NotNull Function<Integer, Codec<T>> codec) {
        this(version, defaultData, fileName, codec, null, null, StoragePolicy.LAZY_DEFAULT);
    }

    public ProfileStorage(@NotNull Supplier<T> defaultData, @NotNull String fileName, @NotNull Codec<T> codec) {
        this(0, defaultData, fileName, ignoredVersion -> codec, null, null, StoragePolicy.LAZY_DEFAULT);
    }

    @Override
    public @NotNull String ioName() {
        return fileName;
    }

    @Override
    public void flush() {
        if (!REQUIRES_SAVE.remove(this)) return;
        if (!saveToSystem()) {
            REQUIRES_SAVE.add(this);
        }
    }

    /**
     * Runs synchronously on the main thread. Encoding walks the live data, which {@link #edit} and its
     * callers mutate from the main thread — doing it off-thread throws ConcurrentModificationException
     * mid-encode and loses the save.
     */
    public static void flushAll() {
        if (REQUIRES_SAVE.isEmpty()) return;

        for (ProfileStorage<?> storage : List.copyOf(REQUIRES_SAVE)) {
            storage.flush();
        }
    }

    public @Nullable T get() {
        if (isCurrentlyActive() || loading) {
            Slot<T> current = slot;

            return current == null ? null : current.data();
        }

        if (REQUIRES_SAVE.remove(this) && !saveToSystem()) {
            REQUIRES_SAVE.add(this);
        }
        load();

        Slot<T> current = slot;

        return current == null ? null : current.data();
    }

    public void set(@NotNull T newData) {
        // Makes sure the slot belongs to the profile the player is actually on before replacing its data.
        get();

        Slot<T> current = slot;
        if (current == null) {
            LOG.warn("Dropped a write to {} — no profile is loaded yet", fileName);

            return;
        }

        replaceSlot(new Slot<>(newData, current.path(), current.playerUuid(), current.profile()));
        save();
    }

    public void edit(@NotNull Consumer<T> modifier) {
        T data = get();
        if (data == null) return;

        modifier.accept(data);
        save();
    }

    public void save() {
        REQUIRES_SAVE.add(this);
    }

    public void delete() {
        REQUIRES_SAVE.remove(this);
        Slot<T> current = slot;
        if (current == null) return;

        try {
            Files.deleteIfExists(current.path());
            LOG.info("Deleted {}", DataStorage.DEFAULT_PATH.relativize(current.path()));
        } catch (IOException exception) {
            PlayerChat.error(
                    LOG,
                    errors.of("delete"),
                    "Failed to delete " + DataStorage.DEFAULT_PATH.relativize(current.path()),
                    exception,
                    ErrorReport.create()
                            .field("profile", current.profile())
                            .field("fileName", fileName)
                            .field("path", current.path()));
        } finally {
            replaceSlot(null);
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
        if (outgoing != null && onUnload != null) onUnload.accept(outgoing.data());

        slot = next;

        if (next != null && onLoad != null) onLoad.accept(next.data());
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

            if (!Files.exists(path)) {
                FileIO.ensureDirectory(path.getParent());
                LOG.debug("No existing data for profile={} file={} — initialising defaults", profile, fileName);

                replaceSlot(new Slot<>(defaultData.get(), path, playerUuid, profile));
                saveToSystem();
            } else {
                try {
                    // readAndMigrate runs before replaceSlot so a decode failure leaves the outgoing data in place.
                    var result = JsonIO.readAndMigrate(path, this.version, codec);

                    replaceSlot(new Slot<>(result.value(), path, playerUuid, profile));
                    if (result.migrated()) save();
                    LOG.debug("Loaded {} for profile={} (v{})", fileName, profile, this.version);
                } catch (Exception exception) {
                    PlayerChat.error(
                            LOG,
                            errors.of("load"),
                            "Failed to load saved data for profile " + profile + " (" + fileName + ")",
                            exception,
                            ErrorReport.create()
                                    .field("profile", profile)
                                    .field("fileName", fileName));

                    // Never silently overwrite data we could not read — recover according to StoragePolicy.
                    T recovered = policy.corruption().recover(path, exception, defaultData);

                    replaceSlot(new Slot<>(recovered, path, playerUuid, profile));
                    saveToSystem();
                }
            }
        } catch (IllegalStateException failFast) {
            throw failFast;
        } catch (Exception exception) {
            // Leaves the slot untouched so the next get() retries instead of latching onto stale/absent data.
            PlayerChat.error(
                    LOG,
                    errors.of("resolve"),
                    "Failed to resolve profile data for " + profile + " (" + fileName + ")",
                    exception,
                    ErrorReport.create()
                            .field("profile", profile)
                            .field("fileName", fileName));
        } finally {
            loading = false;
        }
    }

    private boolean saveToSystem() {
        Slot<T> current = slot;
        if (current == null) return true;

        try {
            JsonIO.writeAtomic(current.path(), version, codec.apply(version), current.data());
            LOG.debug("Saved {} for profile={}", fileName, current.profile());

            return true;
        } catch (Exception exception) {
            PlayerChat.errorThrottled(
                    LOG,
                    errors.of("save").with(fileName, current.profile()),
                    Duration.ofSeconds(60),
                    "Failed to write " + fileName + " for profile " + current.profile() + " — your progress may not be saved",
                    exception,
                    ErrorReport.create()
                            .field("profile", current.profile())
                            .field("fileName", fileName)
                            .field("path", current.path()));

            return false;
        }
    }

    /**
     * Immutable pairing of the loaded data with the player UUID, profile name, and file it came from.
     * Kept in a single field so the four can only ever be swapped together — nothing can observe one
     * player/profile's data alongside another's path.
     */
    private record Slot<T>(@NotNull T data, @NotNull Path path, @NotNull UUID playerUuid, @NotNull String profile) {}
}
