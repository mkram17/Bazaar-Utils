package com.github.mkram17.bazaarutils.config.features.notification;

import com.github.mkram17.bazaarutils.config.util.api.annotations.ShowIf;
import com.github.mkram17.bazaarutils.config.util.api.conditions.AdvancedConfigurationMode;
import com.github.mkram17.bazaarutils.config.util.api.conditions.AnyOf;
import com.github.mkram17.bazaarutils.config.util.api.conditions.ConfigCondition;
import com.github.mkram17.bazaarutils.config.util.api.conditions.MethodEquals;
import com.github.mkram17.bazaarutils.features.notification.order.OrderNotificationTopic;
import com.github.mkram17.bazaarutils.utils.bazaar.BazaarChatCommand;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.AudioSource;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundCue;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundHolder;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundRef;
import com.github.mkram17.bazaarutils.utils.notifications.BusPayload;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationBusType;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationCondition;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationRoute;
import com.teamresourceful.resourcefulconfig.api.annotations.Comment;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigEntry;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigObject;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigOption;
import com.teamresourceful.resourcefulconfig.api.types.info.ListEntryInfoProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.jetbrains.annotations.NotNull;

import java.util.UUID;

/**
 * User-configurable notification rule matching one or more {@link OrderNotificationTopic}s
 * and delivering across one or more {@link NotificationBusType} channels.
 * Global filtering, channel defaults, batching timings, and mute overrides live on
 * {@link NotificationsConfig}.
 */
@ConfigObject
public final class OrderNotificationRule implements ListEntryInfoProvider, SoundHolder {
    private static final String DEFAULT_SOUND_ID = "minecraft:ui.cartography_table.take_result";

    @ConfigEntry(
            id = "enabled",
            translation = "bazaarutils.config.notifications.rule.enabled.label"
    )
    @Comment(
            value = "Whether this notification rule is active.",
            translation = "bazaarutils.config.notifications.rule.enabled.hint"
    )
    public boolean enabled = true;

    @ConfigEntry(
            id = "topics",
            translation = "bazaarutils.config.notifications.rule.topics.label"
    )
    @Comment(
            value = "Order lifecycle events that trigger this rule.",
            translation = "bazaarutils.config.notifications.rule.topics.hint"
    )
    @ConfigOption.Select("bazaarutils.ui.selector.select")
    @ConfigOption.SearchTerm({"topics", "events", "outbid", "matched", "competitive", "filled", "expired"})
    public OrderNotificationTopic[] topics = new OrderNotificationTopic[] { OrderNotificationTopic.OUTBID };

    @ConfigEntry(
            id = "channels",
            translation = "bazaarutils.config.notifications.rule.channels.label"
    )
    @Comment(
            value = "Output channels that deliver this rule.",
            translation = "bazaarutils.config.notifications.rule.channels.hint"
    )
    @ConfigOption.Select("bazaarutils.ui.selector.select")
    @ConfigOption.SearchTerm({"channels", "toast", "chat", "sound", "os", "command"})
    public NotificationBusType[] channels = new NotificationBusType[] {
            NotificationBusType.TOAST,
            NotificationBusType.CHAT
    };

    @ConfigEntry(
            id = "batch",
            translation = "bazaarutils.config.notifications.rule.batch.label"
    )
    @Comment(
            value = "Allow this rule to coalesce rapid bursts using the global batching settings.",
            translation = "bazaarutils.config.notifications.rule.batch.hint"
    )
    @ShowIf({ NotificationsConfig.WhenBatchingEnabled.class, AdvancedConfigurationMode.class })
    public boolean batch = true;

    @ConfigEntry(
            id = "self_outbid",
            translation = "bazaarutils.config.notifications.rule.self_outbid.label"
    )
    @Comment(
            value = "Count your own orders at the same price level as external competition when classifying position.",
            translation = "bazaarutils.config.notifications.rule.self_outbid.hint"
    )
    @ConfigOption.SearchTerm({"self outbid", "competitive", "matched", "outbid"})
    @ShowIf({ WhenPositionTopicSelected.class, AdvancedConfigurationMode.class })
    public boolean selfOutbid = false;

    @ConfigEntry(
            id = "click_command",
            translation = "bazaarutils.config.notifications.rule.chat.click_command.label"
    )
    @Comment(
            value = "Command executed when clicking the chat notification.",
            translation = "bazaarutils.config.notifications.rule.chat.click_command.hint"
    )
    @ConfigOption.Separator(
            value = "bazaarutils.config.notifications.rule.chat.separator.label",
            description = "bazaarutils.config.notifications.rule.chat.separator.hint"
    )
    @ShowIf(WhenChatSelected.class)
    public BazaarChatCommand clickCommand = BazaarChatCommand.SEARCH_ITEM;

    @ConfigEntry(
            id = "sound_id",
            translation = "bazaarutils.config.notifications.rule.sound.id.label"
    )
    @Comment(
            value = "Sound event identifier played when this rule triggers.",
            translation = "bazaarutils.config.notifications.rule.sound.id.hint"
    )
    @ConfigOption.Separator(
            value = "bazaarutils.config.notifications.rule.sound.separator.label",
            description = "bazaarutils.config.notifications.rule.sound.separator.hint"
    )
    @ConfigOption.Renderer("bazaarutils:sound")
    @ShowIf(WhenSoundSelected.class)
    public String soundId = DEFAULT_SOUND_ID;

    @ConfigEntry(
            id = "sound_volume",
            translation = "bazaarutils.config.notifications.rule.sound.volume.label"
    )
    @Comment(
            value = "Volume at which the notification sound plays.",
            translation = "bazaarutils.config.notifications.rule.sound.volume.hint"
    )
    @ConfigOption.Slider
    @ConfigOption.Range(min = 0.0, max = 2.0)
    @ShowIf(WhenSoundSelected.class)
    public float soundVolume = 0.2f;

    @ConfigEntry(
            id = "sound_pitch",
            translation = "bazaarutils.config.notifications.rule.sound.pitch.label"
    )
    @Comment(
            value = "Pitch multiplier for the notification sound.",
            translation = "bazaarutils.config.notifications.rule.sound.pitch.hint"
    )
    @ConfigOption.Slider
    @ConfigOption.Range(min = 0.5, max = 2.0)
    @ShowIf(WhenSoundSelected.class)
    public float soundPitch = 1.0f;

    @ConfigEntry(
            id = "auto_command",
            translation = "bazaarutils.config.notifications.rule.command.auto_command.label"
    )
    @Comment(
            value = "Command executed automatically when this rule triggers.",
            translation = "bazaarutils.config.notifications.rule.command.auto_command.hint"
    )
    @ConfigOption.Separator(
            value = "bazaarutils.config.notifications.rule.command.separator.label",
            description = "bazaarutils.config.notifications.rule.command.separator.hint"
    )
    @ShowIf(WhenCommandSelected.class)
    public BazaarChatCommand autoCommand = BazaarChatCommand.OPEN_ORDERS;

    private final transient @NotNull UUID ruleId = UUID.randomUUID();

    public OrderNotificationRule(
            boolean enabled,
            OrderNotificationTopic[] topics,
            NotificationBusType[] channels,
            String soundId
    ) {
        this.enabled = enabled;
        this.topics = topics;
        this.channels = channels;
        this.soundId = soundId;
    }

    public OrderNotificationRule(OrderNotificationTopic[] topics, NotificationBusType[] channels) {
        this(true, topics, channels, DEFAULT_SOUND_ID);
    }

    public OrderNotificationRule() {
        this(
                true,
                new OrderNotificationTopic[] { OrderNotificationTopic.OUTBID },
                new NotificationBusType[] { NotificationBusType.TOAST, NotificationBusType.CHAT },
                DEFAULT_SOUND_ID
        );
    }

    public boolean appliesToTopic(@NotNull OrderNotificationTopic topic) {
        if (topics == null) return false;

        for (OrderNotificationTopic configured : topics) {
            if (configured == topic) return true;
        }

        return false;
    }

    public boolean hasPositionTopic() {
        if (topics == null) return false;

        for (OrderNotificationTopic configured : topics) {
            if (configured != null && configured.isPosition()) return true;
        }

        return false;
    }

    public boolean isChannelEnabled(@NotNull NotificationBusType target) {
        if (channels == null) return false;

        for (NotificationBusType configured : channels) {
            if (configured == target) return true;
        }

        return false;
    }

    /** Stable runtime identity for batch keying so list edits never cross-coalesce unrelated rules. */
    public @NotNull UUID ruleId() {
        return ruleId;
    }

    /** Compiles an immutable runtime {@link NotificationRoute} snapshot for the given triggering topic. */
    public @NotNull NotificationRoute toRoute(@NotNull OrderNotificationTopic topic) {
        NotificationCondition<BusPayload> orderGuards = NotificationCondition.always();
        if (NotificationsConfig.ORDER_ONLY_ON_SKYBLOCK) {
            orderGuards = orderGuards.and(NotificationCondition.onSkyBlock());
        }
        if (NotificationsConfig.ORDER_ONLY_CURRENT_PROFILE) {
            orderGuards = orderGuards.and(NotificationCondition.currentProfileOnly());
        }
        return NotificationsConfig.compileRoute(topic, ruleId, channels, batch, orderGuards);
    }

    /** Captures an immutable {@link SoundHolder} snapshot safe for deferred batch flushes. */
    public @NotNull SoundHolder snapshotSoundHolder() {
        return SoundCue.of(SoundRef.of(soundId), getAudioSource(), getSoundVolume(), getSoundPitch());
    }

    @Override
    public @NotNull Component getTitle(int index) {
        MutableComponent result = Component.empty();
        boolean any = false;
        if (topics != null) {
            for (OrderNotificationTopic topic : topics) {
                if (topic == null) continue;
                if (any) result.append(Component.literal(", "));
                result.append(Component.translatable(topic.getTranslationKey()));
                any = true;
            }
        }
        if (!any) {
            result = Component.literal("(No topics)");
        }
        if (!enabled) {
            result.append(Component.literal(" (Disabled)"));
        }
        return result;
    }

    @Override
    public @NotNull Component getDescription(int index) {
        MutableComponent result = Component.literal("Channels: ");
        boolean any = false;
        if (channels != null) {
            for (NotificationBusType bus : channels) {
                if (bus == null) continue;
                if (any) result.append(Component.literal(", "));
                result.append(Component.translatable(bus.getTranslationKey()));
                any = true;
            }
        }
        return any ? result : Component.literal("No channels");
    }

    @Override
    public @NotNull SoundRef getSoundRef() {
        return SoundRef.of(() -> soundId);
    }

    @Override
    public @NotNull AudioSource getAudioSource() {
        return NotificationsConfig.CHANNELS.effectiveAudioSource();
    }

    @Override
    public float getSoundVolume() {
        return NotificationsConfig.CHANNELS.effectiveSoundVolume(soundVolume);
    }

    @Override
    public float getSoundPitch() {
        return soundPitch;
    }

    private abstract static class WhenTopicSelected extends MethodEquals<OrderNotificationRule, Boolean> {
        protected WhenTopicSelected(@NotNull OrderNotificationTopic topic) {
            super(OrderNotificationRule.class, rule -> rule.appliesToTopic(topic), Boolean.TRUE);
        }
    }

    public static final class WhenCompetitiveSelected extends WhenTopicSelected {
        public WhenCompetitiveSelected() {
            super(OrderNotificationTopic.COMPETITIVE);
        }
    }

    public static final class WhenMatchedSelected extends WhenTopicSelected {
        public WhenMatchedSelected() {
            super(OrderNotificationTopic.MATCHED);
        }
    }

    public static final class WhenOutbidSelected extends WhenTopicSelected {
        public WhenOutbidSelected() {
            super(OrderNotificationTopic.OUTBID);
        }
    }

    public static final class WhenPositionTopicSelected extends AnyOf {
        @Override
        @SuppressWarnings("unchecked")
        protected Class<? extends ConfigCondition>[] conditions() {
            return new Class[] {
                    WhenCompetitiveSelected.class,
                    WhenMatchedSelected.class,
                    WhenOutbidSelected.class
            };
        }
    }

    public static final class WhenChatSelected extends MethodEquals<OrderNotificationRule, Boolean> {
        public WhenChatSelected() {
            super(OrderNotificationRule.class, rule -> rule.isChannelEnabled(NotificationBusType.CHAT), Boolean.TRUE);
        }
    }

    public static final class WhenSoundSelected extends MethodEquals<OrderNotificationRule, Boolean> {
        public WhenSoundSelected() {
            super(OrderNotificationRule.class, rule -> rule.isChannelEnabled(NotificationBusType.SOUND), Boolean.TRUE);
        }
    }

    public static final class WhenCommandSelected extends MethodEquals<OrderNotificationRule, Boolean> {
        public WhenCommandSelected() {
            super(OrderNotificationRule.class, rule -> rule.isChannelEnabled(NotificationBusType.COMMAND), Boolean.TRUE);
        }
    }
}
