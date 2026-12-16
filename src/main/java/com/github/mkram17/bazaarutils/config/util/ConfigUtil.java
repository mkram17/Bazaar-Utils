package com.github.mkram17.bazaarutils.config.util;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.config.BUConfig;
import com.github.mkram17.bazaarutils.config.patcher.ConfigPatches;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.utils.minecraft.TickScheduler;
import com.github.mkram17.bazaarutils.utils.annotations.modules.PreInitModule;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulconfig.api.client.ResourcefulConfigScreen;
import com.teamresourceful.resourcefulconfig.api.loader.Configurator;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfig;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfigElement;
import com.teamresourceful.resourcefulconfig.api.types.elements.ResourcefulConfigEntryElement;
import com.teamresourceful.resourcefulconfig.client.ConfigScreen;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.UnaryOperator;

import static com.github.mkram17.bazaarutils.BazaarUtils.CONFIGURATOR;

public final class ConfigUtil {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(ConfigUtil.class);

    public static final int VERSION = 1;

    public static final Map<Integer, UnaryOperator<JsonObject>> PATCHES = ConfigPatches.loadPatches();

    private static final AtomicBoolean CONFIG_SAVE_SCHEDULED = new AtomicBoolean(false);

    private ConfigUtil() {}

    /** {@code MetadataConfig}'s category id — internal bookkeeping that a reset must leave alone. */
    private static final String METADATA_CATEGORY = "metadata_config";

    public static @NotNull Screen createGUI(@NotNull Screen parent) {
        return ResourcefulConfigScreen.make(BazaarUtils.CONFIG)
                .withParent(parent)
                .build();
    }

    public static void openGUI() {
        Minecraft client = Minecraft.getInstance();
        Screen parent = client.gui.screen();
        client.schedule(() -> client.gui.setScreen(createGUI(parent)));
    }

    /**
     * Restores every user-facing setting to the default it was declared with.
     *
     * <p>{@link #METADATA_CATEGORY} is skipped: it holds the installed version, the resource SHA and
     * the first-load flag, so clearing it would re-run first-launch behaviour and force a full
     * resource re-download.
     *
     * <p>Writes straight through rather than via {@link #scheduleConfigSave()} — a reset should be on
     * disk before the player has a chance to quit.
     */
    public static void resetToDefaults() {
        resetElementsOf(BazaarUtils.CONFIG);

        CONFIG_SAVE_SCHEDULED.set(false);
        CONFIGURATOR.saveConfig(BUConfig.class);
    }

    private static void resetElementsOf(@NotNull ResourcefulConfig config) {
        for (ResourcefulConfigElement element : config.elements()) {
            // Buttons and separators are their own element types, so this only touches real values.
            if (element instanceof ResourcefulConfigEntryElement entry) entry.entry().reset();
        }

        config.categories().forEach((id, category) -> {
            if (METADATA_CATEGORY.equals(id)) return;

            resetElementsOf(category);
        });
    }

    /**
     * Confirms before {@link #resetToDefaults()}, then refreshes the open settings screen so the
     * restored values are visible. The other reset buttons in this config each undo one feature;
     * this one undoes everything, so it asks first.
     */
    public static void confirmResetToDefaults() {
        Minecraft client = Minecraft.getInstance();
        Screen parent = client.gui.screen();

        client.gui.setScreen(new ConfirmScreen(
                confirmed -> {
                    if (confirmed) resetToDefaults();

                    client.gui.setScreen(parent);

                    if (confirmed && parent instanceof ConfigScreen screen) screen.updateOptions();
                },
                Component.translatable("bazaarutils.config.reset_config.confirm.title"),
                Component.translatable("bazaarutils.config.reset_config.confirm.message")
        ));
    }

    /** Coalesces save requests into one save after 20 client ticks; requires ticking to complete. */
    public static void scheduleConfigSave() {
        if (CONFIG_SAVE_SCHEDULED.compareAndSet(false, true)) {
            TickScheduler.schedule(20, () -> { // 1 second
                if (!CONFIG_SAVE_SCHEDULED.compareAndSet(true, false)) return;
                CONFIGURATOR.saveConfig(BUConfig.class);
            });
        }
    }

    /** Synchronously flushes any pending scheduled config save (e.g., on client shutdown). */
    public static void flushPendingSave() {
        if (CONFIG_SAVE_SCHEDULED.compareAndSet(true, false)) {
            CONFIGURATOR.saveConfig(BUConfig.class);
        }
    }

    /** Ensures scheduled config edits are written to disk before client shutdown. */
    @PreInitModule
    public static final class ShutdownFlushListener extends BUListener {
        @Override
        protected void registerFabricEvents() {
            ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
                try {
                    flushPendingSave();
                } catch (Exception e) {
                    PlayerChat.errorSilent(
                            LOG,
                            "config-shutdown-flush",
                            "Failed to flush pending config save during client shutdown",
                            e,
                            ErrorReport.create());
                }
            });
        }
    }

    /** Returns widgets appended by build-injected RegisterWidget factories. */
    public static @NotNull List<AbstractWidget> getWidgets(){
        List<AbstractWidget> widgets = new ArrayList<>();
        //automatically added using @RegisterWidget annotation
        return widgets;
    }

    public static @NotNull ResourcefulConfig register(@NotNull Configurator configurator) {
        if (PATCHES.size() + 1 != VERSION) {
            throw new IllegalStateException(
                    "BUConfig VERSION (" + VERSION + ") is out of sync with patch count " +
                            "— expected VERSION = " + (PATCHES.size() + 1)
            );
        }

        configurator.register(BUConfig.class, event ->
                PATCHES.forEach((version, patch) ->
                        event.register(version, json -> {
                            LOG.info("Applying patch {}", version);
                            JsonObject result = patch.apply(json);
                            LOG.info("Patch {} applied successfully", version);

                            return result;
                        })
                )
        );

        return configurator.getConfig(BUConfig.class);
    }
}
