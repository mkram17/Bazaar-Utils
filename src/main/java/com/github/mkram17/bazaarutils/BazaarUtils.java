package com.github.mkram17.bazaarutils;

import com.github.mkram17.bazaarutils.config.BazaarUtilsConfig;
import com.github.mkram17.bazaarutils.config.hidden.MetadataConfig;
import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.api.BazaarUtilsApiProvider;
import com.github.mkram17.bazaarutils.core.compat.CompatRegistry;
import com.github.mkram17.bazaarutils.core.lifecycle.OnRepoReady;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModuleManager;
import com.github.mkram17.bazaarutils.core.module.BootstrapSummary;
import com.github.mkram17.bazaarutils.core.module.InitPhase;
import com.github.mkram17.bazaarutils.core.module.generated.BazaarUtilsBootstrapPlan;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversions;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.FabricEnvironment;
import com.github.mkram17.bazaarutils.utils.debug.DebugDump;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemsRepo;

import com.teamresourceful.resourcefulconfig.api.loader.Configurator;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfig;
import net.fabricmc.api.ClientModInitializer;
import org.jspecify.annotations.NullMarked;
import tech.thatgravyboat.repolib.api.RepoAPI;
import tech.thatgravyboat.skyblockapi.api.SkyBlockAPI;
import tech.thatgravyboat.skyblockapi.api.events.base.EventBus;
import tech.thatgravyboat.skyblockapi.helpers.McPlayer;

import java.time.Instant;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Client entrypoint bootstrapping {@code @BazaarUtilsModule} instances through a phased
 * compile-time-generated {@link BazaarUtilsBootstrapPlan}.
 */
@NullMarked
public final class BazaarUtils implements ClientModInitializer {
    public static final String MOD_ID = "bazaarutils";
    public static final String MOD_NAME = "Bazaar Utils";

    public static final String DISCORD_LINK = "https://discord.gg/xDKjvm5hQd";
    public static final String MODRINTH_LINK = "https://modrinth.com/mod/bazaar-utils";
    public static final String GITHUB_LINK = "https://github.com/mkram17/Bazaar-Utils";
    public static final String CHANGELOG_LINK = MODRINTH_LINK + "/changelog";

    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.root();

    private static final Configurator CONFIGURATOR = new Configurator(MOD_ID);
    public static final ResourcefulConfig CONFIG = BazaarUtilsConfig.register(CONFIGURATOR);

    public static final EventBus EVENT_BUS = SkyBlockAPI.getEventBus();

    private static final BazaarUtilsModuleManager MODULE_MANAGER = new BazaarUtilsModuleManager(new BazaarUtilsBootstrapPlan(), EVENT_BUS);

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

    public static final DebugDumpTopic GENERAL_TOPIC =
            DebugDumpTopic.of("system/general", "General");

    @DebugDump(priority = Priority.FIRST)
    public static DebugDumpEntry generalDump(CompatRegistry compatRegistry) {
        return DebugDumpEntry.live(GENERAL_TOPIC, dump -> {
            String modVersion = FabricEnvironment.self().versionString();
            String mcVersion = FabricEnvironment.getMod("minecraft").versionString();
            String loaderVersion = FabricEnvironment.getMod("fabricloader").versionString();
            String sbapiVersion = FabricEnvironment.getMod("skyblock-api").versionString();

            String playerName = McPlayer.INSTANCE.getName();
            if (playerName.isBlank()) {
                playerName = "<none>";
            }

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

            Stream<String> devOverrides = DeveloperTools.overrides()
                    .filter(DeveloperTools.EntryState::isActive)
                    .map(DeveloperTools.EntryState::describe);
            Stream<String> jvmDebugFlag = Boolean.getBoolean(BazaarUtilsLogger.DEBUG_LOG_PROPERTY)
                    ? Stream.of("-D" + BazaarUtilsLogger.DEBUG_LOG_PROPERTY + "=true")
                    : Stream.empty();
            String overridesSummary = Stream.concat(devOverrides, jvmDebugFlag)
                    .collect(Collectors.collectingAndThen(
                            Collectors.joining(", "),
                            joined -> joined.isEmpty() ? "none" : joined));

            Map<InitPhase, Integer> phaseCounts = MODULE_MANAGER.phaseCounts();
            BootstrapSummary summary = MODULE_MANAGER.summary();

            String modulesSummary = "%d entries (%d PRE_INIT, %d MAIN, %d LATE_INIT), %d bindings"
                    .formatted(
                            MODULE_MANAGER.totalCount(),
                            phaseCounts.getOrDefault(InitPhase.PRE_INIT, 0),
                            phaseCounts.getOrDefault(InitPhase.MAIN, 0),
                            phaseCounts.getOrDefault(InitPhase.LATE_INIT, 0),
                            summary.totalBindings());

            String compatSummary = formatStatusMap(compatRegistry.statuses());
            String extensionsSummary = formatStatusMap(BazaarUtilsApiProvider.extensionStatuses());

            dump.field("Timestamp", Instant.now())
                    .field("Version", "%s (MC %s, Fabric %s, SBAPI %s)".formatted(modVersion, mcVersion, loaderVersion, sbapiVersion))
                    .field("Repo Ready", OnRepoReady.isReady())
                    .field("Profile", playerName + " / " + profileName)
                    .field("Modules", modulesSummary)
                    .field("Compat", compatSummary)
                    .field("Extensions", extensionsSummary)
                    .field("Conversions", conversionsSummary)
                    .field("ItemsRepo", itemsRepoSummary)
                    .field("Dev Overrides", overridesSummary);
        }).includeInErrorReports();
    }

    private static String formatStatusMap(Map<String, ? extends Describable> statuses) {
        if (statuses.isEmpty()) return "none";

        return statuses.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue().describe())
                .collect(Collectors.joining(", "));
    }
}
