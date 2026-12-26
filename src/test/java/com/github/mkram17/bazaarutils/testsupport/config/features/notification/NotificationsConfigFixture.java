package com.github.mkram17.bazaarutils.testsupport.config.features.notification;

import com.github.mkram17.bazaarutils.config.features.notification.NotificationsConfig;
import com.github.mkram17.bazaarutils.config.features.notification.OrderNotificationRule;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.AudioSource;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationBusType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.util.Arrays;
import java.util.List;

/**
 * Per-test snapshot/restore fixture isolating all mutable static fields on {@link NotificationsConfig}
 * and {@link NotificationsConfig#CHANNELS} with fluent mutators so tests never touch raw config
 * globals directly or leak state across test cases.
 */
public final class NotificationsConfigFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private boolean saved;
    private boolean notificationsToggle;
    private @Nullable NotificationBusType[] mutedChannels;
    private boolean batchingEnabled;
    private int batchWindowMs;
    private int batchMaxWaitMs;
    private int batchMaxSize;
    private boolean orderNotificationsToggle;
    private boolean orderOnlyOnSkyBlock;
    private boolean orderIgnoreCoopPeers;
    private boolean orderOnlyCurrentProfile;
    private boolean orderSelfOutbid;
    private @NotNull List<OrderNotificationRule> orderRules = List.of();
    private float masterSoundVolume;
    private @Nullable AudioSource audioSource;
    private int toastDurationMs;
    private boolean osOnlyWhenUnfocused;

    public NotificationsConfigFixture() {
        this(true);
    }

    private NotificationsConfigFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull NotificationsConfigFixture extension() {
        return new NotificationsConfigFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (saved) return;
        notificationsToggle = NotificationsConfig.NOTIFICATIONS_TOGGLE;
        mutedChannels = NotificationsConfig.MUTED_CHANNELS != null
                ? NotificationsConfig.MUTED_CHANNELS.clone()
                : null;
        batchingEnabled = NotificationsConfig.BATCHING_ENABLED;
        batchWindowMs = NotificationsConfig.BATCH_WINDOW_MS;
        batchMaxWaitMs = NotificationsConfig.BATCH_MAX_WAIT_MS;
        batchMaxSize = NotificationsConfig.BATCH_MAX_SIZE;
        orderNotificationsToggle = NotificationsConfig.ORDER_NOTIFICATIONS_TOGGLE;
        orderOnlyOnSkyBlock = NotificationsConfig.ORDER_ONLY_ON_SKYBLOCK;
        orderIgnoreCoopPeers = NotificationsConfig.ORDER_IGNORE_COOP_PEERS;
        orderOnlyCurrentProfile = NotificationsConfig.ORDER_ONLY_CURRENT_PROFILE;
        orderSelfOutbid = NotificationsConfig.ORDER_SELF_OUTBID;
        orderRules = List.copyOf(NotificationsConfig.ORDER_NOTIFICATIONS);

        masterSoundVolume = NotificationsConfig.CHANNELS.masterSoundVolume;
        audioSource = NotificationsConfig.CHANNELS.audioSource;
        toastDurationMs = NotificationsConfig.CHANNELS.toastDurationMs;
        osOnlyWhenUnfocused = NotificationsConfig.CHANNELS.osOnlyWhenUnfocused;
        saved = true;
    }

    public @NotNull NotificationsConfigFixture setEnabled(boolean enabled) {
        NotificationsConfig.NOTIFICATIONS_TOGGLE = enabled;
        return this;
    }

    public @NotNull NotificationsConfigFixture setOrderNotificationsEnabled(boolean enabled) {
        NotificationsConfig.ORDER_NOTIFICATIONS_TOGGLE = enabled;
        return this;
    }

    public @NotNull NotificationsConfigFixture setOrderRules(@NotNull OrderNotificationRule... rules) {
        return setOrderRules(Arrays.asList(rules));
    }

    public @NotNull NotificationsConfigFixture setOrderRules(@NotNull List<OrderNotificationRule> rules) {
        NotificationsConfig.ORDER_NOTIFICATIONS.clear();
        NotificationsConfig.ORDER_NOTIFICATIONS.addAll(rules);
        return this;
    }

    public @NotNull NotificationsConfigFixture addOrderRule(@NotNull OrderNotificationRule rule) {
        NotificationsConfig.ORDER_NOTIFICATIONS.add(rule);
        return this;
    }

    public @NotNull NotificationsConfigFixture clearOrderRules() {
        NotificationsConfig.ORDER_NOTIFICATIONS.clear();
        return this;
    }

    public @NotNull NotificationsConfigFixture setSelfOutbid(boolean enabled) {
        NotificationsConfig.ORDER_SELF_OUTBID = enabled;
        return this;
    }

    public @NotNull NotificationsConfigFixture setIgnoreCoopPeers(boolean ignore) {
        NotificationsConfig.ORDER_IGNORE_COOP_PEERS = ignore;
        return this;
    }

    public @NotNull NotificationsConfigFixture setOnlyOnSkyBlock(boolean onlyOnSkyBlock) {
        NotificationsConfig.ORDER_ONLY_ON_SKYBLOCK = onlyOnSkyBlock;
        return this;
    }

    public @NotNull NotificationsConfigFixture setOnlyCurrentProfile(boolean onlyCurrentProfile) {
        NotificationsConfig.ORDER_ONLY_CURRENT_PROFILE = onlyCurrentProfile;
        return this;
    }

    public @NotNull NotificationsConfigFixture muteChannels(@NotNull NotificationBusType... channels) {
        NotificationsConfig.MUTED_CHANNELS = channels.clone();
        return this;
    }

    public @NotNull NotificationsConfigFixture setMutedChannels(@Nullable NotificationBusType[] channels) {
        NotificationsConfig.MUTED_CHANNELS = channels != null ? channels.clone() : null;
        return this;
    }

    public @NotNull NotificationsConfigFixture setBatching(boolean enabled) {
        NotificationsConfig.BATCHING_ENABLED = enabled;
        return this;
    }

    public @NotNull NotificationsConfigFixture setBatching(boolean enabled, int windowMs, int maxWaitMs, int maxSize) {
        NotificationsConfig.BATCHING_ENABLED = enabled;
        NotificationsConfig.BATCH_WINDOW_MS = windowMs;
        NotificationsConfig.BATCH_MAX_WAIT_MS = maxWaitMs;
        NotificationsConfig.BATCH_MAX_SIZE = maxSize;
        return this;
    }

    public @NotNull NotificationsConfigFixture setToastDurationMs(int durationMs) {
        NotificationsConfig.CHANNELS.toastDurationMs = durationMs;
        return this;
    }

    public @NotNull NotificationsConfigFixture setMasterSoundVolume(float volume) {
        NotificationsConfig.CHANNELS.masterSoundVolume = volume;
        return this;
    }

    public @NotNull NotificationsConfigFixture setAudioSource(@Nullable AudioSource source) {
        NotificationsConfig.CHANNELS.audioSource = source;
        return this;
    }

    public @NotNull NotificationsConfigFixture setOsOnlyWhenUnfocused(boolean onlyWhenUnfocused) {
        NotificationsConfig.CHANNELS.osOnlyWhenUnfocused = onlyWhenUnfocused;
        return this;
    }

    // ── JUnit Callbacks ───────────────────────────────────────────────────

    @Override
    public void beforeEach(ExtensionContext context) {
        start();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        close();
    }

    @Override
    public void close() {
        if (!saved) return;
        saved = false;

        NotificationsConfig.NOTIFICATIONS_TOGGLE = notificationsToggle;
        NotificationsConfig.MUTED_CHANNELS = mutedChannels != null ? mutedChannels.clone() : null;
        NotificationsConfig.BATCHING_ENABLED = batchingEnabled;
        NotificationsConfig.BATCH_WINDOW_MS = batchWindowMs;
        NotificationsConfig.BATCH_MAX_WAIT_MS = batchMaxWaitMs;
        NotificationsConfig.BATCH_MAX_SIZE = batchMaxSize;
        NotificationsConfig.ORDER_NOTIFICATIONS_TOGGLE = orderNotificationsToggle;
        NotificationsConfig.ORDER_ONLY_ON_SKYBLOCK = orderOnlyOnSkyBlock;
        NotificationsConfig.ORDER_IGNORE_COOP_PEERS = orderIgnoreCoopPeers;
        NotificationsConfig.ORDER_ONLY_CURRENT_PROFILE = orderOnlyCurrentProfile;
        NotificationsConfig.ORDER_SELF_OUTBID = orderSelfOutbid;
        NotificationsConfig.ORDER_NOTIFICATIONS.clear();
        NotificationsConfig.ORDER_NOTIFICATIONS.addAll(orderRules);

        NotificationsConfig.CHANNELS.masterSoundVolume = masterSoundVolume;
        NotificationsConfig.CHANNELS.audioSource = audioSource;
        NotificationsConfig.CHANNELS.toastDurationMs = toastDurationMs;
        NotificationsConfig.CHANNELS.osOnlyWhenUnfocused = osOnlyWhenUnfocused;
    }
}
