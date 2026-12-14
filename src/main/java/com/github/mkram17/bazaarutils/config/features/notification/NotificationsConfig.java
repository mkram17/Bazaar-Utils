package com.github.mkram17.bazaarutils.config.features.notification;

import com.github.mkram17.bazaarutils.config.util.api.annotations.ShowIf;
import com.github.mkram17.bazaarutils.config.util.api.conditions.AdvancedConfigurationMode;
import com.github.mkram17.bazaarutils.config.util.api.conditions.ConfigCondition;
import com.github.mkram17.bazaarutils.features.notification.order.OrderNotificationTopic;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.AudioSource;
import com.github.mkram17.bazaarutils.utils.notifications.BusPayload;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationBusType;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationCondition;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationRoute;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationTopic;
import com.teamresourceful.resourcefulconfig.api.annotations.Category;
import com.teamresourceful.resourcefulconfig.api.annotations.Comment;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigEntry;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigInfo;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigObject;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigOption;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Category(value = "notifications_config")
@ConfigInfo(
        title = "Notifications Config",
        titleTranslation = "bazaarutils.config.notifications.category.label",
        description = "Configurations for the notifications features of the mod",
        descriptionTranslation = "bazaarutils.config.notifications.category.hint",
        icon = "bell"
)
public final class NotificationsConfig {

    @ConfigEntry(
            id = "enabled",
            translation = "bazaarutils.config.notifications.enabled.label"
    )
    @Comment(
            value = "Master switch for all notifications pushed by Bazaar Utils.",
            translation = "bazaarutils.config.notifications.enabled.hint"
    )
    @ConfigOption.Separator(value = "bazaarutils.config.notifications.separator.introductory.label")
    public static boolean NOTIFICATIONS_TOGGLE = true;

    @ConfigEntry(
            id = "muted_channels",
            translation = "bazaarutils.config.notifications.muted_channels.label"
    )
    @Comment(
            value = "Temporarily silence selected output channels across all notifications without editing individual rules.",
            translation = "bazaarutils.config.notifications.muted_channels.hint"
    )
    public static NotificationBusType[] MUTED_CHANNELS = new NotificationBusType[]{};

    @ConfigEntry(
            id = "channels",
            translation = "bazaarutils.config.notifications.channels.label"
    )
    @Comment(
            value = "Shared presentation and delivery defaults across all notification channels.",
            translation = "bazaarutils.config.notifications.channels.hint"
    )
    public static final ChannelsConfig CHANNELS = new ChannelsConfig();

    @ConfigEntry(
            id = "batching:enabled",
            translation = "bazaarutils.config.notifications.batching.enabled.label"
    )
    @Comment(
            value = "Coalesce bursts of notifications for the same topic into a single summary.",
            translation = "bazaarutils.config.notifications.batching.enabled.hint"
    )
    @ConfigOption.Separator(
            value = "bazaarutils.config.notifications.separator.batching.label",
            description = "bazaarutils.config.notifications.separator.batching.hint"
    )
    @ShowIf(AdvancedConfigurationMode.class)
    public static boolean BATCHING_ENABLED = true;

    @ConfigEntry(
            id = "batching:window_ms",
            translation = "bazaarutils.config.notifications.batching.window_ms.label"
    )
    @Comment(
            value = "Quiet period (ms) before a burst window flushes.",
            translation = "bazaarutils.config.notifications.batching.window_ms.hint"
    )
    @ConfigOption.Slider
    @ConfigOption.Range(min = 100, max = 30000)
    @ShowIf({ WhenBatchingEnabled.class, AdvancedConfigurationMode.class })
    public static int BATCH_WINDOW_MS = 2000;

    @ConfigEntry(
            id = "batching:max_wait_ms",
            translation = "bazaarutils.config.notifications.batching.max_wait_ms.label"
    )
    @Comment(
            value = "Maximum total wait (ms) before a busy window is forced to flush.",
            translation = "bazaarutils.config.notifications.batching.max_wait_ms.hint"
    )
    @ConfigOption.Slider
    @ConfigOption.Range(min = 100, max = 60000)
    @ShowIf({ WhenBatchingEnabled.class, AdvancedConfigurationMode.class })
    public static int BATCH_MAX_WAIT_MS = 6000;

    @ConfigEntry(
            id = "batching:max_size",
            translation = "bazaarutils.config.notifications.batching.max_size.label"
    )
    @Comment(
            value = "Maximum number of events combined into a single batched notification.",
            translation = "bazaarutils.config.notifications.batching.max_size.hint"
    )
    @ConfigOption.Slider
    @ConfigOption.Range(min = 2, max = 64)
    @ShowIf({ WhenBatchingEnabled.class, AdvancedConfigurationMode.class })
    public static int BATCH_MAX_SIZE = 8;

    @ConfigEntry(
            id = "order_notifications",
            translation = "bazaarutils.config.notifications.order_notifications.label"
    )
    @Comment(
            value = "Produces notifications across configurable channels in response to Bazaar order events.",
            translation = "bazaarutils.config.notifications.order_notifications.hint"
    )
    @ConfigOption.Separator(
            value = "bazaarutils.config.notifications.separator.order_notifications.label",
            description = "bazaarutils.config.notifications.separator.order_notifications.hint"
    )
    public static boolean ORDER_NOTIFICATIONS_TOGGLE = false;

    @ConfigEntry(
            id = "order_notifications:only_on_skyblock",
            translation = "bazaarutils.config.notifications.order_notifications.only_on_skyblock.label"
    )
    @Comment(
            value = "Only fire order notifications while you are on SkyBlock.",
            translation = "bazaarutils.config.notifications.order_notifications.only_on_skyblock.hint"
    )
    public static boolean ORDER_ONLY_ON_SKYBLOCK = false;

    @ConfigEntry(
            id = "order_notifications:ignore_coop_peers",
            translation = "bazaarutils.config.notifications.order_notifications.ignore_coop_peers.label"
    )
    @Comment(
            value = "Ignore orders confirmed to belong to co-op members.",
            translation = "bazaarutils.config.notifications.order_notifications.ignore_coop_peers.hint"
    )
    public static boolean ORDER_IGNORE_COOP_PEERS = true;

    @ConfigEntry(
            id = "order_notifications:only_current_profile",
            translation = "bazaarutils.config.notifications.order_notifications.only_current_profile.label"
    )
    @Comment(
            value = "Only fire order notifications for your currently active SkyBlock profile.",
            translation = "bazaarutils.config.notifications.order_notifications.only_current_profile.hint"
    )
    public static boolean ORDER_ONLY_CURRENT_PROFILE = false;

    @ConfigEntry(
            id = "order_notifications:rules",
            translation = "bazaarutils.config.notifications.order_notifications.rules.label"
    )
    @Comment(
            value = "Each rule selects which order events trigger it and which channels deliver it. Multiple rules may match the same event.",
            translation = "bazaarutils.config.notifications.order_notifications.rules.hint"
    )
    public static final List<OrderNotificationRule> ORDER_NOTIFICATIONS = new ArrayList<>(List.of(
            new OrderNotificationRule(
                    false,
                    new OrderNotificationTopic[] { OrderNotificationTopic.OUTBID },
                    new NotificationBusType[] { NotificationBusType.TOAST, NotificationBusType.CHAT },
                    "minecraft:block.note_block.bass"
            ),
            new OrderNotificationRule(
                    false,
                    new OrderNotificationTopic[] { OrderNotificationTopic.FILLED },
                    new NotificationBusType[] { NotificationBusType.TOAST, NotificationBusType.CHAT },
                    "minecraft:entity.experience_orb.pickup"
            )
    ));

    public static boolean isChannelMuted(@NotNull NotificationBusType target) {
        if (MUTED_CHANNELS == null) return false;
        for (NotificationBusType muted : MUTED_CHANNELS) {
            if (muted == target) return true;
        }
        return false;
    }

    public static @NotNull NotificationRoute.BatchPolicy batchPolicy() {
        if (!BATCHING_ENABLED) {
            return NotificationRoute.BatchPolicy.immediate();
        }
        int safeWindowMs = Math.max(100, BATCH_WINDOW_MS);
        int safeMaxWaitMs = Math.max(safeWindowMs, BATCH_MAX_WAIT_MS);
        int safeMaxBatch = Math.max(2, BATCH_MAX_SIZE);
        return NotificationRoute.BatchPolicy.windowed(
                Duration.ofMillis(safeWindowMs),
                Duration.ofMillis(safeMaxWaitMs),
                safeMaxBatch
        );
    }

    /**
     * Compiles a {@link NotificationRoute} for any notification rule, applying global
     * {@link #MUTED_CHANNELS}, {@link #CHANNELS}, and batching settings consistently.
     */
    public static @NotNull NotificationRoute compileRoute(
            @NotNull NotificationTopic topic,
            @Nullable NotificationBusType[] channels,
            boolean allowBatch,
            @NotNull NotificationCondition<BusPayload> routeCondition
    ) {
        return compileRoute(topic, topic, channels, allowBatch, routeCondition);
    }

    /**
     * Compiles a {@link NotificationRoute} with an explicit {@code routeKey} isolating this
     * route's batch windows from other routes targeting the same topic.
     */
    public static @NotNull NotificationRoute compileRoute(
            @NotNull NotificationTopic topic,
            @NotNull Object routeKey,
            @Nullable NotificationBusType[] channels,
            boolean allowBatch,
            @NotNull NotificationCondition<BusPayload> routeCondition
    ) {
        NotificationRoute.BatchPolicy policy = allowBatch
                ? batchPolicy()
                : NotificationRoute.BatchPolicy.immediate();
        NotificationRoute.Builder builder = NotificationRoute.builder(topic)
                .routeKey(routeKey)
                .batchPolicy(policy)
                .routeCondition(routeCondition);

        if (channels != null) {
            for (NotificationBusType busType : channels) {
                if (busType == null || isChannelMuted(busType)) continue;
                builder.enableBus(busType);
                if (busType == NotificationBusType.OS && CHANNELS.osOnlyWhenUnfocused) {
                    builder.busCondition(BusPayload.Key.OS, NotificationCondition.windowUnfocused());
                }
            }
        }

        return builder.build();
    }

    @ConfigObject
    public static final class ChannelsConfig {

        @ConfigEntry(
                id = "master_sound_volume",
                translation = "bazaarutils.config.notifications.channels.master_sound_volume.label"
        )
        @Comment(
                value = "Global volume multiplier applied on top of each rule's configured sound volume.",
                translation = "bazaarutils.config.notifications.channels.master_sound_volume.hint"
        )
        @ConfigOption.Separator(
                value = "bazaarutils.config.notifications.channels.separator.sound.label",
                description = "bazaarutils.config.notifications.channels.separator.sound.hint"
        )
        @ConfigOption.Slider
        @ConfigOption.Range(min = 0.0, max = 2.0)
        public float masterSoundVolume = 1.0f;

        @ConfigEntry(
                id = "audio_source",
                translation = "bazaarutils.config.notifications.channels.audio_source.label"
        )
        @Comment(
                value = "Minecraft sound mixer category used for notification playback.",
                translation = "bazaarutils.config.notifications.channels.audio_source.hint"
        )
        public AudioSource audioSource = AudioSource.UI;

        @ConfigEntry(
                id = "toast_duration_ms",
                translation = "bazaarutils.config.notifications.channels.toast_duration_ms.label"
        )
        @Comment(
                value = "How long (ms) toast banners remain visible before sliding away.",
                translation = "bazaarutils.config.notifications.channels.toast_duration_ms.hint"
        )
        @ConfigOption.Separator(
                value = "bazaarutils.config.notifications.channels.separator.toast.label",
                description = "bazaarutils.config.notifications.channels.separator.toast.hint"
        )
        @ConfigOption.Slider
        @ConfigOption.Range(min = 1000, max = 30000)
        public int toastDurationMs = 5000;

        @ConfigEntry(
                id = "os_only_when_unfocused",
                translation = "bazaarutils.config.notifications.channels.os_only_when_unfocused.label"
        )
        @Comment(
                value = "Only send desktop notifications while the Minecraft window is not focused.",
                translation = "bazaarutils.config.notifications.channels.os_only_when_unfocused.hint"
        )
        @ConfigOption.Separator(
                value = "bazaarutils.config.notifications.channels.separator.os.label",
                description = "bazaarutils.config.notifications.channels.separator.os.hint"
        )
        public boolean osOnlyWhenUnfocused = true;

        public @NotNull AudioSource effectiveAudioSource() {
            return audioSource != null ? audioSource : AudioSource.UI;
        }

        public float effectiveSoundVolume(float ruleVolume) {
            return Math.max(0.0f, ruleVolume) * Math.max(0.0f, masterSoundVolume);
        }

        public @NotNull Duration toastDuration() {
            return Duration.ofMillis(Math.max(1000, toastDurationMs));
        }
    }

    public static final class WhenBatchingEnabled implements ConfigCondition {
        @Override
        public boolean shouldShow(Optional<?> instance) {
            return BATCHING_ENABLED;
        }
    }
}
