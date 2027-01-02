package com.github.mkram17.bazaarutils.config;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.config.features.chat.ChatConfig;
import com.github.mkram17.bazaarutils.config.features.gui.ButtonsConfig;
import com.github.mkram17.bazaarutils.config.features.gui.InventoryConfig;
import com.github.mkram17.bazaarutils.config.features.gui.OverlaysConfig;
import com.github.mkram17.bazaarutils.config.features.notification.NotificationsConfig;
import com.github.mkram17.bazaarutils.config.hidden.MetadataConfig;
import com.github.mkram17.bazaarutils.config.patcher.ConfigPatches;
import com.github.mkram17.bazaarutils.config.util.api.ConfigNode;
import com.github.mkram17.bazaarutils.config.util.api.ConfigRegistrar;
import com.github.mkram17.bazaarutils.config.util.api.annotations.PreserveOnReset;
import com.github.mkram17.bazaarutils.config.util.api.annotations.ShowIf;
import com.github.mkram17.bazaarutils.config.util.api.conditions.AdvancedConfigurationMode;
import com.github.mkram17.bazaarutils.config.util.api.conditions.ConfigCondition;
import com.github.mkram17.bazaarutils.config.util.client.ConfigNavigation;
import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.lifecycle.FlushableIO;
import com.github.mkram17.bazaarutils.features.ItemModifiers;
import com.github.mkram17.bazaarutils.utils.minecraft.TickScheduler;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets.WidgetManager;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ModifyIndicator;
import com.github.mkram17.bazaarutils.utils.update.UpdateChannel;

import com.teamresourceful.resourcefulconfig.api.annotations.Comment;
import com.teamresourceful.resourcefulconfig.api.annotations.Config;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigButton;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigEntry;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigInfo;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigOption;
import com.teamresourceful.resourcefulconfig.api.loader.Configurator;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfig;
import com.teamresourceful.resourcefulconfig.api.types.entries.Observable;
import com.teamresourceful.resourcefulconfig.client.ConfigScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.NullMarked;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.github.mkram17.bazaarutils.BazaarUtils.MOD_ID;

/** Global settings under config/bazaarutils/; profile-specific order data is stored separately. */
@NullMarked
@Config(
        value = BazaarUtilsConfig.ID,
        categories = {
                MetadataConfig.class,
                ChatConfig.class,
                ButtonsConfig.class,
                InventoryConfig.class,
                OverlaysConfig.class,
                NotificationsConfig.class,
        },
        version = BazaarUtilsConfig.VERSION
)
@ConfigInfo(
        title = "Bazaar Utils",
        titleTranslation = "bazaarutils.config.general.info.title",
        description = "A QOL mod for Hypixel Skyblock focused on the bazaar.",
        descriptionTranslation = "bazaarutils.config.general.info.description",
        links = {
                @ConfigInfo.Link(
                        value = BazaarUtils.DISCORD_LINK,
                        icon = "help-circle",
                        text = "Discord",
                        textTranslation = "bazaarutils.config.general.info.links.discord"
                ),
                @ConfigInfo.Link(
                        value = BazaarUtils.MODRINTH_LINK,
                        icon = "modrinth",
                        text = "Modrinth",
                        textTranslation = "bazaarutils.config.general.info.links.modrinth"
                ),
                @ConfigInfo.Link(
                        value = BazaarUtils.GITHUB_LINK,
                        icon = "github",
                        text = "GitHub",
                        textTranslation = "bazaarutils.config.general.info.links.github"
                )
        }
)
public final class BazaarUtilsConfig {
    private BazaarUtilsConfig() {}

    public static final String ID = MOD_ID + "/config";
    public static final int VERSION = 1;

    private static final GenerationKeyed.Counter GENERATION = GenerationKeyed.counter();
    private static final AtomicBoolean SAVE_SCHEDULED = new AtomicBoolean(false);

    /** Ensures scheduled config edits are written to disk before client shutdown. */
    @FlushableIO.Managed(priority = Priority.HIGH)
    public static final FlushableIO ON_STOPPING = FlushableIO.of("config", BazaarUtilsConfig::flushPendingSave);

    /** Pull-only generation advancing on config edits, resets, or scheduled saves. */
    public static Generation generation() {
        return Generation.of(GENERATION);
    }

    public static void notifyChanged() {
        GENERATION.bump();
        ItemModifiers.refreshAll();
        WidgetManager.refresh();
    }

    public static ResourcefulConfig register(Configurator configurator) {
        return ConfigRegistrar.register(BazaarUtilsConfig.class, configurator, ConfigPatches.load());
    }

    @ConfigEntry(
            id = "advanced_configuration_mode",
            translation = "bazaarutils.config.general.advanced_configuration_mode.label"
    )
    @Comment(
            value = "Certain feature customization is hidden away from a normal configuration of the mod as they're options generally of no interest. Here you can toggle to see and configure them as well.",
            translation = "bazaarutils.config.general.advanced_configuration_mode.hint"
    )
    @ConfigOption.Separator(
            value = "bazaarutils.config.general.separator.label",
            description = "bazaarutils.config.general.separator.hint"
    )
    public static Observable<Boolean> ADVANCED_CONFIGURATION_TOGGLE = Observable.of(false);

    @ConfigEntry(
            id = "developer_mode",
            translation = "bazaarutils.config.general.developer_mode.label"
    )
    @Comment(
            value = "Global toggle for all developer related functionalities/utilities.",
            translation = "bazaarutils.config.general.developer_mode.hint"
    )
    @ShowIf(AdvancedConfigurationMode.class)
    public static Observable<Boolean> DEVELOPER_MODE_TOGGLE = Observable.of(false);

    @ConfigEntry(
            id = "automatic_updates",
            translation = "bazaarutils.config.general.automatic_updates.label"
    )
    @Comment(
            value = "Automatically update the mod when an update is found.",
            translation = "bazaarutils.config.general.automatic_updates.hint"
    )
    public static Observable<Boolean> AUTOMATIC_UPDATES_TOGGLE = Observable.of(true);

    @ConfigEntry(
            id = "update_channel",
            translation = "bazaarutils.config.general.update_channel.label"
    )
    @Comment(
            value = "Release channel to check for updates. Auto matches your currently installed version.",
            translation = "bazaarutils.config.general.update_channel.hint"
    )
    @ConfigOption.SearchTerm({"update", "channel", "auto", "release", "stable", "beta", "alpha"})
    @ShowIf({ WhenAutomaticUpdatesEnabled.class, AdvancedConfigurationMode.class })
    public static UpdateChannel UPDATE_CHANNEL = UpdateChannel.AUTO;

    @ConfigEntry(
            id = "modify_indicator",
            translation = "bazaarutils.config.general.modify_indicator.label"
    )
    @Comment(
            value = "Items modified by Bazaar Utils will have a small indicator. Customize how it appears.",
            translation = "bazaarutils.config.general.modify_indicator.hint"
    )
    @ConfigOption.SearchTerm({"indicator", "mark", "lore", "modified"})
    public static ModifyIndicator MODIFY_INDICATOR = ModifyIndicator.AT_MODIFICATION;

    @ConfigButton(
            text = "bazaarutils.ui.action.reset",
            title = "bazaarutils.config.general.reset.label"
    )
    @Comment("bazaarutils.config.general.reset.hint")
    public static final Runnable RESET_CONFIG_BUTTON = BazaarUtilsConfig::confirmResetToDefaults;

    @ConfigEntry(
            id = "activity_retention_days",
            translation = "bazaarutils.config.general.data_policy.activity_retention_days.label"
    )
    @Comment(
            value = "How many days recorded Bazaar activity is kept before being pruned (minimum 2 days / 48 hours, maximum 365 days).",
            translation = "bazaarutils.config.general.data_policy.activity_retention_days.hint"
    )
    @ConfigOption.Separator(
            value = "bazaarutils.config.general.data_policy.separator.label",
            description = "bazaarutils.config.general.data_policy.separator.hint"
    )
    @ConfigOption.Range(min = 2, max = 365)
    @ConfigOption.SearchTerm({"activity", "retention", "history", "prune", "data", "policy", "days"})
    public static int ACTIVITY_RETENTION_DAYS = 14;

    public static long activityRetentionMs() {
        return Math.clamp(ACTIVITY_RETENTION_DAYS, 2, 365) * 86_400_000L;
    }

    public static void open() {
        ConfigNavigation.open(BazaarUtils.CONFIG);
    }

    /**
     * Restores every user-facing setting to the default it was declared with, skipping any
     * element or category marked with {@code @PreserveOnReset}.
     *
     * <p>Writes straight through rather than via {@link #scheduleSave()} — a reset should be on
     * disk before the player has a chance to quit.
     */
    public static void resetToDefaults() {
        ConfigNode.root(BazaarUtils.CONFIG).reset(PreserveOnReset.PREDICATE);

        SAVE_SCHEDULED.set(false);
        BazaarUtils.CONFIG.save();
        GENERATION.bump();
        ItemModifiers.refreshAll();
        WidgetManager.refresh();
    }

    /**
     * Confirms before {@link #resetToDefaults()}, then refreshes the open settings screen so the
     * restored values are visible. The other reset buttons in this config each undo one feature;
     * this one undoes everything, so it asks first.
     */
    private static void confirmResetToDefaults() {
        Minecraft client = Minecraft.getInstance();
        Screen parent = client.gui.screen();

        client.gui.setScreen(new ConfirmScreen(
                confirmed -> {
                    if (confirmed) {
                        resetToDefaults();
                    }

                    client.gui.setScreen(parent);

                    if (confirmed && parent instanceof ConfigScreen screen) {
                        screen.updateOptions();
                    }
                },
                Component.translatable("bazaarutils.config.general.reset.confirm.title"),
                Component.translatable("bazaarutils.config.general.reset.confirm.message")
        ));
    }

    /** Coalesces save requests into one save after 20 client ticks; requires ticking to complete. */
    public static void scheduleSave() {
        GENERATION.bump();
        if (SAVE_SCHEDULED.compareAndSet(false, true)) {
            TickScheduler.schedule(20, () -> { // 1 second
                if (!SAVE_SCHEDULED.compareAndSet(true, false)) return;
                BazaarUtils.CONFIG.save();
            });
        }
    }

    /** Synchronously flushes any pending scheduled config save (e.g., on client shutdown). */
    public static void flushPendingSave() {
        if (SAVE_SCHEDULED.compareAndSet(true, false)) {
            BazaarUtils.CONFIG.save();
        }
    }

    public static final class WhenAutomaticUpdatesEnabled implements ConfigCondition {
        @Override
        public boolean shouldShow(Optional<?> instance) {
            return AUTOMATIC_UPDATES_TOGGLE.get();
        }
    }
}
