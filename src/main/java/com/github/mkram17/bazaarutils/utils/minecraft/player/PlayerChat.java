package com.github.mkram17.bazaarutils.utils.minecraft.player;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.data.stored.ErrorReportStorage;
import com.github.mkram17.bazaarutils.features.dev.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.minecraft.TickScheduler;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DeveloperTool;
import com.github.mkram17.bazaarutils.utils.dumps.ErrorReport;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.google.common.base.Ticker;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugToggle;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class PlayerChat {
    public static final URI DISCORD_URI = URI.create(BazaarUtils.DISCORD_LINK);

    public static final Component DISCORD_TEXT = Component.literal("Discord server")
            .withStyle(style -> style
                    .withBold(true)
                    .withClickEvent(new ClickEvent.OpenUrl(DISCORD_URI))
                    .withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to join the Discord!"))));

    public static final URI CHANGELOG_URI = URI.create(BazaarUtils.CHANGELOG_LINK);

    public static final Component CHANGELOG_TEXT = Component.literal("Click To See Changelog")
            .withStyle(style -> style
                    .withBold(true)
                    .applyFormat(ChatFormatting.GREEN)
                    .withClickEvent(new ClickEvent.OpenUrl(CHANGELOG_URI))
                    .withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to see the changelog"))));

    private static final int RETRY_DELAY_TICKS = 100;
    private static final Duration ERROR_BANNER_COOLDOWN = Duration.ofSeconds(10);
    private static final int MAX_TRACKED_COOLDOWNS = 256;
    private static final int MAX_PENDING_ERRORS = 64;

    @DeveloperTool
    public static final DebugToggle DISABLE_ERRORS_NOTIFICATIONS = DeveloperTools.toggle(
            "observability/notifications_disable_errors",
            "Suppresses error notification banners in chat (errors are still logged)."
    );

    public static boolean areErrorNotificationsDisabled() {
        return DISABLE_ERRORS_NOTIFICATIONS.get();
    }

    private record PendingError(String sourceKey, Component banner) {}

    private static volatile Ticker ticker = Ticker.systemTicker();
    private static final LoadingCache<String, ThrottleState> throttledMessages = CacheBuilder.newBuilder()
            .maximumSize(MAX_TRACKED_COOLDOWNS)
            .build(CacheLoader.from(ignored -> new ThrottleState()));

    // Accessed strictly inside client.execute(...) / tick callbacks on the client thread.
    private static Cache<String, Boolean> errorCooldowns = newCooldownCache(ticker);
    private static final Map<String, PendingError> pendingErrors =
            new LinkedHashMap<>(MAX_PENDING_ERRORS + 1, 0.75f, false) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, PendingError> eldest) {
                    return size() > MAX_PENDING_ERRORS;
                }
            };
    private static boolean errorRetryScheduled;

    private static Cache<String, Boolean> newCooldownCache(Ticker ticker) {
        return CacheBuilder.newBuilder()
                .maximumSize(MAX_TRACKED_COOLDOWNS)
                .expireAfterWrite(ERROR_BANNER_COOLDOWN)
                .ticker(ticker)
                .build();
    }

    private PlayerChat() {}

    public static void info(@NotNull String message) {
        info(Component.literal(message).withStyle(ChatFormatting.WHITE));
    }

    public static void info(@NotNull Component message) {
        MutableComponent formatted = Component.literal("[" + BazaarUtils.MOD_NAME + "] ")
                .withStyle(ChatFormatting.GOLD)
                .append(Component.empty().withStyle(ChatFormatting.WHITE).append(message.copy()));

        sendToPlayer(formatted);
    }

    public static void warn(@NotNull String message) {
        warn(Component.literal(message).withStyle(ChatFormatting.YELLOW));
    }

    public static void warn(@NotNull Component message) {
        MutableComponent formatted = Component.literal("[" + BazaarUtils.MOD_NAME + "] ")
                .withStyle(ChatFormatting.GOLD)
                .append(Component.empty().withStyle(ChatFormatting.YELLOW).append(message.copy()));

        sendToPlayer(formatted);
    }

    public static void warnThrottled(
            @NotNull BazaarUtilsLogger log,
            @NotNull String key,
            @NotNull Duration interval,
            @NotNull String message) {
        int suppressed = tryAcquireThrottle(key, interval);
        if (suppressed < 0) return;

        log.warn(suppressed > 0 ? message + " (+" + suppressed + " suppressed)" : message);
        warn(message);
    }

    public static void command(@NotNull MutableComponent message, @NotNull String command) {
        String slashCommand = command.startsWith("/") ? command : "/" + command;

        MutableComponent clickable = message.copy().withStyle(style -> style
                .withClickEvent(new ClickEvent.RunCommand(slashCommand))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("Run " + slashCommand))));

        info(clickable);
    }

    public static void commandThrottled(
            @NotNull String key,
            @NotNull Duration interval,
            @NotNull MutableComponent message,
            @NotNull String command) {
        if (tryAcquireThrottle(key, interval) < 0) return;

        command(message, command);
    }

    public static void resetThrottle(@NotNull String key) {
        throttledMessages.invalidate(key);
    }

    public static long lastThrottledAtMs(@NotNull String key) {
        ThrottleState state = throttledMessages.getIfPresent(key);
        return state == null ? 0L : state.lastEmitWallMs();
    }

    private static int tryAcquireThrottle(@NotNull String key, @NotNull Duration interval) {
        return throttledMessages.getUnchecked(key)
                .tryAcquire(ticker.read(), Math.max(0L, interval.toNanos()));
    }

    public static void error(
            @NotNull BazaarUtilsLogger log,
            @NotNull String sourceKey,
            @NotNull String message,
            @Nullable Throwable cause) {
        emitError(log, sourceKey, message, cause, ErrorReport.create(), true);
    }

    public static void error(
            @NotNull BazaarUtilsLogger log,
            @NotNull String sourceKey,
            @NotNull String message,
            @NotNull ErrorReport report) {
        emitError(log, sourceKey, message, null, report, true);
    }

    public static void error(
            @NotNull BazaarUtilsLogger log,
            @NotNull String sourceKey,
            @NotNull String message,
            @Nullable Throwable cause,
            @Nullable ErrorReport report) {
        emitError(log, sourceKey, message, cause, report, true);
    }

    public static void errorSilent(
            @NotNull BazaarUtilsLogger log,
            @NotNull String sourceKey,
            @NotNull String message,
            @Nullable Throwable cause) {
        emitError(log, sourceKey, message, cause, ErrorReport.create(), false);
    }

    public static void errorSilent(
            @NotNull BazaarUtilsLogger log,
            @NotNull String sourceKey,
            @NotNull String message,
            @Nullable Throwable cause,
            @Nullable ErrorReport report) {
        emitError(log, sourceKey, message, cause, report, false);
    }

    public static void errorThrottled(
            @NotNull BazaarUtilsLogger log,
            @NotNull String sourceKey,
            @NotNull Duration interval,
            @NotNull String message,
            @Nullable Throwable cause) {
        errorThrottled(log, sourceKey, interval, message, cause, ErrorReport.create());
    }

    public static void errorThrottled(
            @NotNull BazaarUtilsLogger log,
            @NotNull String sourceKey,
            @NotNull Duration interval,
            @NotNull String message,
            @Nullable Throwable cause,
            @Nullable ErrorReport report) {
        int suppressed = tryAcquireThrottle(sourceKey, interval);
        if (suppressed < 0) return;

        String loggedMessage = suppressed > 0
                ? message + " (+" + suppressed + " suppressed)"
                : message;
        emitError(log, sourceKey, loggedMessage, message, cause, report, true);
    }

    private static void emitError(
            @NotNull BazaarUtilsLogger log,
            @NotNull String sourceKey,
            @NotNull String message,
            @Nullable Throwable cause,
            @Nullable ErrorReport report,
            boolean notifyChat) {
        emitError(log, sourceKey, message, message, cause, report, notifyChat);
    }

    private static void emitError(
            @NotNull BazaarUtilsLogger log,
            @NotNull String sourceKey,
            @NotNull String logMessage,
            @NotNull String bannerMessage,
            @Nullable Throwable cause,
            @Nullable ErrorReport report,
            boolean notifyChat) {
        log.error(logMessage, cause);

        Minecraft client = Minecraft.getInstance();
        Runnable handle = () -> {
            if (!tryAcquireErrorCooldown(sourceKey)) return;

            String dumpId = captureErrorReport(log, sourceKey, bannerMessage, cause, report);
            if (dumpId != null) {
                log.info("Saved error report {} (source={})", dumpId, sourceKey);
            }

            if (notifyChat && !areErrorNotificationsDisabled()) {
                sendErrorMessage(sourceKey, buildErrorBanner(bannerMessage, dumpId));
            }
        };

        if (client == null || client.isSameThread()) {
            handle.run();
        } else {
            client.execute(handle);
        }
    }

    private static Component buildErrorBanner(String message, @Nullable String dumpId) {
        String punctuated = message.endsWith(".") ? message : message + ".";
        MutableComponent banner = Component.literal("[" + BazaarUtils.MOD_NAME + " Error]: " + punctuated + " ")
                .withStyle(ChatFormatting.RED)
                .append(Component.literal("Click here for support.")
                        .withStyle(style -> style
                                .withColor(ChatFormatting.RED)
                                .withUnderlined(true)
                                .withClickEvent(new ClickEvent.OpenUrl(DISCORD_URI))
                                .withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to join the Discord for support")))));

        if (dumpId != null) {
            banner.append(Component.literal(" "))
                    .append(Component.literal("[Copy report]")
                            .withStyle(style -> style
                                    .withColor(ChatFormatting.AQUA)
                                    .withUnderlined(true)
                                    .withClickEvent(new ClickEvent.RunCommand("/bu debug copy " + dumpId))
                                    .withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to copy diagnostic report " + dumpId)))));
        }

        return banner;
    }

    private static @Nullable String captureErrorReport(
            BazaarUtilsLogger log,
            String sourceKey,
            String message,
            @Nullable Throwable cause,
            @Nullable ErrorReport report) {
        if (report == null) return null;

        try {
            return ErrorReportStorage.store(sourceKey, message, report.render(sourceKey, message, cause)).id();
        } catch (Exception exception) {
            log.warn("Failed to capture diagnostic error report for {}", sourceKey, exception);
            return null;
        }
    }

    private static final int MAX_MESSAGE_RETRY_ATTEMPTS = 6;

    private static void sendToPlayer(Component message) {
        sendToPlayer(message, MAX_MESSAGE_RETRY_ATTEMPTS);
    }

    private static void sendToPlayer(Component message, int attemptsRemaining) {
        Minecraft client = Minecraft.getInstance();
        if (client == null) return;

        client.execute(() -> {
            if (client.player != null) {
                client.player.sendSystemMessage(message);
            } else if (attemptsRemaining > 1) {
                TickScheduler.schedule(RETRY_DELAY_TICKS, () -> sendToPlayer(message, attemptsRemaining - 1));
            }
        });
    }

    static void sendErrorMessage(@NotNull String sourceKey, @NotNull Component banner) {
        Minecraft client = Minecraft.getInstance();
        if (client == null) return;

        Runnable deliver = () -> {
            if (client.player != null) {
                pendingErrors.remove(sourceKey);
                client.player.sendSystemMessage(banner);
                return;
            }

            pendingErrors.put(sourceKey, new PendingError(sourceKey, banner));
            if (!errorRetryScheduled) {
                errorRetryScheduled = true;
                TickScheduler.schedule(RETRY_DELAY_TICKS, PlayerChat::sendPendingErrors);
            }
        };

        if (client.isSameThread()) {
            deliver.run();
        } else {
            client.execute(deliver);
        }
    }

    private static boolean tryAcquireErrorCooldown(String sourceKey) {
        return errorCooldowns.asMap().putIfAbsent(sourceKey, Boolean.TRUE) == null;
    }

    private static void sendPendingErrors() {
        if (pendingErrors.isEmpty()) {
            errorRetryScheduled = false;
            return;
        }

        Minecraft client = Minecraft.getInstance();
        if (client == null || client.player == null) {
            TickScheduler.schedule(RETRY_DELAY_TICKS, PlayerChat::sendPendingErrors);
            return;
        }

        List<PendingError> queued = List.copyOf(pendingErrors.values());
        pendingErrors.clear();
        errorRetryScheduled = false;

        for (PendingError entry : queued) {
            client.player.sendSystemMessage(entry.banner());
        }
    }

    static void resetStateForTests(@NotNull Ticker testTicker) {
        ticker = testTicker;
        pendingErrors.clear();
        errorCooldowns = newCooldownCache(testTicker);
        throttledMessages.invalidateAll();
        errorRetryScheduled = false;
    }

    private static final class ThrottleState {
        private long lastEmitNanos;
        private volatile long lastEmitWallMs;
        private boolean initialized;
        private int suppressed;

        synchronized int tryAcquire(long nowNanos, long intervalNanos) {
            if (!initialized || (nowNanos - lastEmitNanos) >= intervalNanos) {
                initialized = true;
                lastEmitNanos = nowNanos;
                lastEmitWallMs = System.currentTimeMillis();
                int count = suppressed;
                suppressed = 0;
                return count;
            }
            suppressed++;
            return -1;
        }

        long lastEmitWallMs() {
            return lastEmitWallMs;
        }
    }
}
