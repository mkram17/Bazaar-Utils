package com.github.mkram17.bazaarutils;

import com.github.mkram17.bazaarutils.config.hidden.MetadataConfig;
import com.github.mkram17.bazaarutils.config.util.ConfigUtil;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversions;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.features.dev.DeveloperTools;
import com.github.mkram17.bazaarutils.generated.*;
import com.github.mkram17.bazaarutils.misc.BUCompatibilityHelper;
import com.github.mkram17.bazaarutils.utils.minecraft.TickScheduler;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DebugDump;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpBuilder;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpProvider;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemsRepo;
import com.github.mkram17.bazaarutils.utils.update.UpdateUtil;
import com.teamresourceful.resourcefulconfig.api.loader.Configurator;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfig;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.NotNull;

import tech.thatgravyboat.repolib.api.RepoAPI;
import tech.thatgravyboat.repolib.api.RepoStatus;
import tech.thatgravyboat.skyblockapi.api.SkyBlockAPI;
import tech.thatgravyboat.skyblockapi.api.events.base.EventBus;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.misc.RepoStatusEvent;
import tech.thatgravyboat.skyblockapi.helpers.McPlayer;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Client entrypoint using generated module registries; Gradle appends RunOnInit calls.
 * Direct Java compilation omits those injected calls.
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

    public static final ScheduledExecutorService BUExecutorService = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "BazaarUtils-Worker");
        thread.setDaemon(true);

        return thread;
    });

    static {
        BazaarUtilsPreInitModules.init();
    }

    @Override
    public void onInitializeClient() {
        EVENT_BUS.register(this);

        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> BUExecutorService.shutdown());

        BUCompatibilityHelper.initializePatches();

        UpdateUtil.updateModProperties();

        BazaarUtilsCommands.init();

        BazaarUtilsModules.init();

        BazaarUtilsDataSources.init();
        BazaarUtilsItemModifiers.init();

        LOG.info("Client initialization complete (repoInitialized={})", RepoAPI.isInitialized());

        if (RepoAPI.isInitialized()) {
            lateInitialize();
        }
    }

    private static final AtomicBoolean lateInitDone = new AtomicBoolean(false);

    public static boolean isLateInitDone() {
        return lateInitDone.get();
    }

    @Subscription(event = RepoStatusEvent.class)
    public void onRepoStatus(RepoStatusEvent event) {
        if (event.getStatus() != RepoStatus.SUCCESS) {
            LOG.warn("SkyblockAPI repo did not load successfully (status: {}); continuing with late init anyway.", event.getStatus());
        }

        lateInitialize();
    }

    private void lateInitialize() {
        if (lateInitDone.compareAndSet(false, true)) {
            // The repo-status event is posted from repolib's async worker thread; marshal onto the
            // client thread before touching the (unsynchronized) event bus and command registration.
            Minecraft.getInstance().execute(() -> {
                BazaarUtilsLateInitModules.init();

                UpdateUtil.checkForUpdates();
                TickScheduler.schedule(1, ItemsRepo::buildSkyBlockItemsCache);
                LOG.info("Late initialization complete");
            });
        }
    }

    @DebugDump
    public static final DebugDumpProvider DEBUG_DUMP =
            DebugDumpProvider.of(DebugDumpTopic.GENERAL, 10, BazaarUtils::buildDebugDump);

    public static @NotNull DebugDumpBuilder.RootDump buildDebugDump() {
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

        DebugDumpBuilder.RootDump root = DebugDumpBuilder.root("Bazaar Utils - General");
        root.field("Timestamp", Instant.now())
                .field("Version", "%s (MC %s, Fabric %s, SBAPI %s)".formatted(modVersion, mcVersion, loaderVersion, sbapiVersion))
                .field("Late Init", isLateInitDone())
                .field("Profile", playerName + " / " + profileName)
                .field("Registries",
                        "Modules: %d | PreInit: %d | LateInit: %d | DataSources: %d | Commands: %d | DebugDumps: %d | DeveloperTools: %d | ItemModifiers: %d"
                                .formatted(
                                        BazaarUtilsModules.collected.size(),
                                        BazaarUtilsPreInitModules.collected.size(),
                                        BazaarUtilsLateInitModules.collected.size(),
                                        BazaarUtilsDataSources.collected.size(),
                                        BazaarUtilsCommands.collected.size(),
                                        BazaarUtilsDebugDumps.collected.size(),
                                        BazaarUtilsDeveloperTools.collected.size(),
                                        BazaarUtilsItemModifiers.collected.size()))
                .field("Conversions", conversionsSummary)
                .field("ItemsRepo", itemsRepoSummary)
                .field("Dev Overrides", overridesSummary);
        return root;
    }

    public static @NotNull String modVersion(@NotNull String modId) {
        return FabricLoader.getInstance()
                .getModContainer(modId)
                .map(container -> container.getMetadata().getVersion().getFriendlyString())
                .orElse("unknown");
    }

}