package com.github.mkram17.bazaarutils.config;

import com.github.mkram17.bazaarutils.config.features.chat.ChatConfig;
import com.github.mkram17.bazaarutils.config.features.gui.ButtonsConfig;
import com.github.mkram17.bazaarutils.config.features.gui.InventoryConfig;
import com.github.mkram17.bazaarutils.config.features.gui.OverlaysConfig;
import com.github.mkram17.bazaarutils.config.features.notification.NotificationsConfig;
import com.github.mkram17.bazaarutils.config.hidden.MetadataConfig;
import com.github.mkram17.bazaarutils.config.util.ConfigUtil;
import com.github.mkram17.bazaarutils.config.util.api.annotations.ShowIf;
import com.github.mkram17.bazaarutils.config.util.api.conditions.AdvancedConfigurationMode;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ModifyIndicator;
import com.github.mkram17.bazaarutils.utils.update.UpdateChannel;

import com.teamresourceful.resourcefulconfig.api.annotations.Comment;
import com.teamresourceful.resourcefulconfig.api.annotations.Config;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigButton;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigEntry;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigInfo;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigOption;
import com.teamresourceful.resourcefulconfig.api.types.entries.Observable;
import org.jspecify.annotations.NullMarked;

import static com.github.mkram17.bazaarutils.BazaarUtils.MOD_ID;

/** Global settings under config/bazaarutils/; profile-specific order data is stored separately. */
@NullMarked
@Config(
        value = MOD_ID + "/config",
        categories = {
                MetadataConfig.class,
                ChatConfig.class,
                ButtonsConfig.class,
                InventoryConfig.class,
                OverlaysConfig.class,
                NotificationsConfig.class,
        },
        version = ConfigUtil.VERSION
)
@ConfigInfo(
        title = "Bazaar Utils",
        titleTranslation = "bazaarutils.config.general.info.title",
        description = "A QOL mod for Hypixel Skyblock focused on the bazaar.",
        descriptionTranslation = "bazaarutils.config.general.info.description",
        links = {
                @ConfigInfo.Link(
                        value = "https://modrinth.com/mod/bazaar-utils",
                        icon = "modrinth",
                        text = "Modrinth",
                        textTranslation = "bazaarutils.config.general.info.links.modrinth"
                )
        }
)
public final class BUConfig {

    private static final BUConfig INSTANCE = new BUConfig();

    public static BUConfig get(){
        return INSTANCE;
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
    public static boolean AUTOMATIC_UPDATES_TOGGLE = true;

    @ConfigEntry(
            id = "update_channel",
            translation = "bazaarutils.config.general.update_channel.label"
    )
    @Comment(
            value = "Release channel to check for updates. Auto matches your currently installed version.",
            translation = "bazaarutils.config.general.update_channel.hint"
    )
    @ConfigOption.SearchTerm({"update", "channel", "auto", "release", "stable", "beta", "alpha"})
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

    @ConfigButton(
            text = "bazaarutils.ui.action.reset",
            title = "bazaarutils.config.general.reset.label"
    )
    @Comment("bazaarutils.config.general.reset.hint")
    public static final Runnable RESET_CONFIG_BUTTON = ConfigUtil::confirmResetToDefaults;
}
