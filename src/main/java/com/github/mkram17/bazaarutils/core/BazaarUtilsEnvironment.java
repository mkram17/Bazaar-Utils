package com.github.mkram17.bazaarutils.core;

import com.github.mkram17.bazaarutils.BazaarUtils;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.entrypoint.EntrypointContainer;
import net.fabricmc.loader.api.metadata.ModMetadata;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lazily cached, side-effect-free access point for {@link FabricLoader} lookups
 * (mod containers, versions, directories, dev-environment detection, and entrypoints).
 *
 * <p>Kept separate from {@link BazaarUtils} so callers and headless unit tests can query
 * or stub Fabric metadata without triggering {@code BazaarUtils.<clinit>}.
 */
public final class BazaarUtilsEnvironment {
    private static final ConcurrentHashMap<String, Optional<ModContainer>> MOD_CONTAINERS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Optional<Version>> MOD_VERSIONS = new ConcurrentHashMap<>();

    private BazaarUtilsEnvironment() {}

    public static @NotNull ModContainer modContainer() {
        return ModContainerHolder.VALUE;
    }

    public static @NotNull Optional<ModContainer> modContainer(@NotNull String modId) {
        return MOD_CONTAINERS.computeIfAbsent(modId, id -> FabricLoader.getInstance().getModContainer(id));
    }

    public static @NotNull Optional<Version> modVersion(@NotNull String modId) {
        return MOD_VERSIONS.computeIfAbsent(
                modId,
                id -> modContainer(id).map(ModContainer::getMetadata).map(ModMetadata::getVersion)
        );
    }

    public static @NotNull String modVersionString(@NotNull String modId) {
        return modVersion(modId)
                .map(Version::getFriendlyString)
                .orElse("unknown");
    }

    public static @NotNull Path configDir() {
        return ConfigDirHolder.VALUE;
    }

    public static @NotNull Path configDirOrTemp() {
        return ConfigDirOrTempHolder.VALUE;
    }

    public static @NotNull Path modConfigDir() {
        return ModConfigDirHolder.VALUE;
    }

    public static @NotNull Path modConfigDirOrTemp() {
        return ModConfigDirOrTempHolder.VALUE;
    }

    public static @Nullable Path gameDirOrNull() {
        return GameDirHolder.VALUE.orElse(null);
    }

    public static boolean isDevelopmentEnvironment() {
        return DevEnvHolder.VALUE;
    }

    public static <T> @NotNull List<EntrypointContainer<T>> entrypoints(@NotNull String key, @NotNull Class<T> type) {
        return FabricLoader.getInstance().getEntrypointContainers(key, type);
    }

    // ── Lazy Holders ──────────────────────────────────────────────────────────

    private static final class ModContainerHolder {
        private static final ModContainer VALUE = modContainer(BazaarUtils.MOD_ID).orElseThrow();
    }

    private static final class ConfigDirHolder {
        private static final Path VALUE = FabricLoader.getInstance().getConfigDir();
    }

    private static final class ConfigDirOrTempHolder {
        private static final Path VALUE = resolveConfigDirOrTemp();

        private static @NotNull Path resolveConfigDirOrTemp() {
            try {
                return configDir();
            } catch (IllegalStateException | NullPointerException | LinkageError ignored) {
                return Path.of(System.getProperty("java.io.tmpdir", "/tmp"));
            }
        }
    }

    private static final class ModConfigDirHolder {
        private static final Path VALUE = configDir().resolve(BazaarUtils.MOD_ID);
    }

    private static final class ModConfigDirOrTempHolder {
        private static final Path VALUE = configDirOrTemp().resolve(BazaarUtils.MOD_ID);
    }

    private static final class GameDirHolder {
        private static final Optional<Path> VALUE = resolveGameDir();

        private static @NotNull Optional<Path> resolveGameDir() {
            try {
                return Optional.of(FabricLoader.getInstance().getGameDir().toAbsolutePath().normalize());
            } catch (IllegalStateException | NullPointerException | LinkageError ignored) {
                return Optional.empty();
            }
        }
    }

    private static final class DevEnvHolder {
        private static final boolean VALUE = resolveDevEnvironment();

        private static boolean resolveDevEnvironment() {
            try {
                return FabricLoader.getInstance().isDevelopmentEnvironment();
            } catch (IllegalStateException | NullPointerException | LinkageError ignored) {
                return false;
            }
        }
    }
}
