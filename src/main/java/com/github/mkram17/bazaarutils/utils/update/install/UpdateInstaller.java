package com.github.mkram17.bazaarutils.utils.update.install;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.update.UpdateManager;
import com.github.mkram17.bazaarutils.utils.update.UpdateRelease;
import com.github.mkram17.bazaarutils.utils.update.VersionSupport;
import moe.nea.libautoupdate.ExitHookInvoker;
import moe.nea.libautoupdate.UpdateAction;
import moe.nea.libautoupdate.UpdateUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Contract for staging, verifying, and scheduling post-exit replacement of an updated mod JAR.
 */
public interface UpdateInstaller {
    @NotNull UpdateManager.InstallOutcome stage(
            @NotNull UpdateRelease release,
            @NotNull VersionSupport.Installation installation,
            @NotNull Path downloadedJar,
            @Nullable String computedDigestHex,
            boolean forceOutdated,
            boolean dryRun
    );

    void cleanupStaleStaging();

    // ── Nested Types ──────────────────────────────────────────────────────

    /**
     * Default installer backed by {@code moe.nea:libautoupdate} (relocated into Bazaar Utils'
     * package namespace at shadow time). This is the sole class referencing {@code libautoupdate}.
     */
    final class LibAutoUpdate implements UpdateInstaller {
        private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(LibAutoUpdate.class);
        private static final Path DEFAULT_STAGING_ROOT = Path.of(".autoupdates", BazaarUtils.MOD_ID);

        private final @NotNull DownloadedJarVerifier verifier;
        private final @NotNull Path stagingRoot;

        public LibAutoUpdate() {
            this(new DownloadedJarVerifier(), DEFAULT_STAGING_ROOT);
        }

        LibAutoUpdate(@NotNull DownloadedJarVerifier verifier, @NotNull Path stagingRoot) {
            this.verifier = verifier;
            this.stagingRoot = stagingRoot;
        }

        @Override
        public @NotNull UpdateManager.InstallOutcome stage(
                @NotNull UpdateRelease release,
                @NotNull VersionSupport.Installation installation,
                @NotNull Path downloadedJar,
                @Nullable String computedDigestHex,
                boolean forceOutdated,
                boolean dryRun
        ) {
            if (release.artifact() == null) {
                deleteQuietly(downloadedJar);
                return new UpdateManager.InstallOutcome.NotInstallable("Release has no downloadable JAR asset");
            }

            if (!dryRun && !installation.isInstallable()) {
                deleteQuietly(downloadedJar);
                return new UpdateManager.InstallOutcome.NotInstallable(
                        Objects.requireNonNullElse(installation.nonInstallableReason(), "Installation is not replaceable")
                );
            }

            DownloadedJarVerifier.Result verification = verifier.verify(
                    downloadedJar,
                    release,
                    installation,
                    computedDigestHex,
                    forceOutdated
            );
            if (verification instanceof DownloadedJarVerifier.Result.Invalid invalid) {
                deleteQuietly(downloadedJar);
                return new UpdateManager.InstallOutcome.VerificationFailed(invalid.reason());
            }

            DownloadedJarVerifier.Result.Valid valid = (DownloadedJarVerifier.Result.Valid) verification;
            if (dryRun) {
                deleteQuietly(downloadedJar);
                return new UpdateManager.InstallOutcome.DryRunVerified(
                        release,
                        valid.metadata().getVersion().getFriendlyString()
                );
            }

            UUID updateUuid = UUID.randomUUID();
            Path updateDir = stagingRoot.resolve(updateUuid.toString());
            try {
                Files.createDirectories(updateDir);

                Path stagedJar = updateDir.resolve("next.jar");
                Files.move(downloadedJar, stagedJar, StandardCopyOption.REPLACE_EXISTING);

                Path updaterJar = updateDir.resolve("updater.jar");
                extractUpdaterJar(updaterJar);

                Path currentJar = Objects.requireNonNull(installation.jarPath());
                Path modsDir = currentJar.getParent();
                if (modsDir == null) {
                    cleanupDirQuietly(updateDir);
                    return new UpdateManager.InstallOutcome.NotInstallable("Could not determine parent mods directory");
                }

                String safeFileName = sanitizeFileName(release.artifact().fileName());
                File targetFile = resolveContainedFile(modsDir, safeFileName).toFile();

                ExitHookInvoker.setExitHook(
                        BazaarUtils.MOD_ID,
                        updateUuid,
                        updaterJar.toFile(),
                        List.of(
                                new UpdateAction.DeleteFile(currentJar.toFile()),
                                new UpdateAction.MoveDownloadedFile(stagedJar.toFile(), targetFile)
                        )
                );

                return new UpdateManager.InstallOutcome.Staged(release, currentJar, targetFile.toPath());
            } catch (IOException | RuntimeException exception) {
                cleanupDirQuietly(updateDir);
                deleteQuietly(downloadedJar);
                LOG.warn("Failed to stage update {}", release.describe(), exception);
                return new UpdateManager.InstallOutcome.Failed(
                        exception.getMessage() != null ? exception.getMessage() : exception.getClass().getSimpleName()
                );
            }
        }

        @Override
        public void cleanupStaleStaging() {
            try {
                UpdateUtils.deleteDirectory(stagingRoot.toAbsolutePath());
            } catch (IOException exception) {
                LOG.warn("Failed to clean stale update staging directory {}", stagingRoot, exception);
            }
        }

        private static @NotNull String sanitizeFileName(@NotNull String rawName) {
            String name = rawName.trim();
            if (name.isEmpty() || ".".equals(name) || "..".equals(name)) {
                throw new IllegalArgumentException("Invalid update JAR file name: '" + rawName + "'");
            }
            name = name.replace("/", "_").replace("\\", "_").replace(":", "_");
            Path parsed = Path.of(name);
            if (parsed.getNameCount() != 1 || parsed.getFileName() == null) {
                throw new IllegalArgumentException("Update JAR file name must be a single path segment: '" + rawName + "'");
            }
            return parsed.getFileName().toString();
        }

        private static @NotNull Path resolveContainedFile(@NotNull Path directory, @NotNull String fileName) throws IOException {
            Path normalizedDir = directory.toAbsolutePath().normalize();
            Path resolved = normalizedDir.resolve(fileName).normalize();
            if (!normalizedDir.equals(resolved.getParent())) {
                throw new IOException("Update target path escapes mods directory: '" + fileName + "'");
            }
            return resolved;
        }

        private static void extractUpdaterJar(@NotNull Path target) throws IOException {
            try (InputStream resource = LibAutoUpdate.class.getResourceAsStream("/updater.jar")) {
                if (resource == null) {
                    throw new IOException("Embedded /updater.jar resource is missing from shadow JAR");
                }
                try (OutputStream out = Files.newOutputStream(target)) {
                    resource.transferTo(out);
                }
            }
        }

        private static void deleteQuietly(@NotNull Path path) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException ignored) {
                // Best-effort cleanup.
            }
        }

        private static void cleanupDirQuietly(@NotNull Path dir) {
            try {
                UpdateUtils.deleteDirectory(dir);
            } catch (IOException ignored) {
                // Best-effort cleanup.
            }
        }
    }
}
