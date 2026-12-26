package com.github.mkram17.bazaarutils;

import com.github.mkram17.bazaarutils.config.hidden.MetadataConfig;
import com.github.mkram17.bazaarutils.config.util.ConfigUtil;
import com.github.mkram17.bazaarutils.core.compat.CompatRegistry;
import com.github.mkram17.bazaarutils.core.compat.CompatStatus;
import com.github.mkram17.bazaarutils.core.lifecycle.OnRepoReady;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModuleManager;
import com.github.mkram17.bazaarutils.core.module.BootstrapSummary;
import com.github.mkram17.bazaarutils.core.module.InitPhase;
import com.github.mkram17.bazaarutils.core.module.generated.BazaarUtilsBootstrapPlan;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversions;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.debug.DebugDump;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemsRepo;
import com.teamresourceful.resourcefulconfig.api.loader.Configurator;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfig;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.repolib.api.RepoAPI;
import tech.thatgravyboat.skyblockapi.api.SkyBlockAPI;
import tech.thatgravyboat.skyblockapi.api.events.base.EventBus;
import tech.thatgravyboat.skyblockapi.helpers.McPlayer;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Client entrypoint bootstrapping {@code @BazaarUtilsModule} instances through a phased
 * compile-time-generated {@link BazaarUtilsBootstrapPlan}.
 */
public class BazaarUtils implements ClientModInitializer {
    public static final String MOD_ID = "bazaarutils";
    public static final String MOD_NAME = "Bazaar Utils";

    public static final String DISCORD_LINK = "https://discord.gg/xDKjvm5hQd";
    public static final String CHANGELOG_LINK = "https://modrinth.com/mod/bazaar-utils/changelog";

    public static final BazaarUtilsLogger LOG = BazaarUtilsLogger.root();
    public static final ModContainer MOD_CONTAINER = FabricLoader.getInstance().getModContainer(MOD_ID).orElseThrow();
    public static final Configurator CONFIGURATOR = new Configurator(MOD_ID);
    public static final ResourcefulConfig CONFIG = ConfigUtil.register(CONFIGURATOR);
    public static final EventBus EVENT_BUS = SkyBlockAPI.getEventBus();

    private static final BazaarUtilsModuleManager MODULE_MANAGER =
            new BazaarUtilsModuleManager(new BazaarUtilsBootstrapPlan(), EVENT_BUS);

    static {
        MODULE_MANAGER.activate(InitPhase.PRE_INIT);
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    @Override
    public void onInitializeClient() {
        MODULE_MANAGER.activate(InitPhase.MAIN, InitPhase.LATE_INIT);

        LOG.info("Client initialization complete (repoInitialized={}, modules={}, bindings={})",
                RepoAPI.isInitialized(), MODULE_MANAGER.totalCount(), MODULE_MANAGER.summary().totalBindings());
    }

    // ── Debug ─────────────────────────────────────────────────────────────────

    @DebugDump
    public static @NotNull DebugDumpEntry generalDump(@NotNull CompatRegistry compatRegistry) {
        return DebugDumpTopic.GENERAL.live(dump -> {
            String modVersion = MOD_CONTAINER.getMetadata().getVersion().getFriendlyString();
            String mcVersion = modVersion("minecraft");
            String loaderVersion = modVersion("fabricloader");
            String sbapiVersion = modVersion("skyblock-api");

            String playerName = McPlayer.INSTANCE.getName();
            if (playerName == null || playerName.isBlank()) playerName = "<none>";
            String profileName = ProfileKey.current().map(ProfileKey::profileName).orElse("<none>");

            String conversionsSummary = BazaarConversions.isLoaded()
                    ? "loaded (%d items, sha: %s)".formatted(
                            BazaarConversions.getNameToProductIdCache().size(),
                            MetadataConfig.RESOURCES_SHA.isBlank() ? "<none>" : MetadataConfig.RESOURCES_SHA)
                    : "not loaded";

            String itemsRepoSummary = "%s (inHypixel: %s, resolvedCache: %d)".formatted(
                    ItemsRepo.isReady() ? "ready" : "not ready",
                    ItemsRepo.isInHypixelSession(),
                    ItemsRepo.resolvedCacheSize());

            List<String> overrides = new ArrayList<>(DeveloperTools.activeOverrides());
            if (Boolean.getBoolean(BazaarUtilsLogger.DEBUG_LOG_PROPERTY)) {
                overrides.add("-D" + BazaarUtilsLogger.DEBUG_LOG_PROPERTY + "=true");
            }
            String overridesSummary = overrides.isEmpty() ? "none" : String.join(", ", overrides);

            Map<InitPhase, Integer> phaseCounts = MODULE_MANAGER.phaseCounts();
            BootstrapSummary summary = MODULE_MANAGER.summary();
            Map<InitPhase, Integer> bindingsByPhase = summary.bindingsByPhase();

            String modulesSummary = "Entries: %d (PRE_INIT=%d, MAIN=%d, LATE_INIT=%d) | Bindings: %d (PRE_INIT=%d, MAIN=%d, LATE_INIT=%d)"
                    .formatted(
                            MODULE_MANAGER.totalCount(),
                            phaseCounts.get(InitPhase.PRE_INIT),
                            phaseCounts.get(InitPhase.MAIN),
                            phaseCounts.get(InitPhase.LATE_INIT),
                            summary.totalBindings(),
                            bindingsByPhase.getOrDefault(InitPhase.PRE_INIT, 0),
                            bindingsByPhase.getOrDefault(InitPhase.MAIN, 0),
                            bindingsByPhase.getOrDefault(InitPhase.LATE_INIT, 0));

            String stereotypesSummary = summary.stereotypeCounts().entrySet().stream()
                    .map(entry -> entry.getKey() + ": " + entry.getValue())
                    .collect(Collectors.joining(" | "));
            if (stereotypesSummary.isEmpty()) stereotypesSummary = "none";

            String wiredListsSummary = summary.injectedListCounts().entrySet().stream()
                    .map(entry -> entry.getKey().getSimpleName() + ": " + entry.getValue())
                    .collect(Collectors.joining(" | "));
            if (wiredListsSummary.isEmpty()) wiredListsSummary = "none";

            String compatSummary = compatRegistry.statuses().entrySet().stream()
                    .map(entry -> entry.getKey() + "=" + formatCompatStatus(entry.getValue()))
                    .collect(Collectors.joining(", "));
            if (compatSummary.isEmpty()) compatSummary = "none";

            dump.field("Timestamp", Instant.now())
                    .field("Version", "%s (MC %s, Fabric %s, SBAPI %s)".formatted(modVersion, mcVersion, loaderVersion, sbapiVersion))
                    .field("Repo Ready", OnRepoReady.isReady())
                    .field("Profile", playerName + " / " + profileName)
                    .field("Modules", modulesSummary)
                    .field("Stereotypes", stereotypesSummary)
                    .field("Wired Lists", wiredListsSummary)
                    .field("Compat", compatSummary)
                    .field("Conversions", conversionsSummary)
                    .field("ItemsRepo", itemsRepoSummary)
                    .field("Dev Overrides", overridesSummary);
        });
    }

    // ── Internal Helpers ──────────────────────────────────────────────────────

    private static @NotNull String modVersion(@NotNull String modId) {
        return FabricLoader.getInstance()
                .getModContainer(modId)
                .map(container -> container.getMetadata().getVersion().getFriendlyString())
                .orElse("unknown");
    }

    private static @NotNull String formatCompatStatus(@NotNull CompatStatus status) {
        return switch (status) {
            case CompatStatus.Active active -> "Active(" + active.modId() + " " + active.detectedVersion().getFriendlyString() + ")";
            case CompatStatus.ModAbsent absent -> "ModAbsent(" + absent.modId() + ")";
            case CompatStatus.VersionMismatch mismatch -> "VersionMismatch(" + mismatch.modId() + " "
                    + mismatch.detectedVersion().getFriendlyString() + " !~ " + mismatch.expectedRange() + ")";
            case CompatStatus.Failed failed -> "Failed(" + failed.modId() + ": " + failed.reason() + ")";
        };
    }
}
