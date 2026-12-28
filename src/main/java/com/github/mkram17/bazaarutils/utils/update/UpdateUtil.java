package com.github.mkram17.bazaarutils.utils.update;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.config.BUConfig;
import com.github.mkram17.bazaarutils.config.hidden.MetadataConfig;
import com.github.mkram17.bazaarutils.config.util.ConfigUtil;
import com.github.mkram17.bazaarutils.core.BazaarUtilsEnvironment;
import com.github.mkram17.bazaarutils.core.BazaarUtilsWorkerExecutor;
import com.github.mkram17.bazaarutils.core.lifecycle.OnClientStarted;
import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import moe.nea.libautoupdate.*;
import net.fabricmc.loader.api.SemanticVersion;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.metadata.CustomValue;
import net.fabricmc.loader.api.metadata.ModMetadata;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.CompletableFuture;

@BazaarUtilsModule
public final class UpdateUtil implements OnModuleInit, OnClientStarted {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(UpdateUtil.class);

    private static UpdateContext updateContext;

    @Override
    public void onModuleInit() {
        updateModProperties();
    }

    @Override
    public void onClientStarted(@NotNull Minecraft client) {
        checkForUpdates();
    }

    private static synchronized @NotNull UpdateContext getUpdateContext() {
        if (updateContext == null) {
            String versionTag = "v" + BazaarUtilsEnvironment.modContainer().getMetadata().getVersion().getFriendlyString();

            updateContext = new UpdateContext(
                    new BazaarUtilsGithubSource(),
                    UpdateTarget.deleteAndSaveInTheSameFolder(BazaarUtils.class),
                    CurrentVersion.ofTag(versionTag),
                    BazaarUtils.MOD_ID
            );
        }

        return updateContext;
    }

    public static void updateModProperties() {
        ModMetadata metadata = BazaarUtilsEnvironment.modContainer().getMetadata();

        CustomValue updateNotesValue = metadata.getCustomValue("latestMinorUpdateNotes");
        if (updateNotesValue != null) {
            MetadataConfig.UPDATE_NOTES = updateNotesValue.getAsString();
        }

        String oldVersion = MetadataConfig.MOD_VERSION;
        String currentVersion = metadata.getVersion().getFriendlyString();
        MetadataConfig.MOD_VERSION = currentVersion;

        if (isMajorOrMinorUpgrade(oldVersion, currentVersion)) {
            MetadataConfig.SIGNIFICANT_VERSION_UPGRADE = true;
        }

        ConfigUtil.scheduleConfigSave();
    }

    /**
     * Checks if the new version is a major or minor upgrade compared to the old version.
     * This ignores patch updates and pre-release suffixes.
     */
    private static boolean isMajorOrMinorUpgrade(@Nullable String oldRaw, @Nullable String newRaw) {
        if (oldRaw == null || oldRaw.isBlank() || newRaw == null || newRaw.isBlank()) return false;

        try {
            Version oldVersion = Version.parse(stripLeadingV(oldRaw));
            Version newVersion = Version.parse(stripLeadingV(newRaw));

            if (!(oldVersion instanceof SemanticVersion oldSemantic && newVersion instanceof SemanticVersion newSemantic)) {
                return false;
            }

            int oldMajor = oldSemantic.getVersionComponent(0);
            int oldMinor = oldSemantic.getVersionComponent(1);

            int newMajor = newSemantic.getVersionComponent(0);
            int newMinor = newSemantic.getVersionComponent(1);

            return newMinor > oldMinor || newMajor > oldMajor;
        } catch (Exception exception) {
            LOG.warn("Could not compare versions '{}' and '{}'", oldRaw, newRaw, exception);

            return false;
        }
    }

    public static @NotNull UpdateStream getUpdateStream() {
        return UpdateStream.fromVersion(MetadataConfig.MOD_VERSION);
    }

    public static void checkForUpdates() {
        if (DeveloperTools.IS_DEV) {
            LOG.debug("Skipping self-update check: development environment.");

            return;
        }

        CompletableFuture.runAsync(() -> {
            UpdateContext context = getUpdateContext();
            context.cleanup();

            context.checkUpdate(getUpdateStream().toAutoUpdateKey())
                    .thenCompose(update -> {
                        if (!update.isUpdateAvailable()) {
                            LOG.debug("Already up to date.");

                            return CompletableFuture.completedFuture(null);
                        }

                        if (BUConfig.AUTOMATIC_UPDATES_TOGGLE) {
                            return update.launchUpdate().thenRun(() -> PlayerChat.info("Update downloaded! Restart to apply."));
                        } else {
                            PlayerChat.info(
                                    "A new Bazaar Utils version is available! " +
                                            "Download it from Modrinth/GitHub, or enable auto-update in settings."
                            );

                            return CompletableFuture.completedFuture(null);
                        }
                    })
                    .exceptionally(exception -> {
                        LOG.warn("Update check failed", exception);

                        return null;
                    });

        }, BazaarUtilsWorkerExecutor.shared()).exceptionally(exception -> {
            LOG.warn("Update check initialization failed", exception);

            return null;
        });
    }

    private static @NotNull String stripLeadingV(@NotNull String version) {
        return (version.startsWith("v") || version.startsWith("V"))
                ? version.substring(1)
                : version;
    }
}
