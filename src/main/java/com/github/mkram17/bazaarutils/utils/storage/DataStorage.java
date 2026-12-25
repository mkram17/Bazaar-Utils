package com.github.mkram17.bazaarutils.utils.storage;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.lifecycle.OnClientStopping;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.core.module.InitPhase;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.mojang.serialization.Codec;
import net.fabricmc.loader.api.FabricLoader;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.TimePassed;
import tech.thatgravyboat.skyblockapi.api.events.time.TickEvent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

public class DataStorage<T> {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(DataStorage.class);

    public static final Path DEFAULT_PATH = FabricLoader.getInstance().getConfigDir().resolve(BazaarUtils.MOD_ID).resolve("data");

    private static final Set<DataStorage<?>> REQUIRES_SAVE = ConcurrentHashMap.newKeySet();

    @BazaarUtilsModule(phase = InitPhase.PRE_INIT)
    public static final class Listener {
        @Subscription
        @TimePassed(duration = "5s")
        private void onTick(@NotNull TickEvent ignored) {
            flushAll();
        }
    }

    @BazaarUtilsBinding
    public static final OnClientStopping ON_STOPPING = ignored -> JsonStorageIO.flushSafely(LOG, "DataStorage", DataStorage::flushAll, true);

    private final int version;
    private final Function<Integer, Codec<T>> codec;
    private final Codec<T> currentCodec;
    private final Path path;
    private volatile T data;

    private DataStorage(int version, @NotNull Function<Integer, Codec<T>> codec, @NotNull Path path, @NotNull T data) {
        this.version = version;
        this.codec = codec;
        this.currentCodec = codec.apply(version);
        this.path = path;
        this.data = data;
    }

    public DataStorage(int version, @NotNull Supplier<T> defaultData, @NotNull String fileName, @NotNull Function<Integer, Codec<T>> codec) {
        this.version = version;
        this.codec = codec;
        this.currentCodec = codec.apply(version);
        this.path = DEFAULT_PATH.resolve(fileName + ".json");
        this.data = load(defaultData);
    }

    public DataStorage(int version, @NotNull Supplier<T> defaultData, @NotNull String fileName, @NotNull Codec<T> codec) {
        this(version, defaultData, fileName, ignoredVersion -> codec);
    }

    public DataStorage(@NotNull Supplier<T> defaultData, @NotNull String fileName, @NotNull Codec<T> codec) {
        this(0, defaultData, fileName, ignoredVersion -> codec);
    }

    /**
     * Runs synchronously on the main thread. Encoding walks the live data, which {@link #edit} and its
     * callers mutate from the main thread — doing it off-thread throws ConcurrentModificationException
     * mid-encode and loses the save.
     */
    public static void flushAll() {
        if (REQUIRES_SAVE.isEmpty()) return;

        for (DataStorage<?> storage : List.copyOf(REQUIRES_SAVE)) {
            if (!REQUIRES_SAVE.remove(storage)) continue;
            if (!storage.saveToSystem()) {
                REQUIRES_SAVE.add(storage);
            }
        }
    }

    static <T> @Nullable DataStorage<T> loadExisting(int version, @NotNull String fileName, @NotNull Function<Integer, Codec<T>> codec) {
        Path path = DEFAULT_PATH.resolve(fileName + ".json");
        if (!Files.exists(path)) return null;

        try {
            var result = JsonStorageIO.readAndMigrate(path, version, codec);
            DataStorage<T> storage = new DataStorage<>(version, codec, path, result.value());
            if (result.migrated()) storage.save();

            LOG.debug("Loaded {} (v{})", DEFAULT_PATH.relativize(path), version);

            return storage;
        } catch (Exception e) {
            reportLoadFailure(path, "ignoring corrupt file", e);
            JsonStorageIO.quarantine(path);

            return null;
        }
    }

    void cancelPendingSave() {
        REQUIRES_SAVE.remove(this);
    }

    public @NotNull T get() {
        return data;
    }

    public void set(@NotNull T newData) {
        this.data = newData;
        save();
    }

    public void edit(@NotNull Consumer<T> modifier) {
        modifier.accept(data);
        save();
    }

    public void save() {
        REQUIRES_SAVE.add(this);
    }

    public void delete() {
        REQUIRES_SAVE.remove(this);
        try {
            Files.deleteIfExists(path);
            LOG.debug("Deleted {}", path);
        } catch (IOException e) {
            PlayerChat.error(
                    LOG,
                    "storage-delete-failed",
                    "Failed to delete " + DEFAULT_PATH.relativize(path),
                    e,
                    ErrorReport.create().field("path", ErrorReport.sanitizePath(path)));
        }
    }

    private @NotNull T load(@NotNull Supplier<T> defaultData) {
        if (!Files.exists(path)) {
            try {
                Files.createDirectories(path.getParent());
            } catch (IOException e) {
                PlayerChat.error(
                        LOG,
                        "storage-mkdir-failed",
                        "Failed to create data directory",
                        e,
                        ErrorReport.create().field("path", ErrorReport.sanitizePath(path.getParent())));
            }
            LOG.debug("No existing data at {} — initialising defaults", path);

            return defaultData.get();
        }

        try {
            var result = JsonStorageIO.readAndMigrate(path, this.version, codec);
            if (result.migrated()) save();

            LOG.debug("Loaded {} (v{})", DataStorage.DEFAULT_PATH.relativize(path), this.version);

            return result.value();
        } catch (Exception e) {
            reportLoadFailure(path, "using defaults", e);

            JsonStorageIO.quarantine(path);

            return defaultData.get();
        }
    }

    private static void reportLoadFailure(@NotNull Path path, @NotNull String resolution, @NotNull Exception e) {
        String relPath = DEFAULT_PATH.relativize(path).toString();

        PlayerChat.error(
                LOG,
                "storage-load-failed",
                "Failed to load " + relPath + ", " + resolution,
                e,
                ErrorReport.create().field("path", relPath));
    }

    private boolean saveToSystem() {
        LOG.trace("Saving {}", path);

        try {
            JsonStorageIO.writeAtomic(path, version, currentCodec, data);
            LOG.debug("Saved {} (v{})", DataStorage.DEFAULT_PATH.relativize(path), version);

            return true;
        } catch (Exception exception) {
            Path relPath = DataStorage.DEFAULT_PATH.relativize(path);
            PlayerChat.errorThrottled(
                    LOG,
                    "storage-save-failed:" + relPath,
                    Duration.ofSeconds(60),
                    "Failed to save " + relPath + " — data may be lost",
                    exception,
                    ErrorReport.create().field("path", ErrorReport.sanitizePath(path)));

            return false;
        }
    }
}
