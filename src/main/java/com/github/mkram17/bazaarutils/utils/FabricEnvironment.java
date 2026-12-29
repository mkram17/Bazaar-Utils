package com.github.mkram17.bazaarutils.utils;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.Describable;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.entrypoint.EntrypointContainer;
import net.fabricmc.loader.api.metadata.ModMetadata;
import net.fabricmc.loader.api.metadata.ModOrigin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fluent, lazily cached, side-effect-free access point for {@link FabricLoader} lookups
 * (mods, versions, directories, path sanitization, dev-environment detection, and entrypoints).
 *
 * <p>Kept separate from {@link BazaarUtils} so callers and headless unit tests can query
 * or stub Fabric metadata without triggering {@code BazaarUtils.<clinit>}.
 */
public final class FabricEnvironment {
    private static final @NotNull ConcurrentHashMap<String, Mod> MODS = new ConcurrentHashMap<>();

    private FabricEnvironment() {}

    public static @NotNull Mod self() {
        return getMod(BazaarUtils.MOD_ID);
    }

    public static @NotNull Mod getMod(@NotNull String modId) {
        return MODS.computeIfAbsent(modId, id -> new Mod(id, FabricLoader.getInstance().getModContainer(id)));
    }

    public static @NotNull Path getConfigDir() {
        return ConfigDirHolder.VALUE;
    }

    public static @NotNull Path getConfigDirOrTemp() {
        return ConfigDirOrTempHolder.VALUE;
    }

    public static @NotNull Path getModConfigDir() {
        return ModConfigDirHolder.VALUE;
    }

    public static @NotNull Path getModConfigDirOrTemp() {
        return ModConfigDirOrTempHolder.VALUE;
    }

    public static @NotNull Optional<Path> getGameDir() {
        return GameDirHolder.VALUE;
    }

    public static boolean isDevelopmentEnvironment() {
        return DevEnvHolder.VALUE;
    }

    public static <T> @NotNull List<EntrypointContainer<T>> getEntrypoints(@NotNull String key, @NotNull Class<T> type) {
        return FabricLoader.getInstance().getEntrypointContainers(key, type);
    }

    /**
     * Relativizes {@code path} against the Minecraft game directory or replaces the user's home
     * directory prefix with {@code ~} so OS usernames are not exposed in logs or shared reports.
     */
    public static @NotNull String sanitizePath(@Nullable Path path) {
        if (path == null) return "<null>";

        Path normalized = path.toAbsolutePath().normalize();
        Optional<String> relativeToGameDir = getGameDir()
                .filter(normalized::startsWith)
                .map(dir -> "<gameDir>/" + dir.relativize(normalized).toString().replace('\\', '/'));
        if (relativeToGameDir.isPresent()) {
            return relativeToGameDir.get();
        }

        String userHome = System.getProperty("user.home");
        if (userHome != null && !userHome.isBlank()) {
            Path homePath = Path.of(userHome).toAbsolutePath().normalize();
            if (normalized.startsWith(homePath)) {
                return "~/" + homePath.relativize(normalized).toString().replace('\\', '/');
            }
        }

        return normalized.getFileName() != null ? normalized.getFileName().toString() : normalized.toString();
    }

    // ── Nested Types ──────────────────────────────────────────────────────────

    /** Fluent immutable view over a Fabric mod container (loaded or absent). */
    public record Mod(@NotNull String id, @NotNull Optional<ModContainer> container) implements Describable {
        public boolean isLoaded() {
            return container.isPresent();
        }

        public @NotNull ModContainer requireContainer() {
            return container.orElseThrow();
        }

        public @NotNull Optional<ModMetadata> metadata() {
            return container.map(ModContainer::getMetadata);
        }

        public @NotNull Optional<Version> version() {
            return metadata().map(ModMetadata::getVersion);
        }

        public @NotNull String versionString() {
            return version().map(Version::getFriendlyString).orElse("unknown");
        }

        public @NotNull Optional<Path> findPath(@NotNull String path) {
            return container.flatMap(loaded -> loaded.findPath(path));
        }

        public @NotNull Optional<ModOrigin> origin() {
            return container.map(ModContainer::getOrigin);
        }

        @Override
        public @NotNull String describe() {
            return id + " " + versionString();
        }
    }

    // ── Lazy Holders ──────────────────────────────────────────────────────────

    private static final class ConfigDirHolder {
        private static final @NotNull Path VALUE = FabricLoader.getInstance().getConfigDir();
    }

    private static final class ConfigDirOrTempHolder {
        private static final @NotNull Path VALUE = resolveConfigDirOrTemp();

        private static @NotNull Path resolveConfigDirOrTemp() {
            try {
                return FabricLoader.getInstance().getConfigDir();
            } catch (IllegalStateException | NullPointerException | LinkageError ignored) {
                return Path.of(System.getProperty("java.io.tmpdir", "/tmp"));
            }
        }
    }

    private static final class ModConfigDirHolder {
        private static final @NotNull Path VALUE = getConfigDir().resolve(BazaarUtils.MOD_ID);
    }

    private static final class ModConfigDirOrTempHolder {
        private static final @NotNull Path VALUE = getConfigDirOrTemp().resolve(BazaarUtils.MOD_ID);
    }

    private static final class GameDirHolder {
        private static final @NotNull Optional<Path> VALUE = resolveGameDir();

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
