package com.github.mkram17.bazaarutils;

import com.github.mkram17.bazaarutils.config.util.ConfigUtil;
import com.github.mkram17.bazaarutils.generated.*;
import com.github.mkram17.bazaarutils.misc.BUCompatibilityHelper;
import com.github.mkram17.bazaarutils.utils.APIUtil;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemsRepo;
import com.github.mkram17.bazaarutils.utils.update.UpdateUtil;
import com.teamresourceful.resourcefulconfig.api.loader.Configurator;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfig;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.minecraft.client.Minecraft;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tech.thatgravyboat.repolib.api.RepoAPI;
import tech.thatgravyboat.repolib.api.RepoStatus;
import tech.thatgravyboat.skyblockapi.api.SkyBlockAPI;
import tech.thatgravyboat.skyblockapi.api.events.base.EventBus;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.misc.RepoStatusEvent;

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

    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_NAME);

    public static final ModContainer MOD_CONTAINER = FabricLoader.getInstance().getModContainer(MOD_ID).orElseThrow();

    public static final Configurator CONFIGURATOR = new Configurator(MOD_ID);

    public static final ResourcefulConfig CONFIG = ConfigUtil.register(CONFIGURATOR);

    public static EventBus EVENT_BUS = SkyBlockAPI.getEventBus();
    // Daemon thread: a non-daemon executor that is never shut down keeps the JVM alive after the
    // client stops, so the client shutdown watchdog fires and reports a crash on quit.
    public static ScheduledExecutorService BUExecutorService = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, MOD_NAME + " Executor");
        thread.setDaemon(true);
        return thread;
    });

    static {
        BazaarUtilsPreInitModules.init();
    }

    @Override
    public void onInitializeClient() {
        EVENT_BUS.register(this);

        // Stop our background threads when the client stops. The Hypixel API client's cached thread
        // pool is non-daemon and would otherwise keep the JVM alive until its keep-alive expires.
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            APIUtil.API.shutdown();
            BUExecutorService.shutdownNow();
        });

        BUCompatibilityHelper.initializePatches();

        UpdateUtil.updateModProperties();

        BazaarUtilsCommands.init();

        BazaarUtilsModules.init();

        BazaarUtilsItemModifiers.init();

        // Persisted orders are decoded through Order.CODEC, which runs the Order constructor and
        // therefore subscribes them to the event bus already — no explicit subscription pass needed.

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
            LOGGER.warn("SkyblockAPI repo did not load successfully (status: {}); continuing with late init anyway.", event.getStatus());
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
                Util.tickExecuteLater(1, ItemsRepo::buildSkyBlockItemsCache);
            });
        }
    }
}