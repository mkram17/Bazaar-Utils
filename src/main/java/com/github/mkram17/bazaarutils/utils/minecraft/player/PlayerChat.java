package com.github.mkram17.bazaarutils.utils.minecraft.player;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.lifecycle.OnClientStopping;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import com.github.mkram17.bazaarutils.data.stored.ErrorReportStorage;
import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.KeyedThrottle;
import com.github.mkram17.bazaarutils.utils.debug.DeveloperTool;
import com.github.mkram17.bazaarutils.utils.debug.DiagnosticKey;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.TickScheduler;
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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class PlayerChat {
    public static final @NotNull URI DISCORD_URI = URI.create(BazaarUtils.DISCORD_LINK);

    public static final @NotNull Component DISCORD_TEXT = Component.literal("Discord server")
            .withStyle(style -> style
                    .withBold(true)
                    .withClickEvent(new ClickEvent.OpenUrl(DISCORD_URI))
                    .withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to join the Discord!"))));

    public static final @NotNull URI CHANGELOG_URI = URI.create(BazaarUtils.CHANGELOG_LINK);

    public static final @NotNull Component CHANGELOG_TEXT = Component.literal("Click To See Changelog")
            .withStyle(style -> style
                    .withBold(true)
                    .applyFormat(ChatFormatting.GREEN)
                    .withClickEvent(new ClickEvent.OpenUrl(CHANGELOG_URI))
                    .withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to see the changelog"))));

    private static final int RETRY_DELAY_TICKS = 100;
    private static final @NotNull Duration ERROR_BANNER_COOLDOWN = Duration.ofSeconds(10);
    private static final @NotNull Duration ERROR_REPORT_WINDOW = Duration.ofSeconds(30);
    private static final int MAX_REPORTS_PER_KEY_PER_WINDOW = 4;
    private static final int MAX_TRACKED_COOLDOWNS = 256;
    private static final int MAX_PENDING_ERRORS = 64;
    private static final int MAX_MESSAGE_RETRY_ATTEMPTS = 6;

    @DeveloperTool
    public static final @NotNull DebugToggle DISABLE_ERRORS_NOTIFICATIONS = DeveloperTools.toggle(
            "observability/notifications_disable_errors",
            "Suppresses error notification banners in chat (errors are still logged)."
    );

    private static final @NotNull Dispatcher DEFAULT = new Dispatcher(Ticker.systemTicker());

    @BazaarUtilsBinding
    public static final @NotNull OnClientStopping ON_STOPPING = ignored -> {
        DEFAULT.pendingErrors.clear();
        DEFAULT.errorRetryScheduled = false;
    };

    private PlayerChat() {}

    public static boolean areErrorNotificationsDisabled() {
        return DISABLE_ERRORS_NOTIFICATIONS.get();
    }

    public static void info(@NotNull String message) {
        DEFAULT.info(message);
    }

    public static void info(@NotNull Component message) {
        DEFAULT.info(message);
    }

    public static void warn(@NotNull String message) {
        DEFAULT.warn(message);
    }

    public static void warn(@NotNull Component message) {
        DEFAULT.warn(message);
    }

    public static void warnThrottled(
            @NotNull BazaarUtilsLogger log,
            @NotNull String key,
            @NotNull Duration interval,
            @NotNull String message) {
        DEFAULT.warnThrottled(log, key, interval, message);
    }

    public static void command(@NotNull MutableComponent message, @NotNull String command) {
        DEFAULT.command(message, command);
    }

    public static void commandThrottled(
            @NotNull String key,
            @NotNull Duration interval,
            @NotNull MutableComponent message,
            @NotNull String command) {
        DEFAULT.commandThrottled(key, interval, message, command);
    }

    public static void resetThrottle(@NotNull String key) {
        DEFAULT.resetThrottle(key);
    }

    public static long lastThrottledAtMs(@NotNull String key) {
        return DEFAULT.lastThrottledAtMs(key);
    }

    public static void error(
            @NotNull BazaarUtilsLogger log,
            @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> sourceKey,
            @NotNull String message,
            @Nullable Throwable cause) {
        DEFAULT.error(log, sourceKey, message, cause);
    }

    public static void error(
            @NotNull BazaarUtilsLogger log,
            @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> sourceKey,
            @NotNull String message,
            @NotNull ErrorReport report) {
        DEFAULT.error(log, sourceKey, message, report);
    }

    public static void error(
            @NotNull BazaarUtilsLogger log,
            @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> sourceKey,
            @NotNull String message,
            @Nullable Throwable cause,
            @Nullable ErrorReport report) {
        DEFAULT.error(log, sourceKey, message, cause, report);
    }

    public static void errorSilent(
            @NotNull BazaarUtilsLogger log,
            @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> sourceKey,
            @NotNull String message,
            @Nullable Throwable cause) {
        DEFAULT.errorSilent(log, sourceKey, message, cause);
    }

    public static void errorSilent(
            @NotNull BazaarUtilsLogger log,
            @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> sourceKey,
            @NotNull String message,
            @Nullable Throwable cause,
            @Nullable ErrorReport report) {
        DEFAULT.errorSilent(log, sourceKey, message, cause, report);
    }

    public static void errorThrottled(
            @NotNull BazaarUtilsLogger log,
            @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> sourceKey,
            @NotNull Duration interval,
            @NotNull String message,
            @Nullable Throwable cause) {
        DEFAULT.errorThrottled(log, sourceKey, interval, message, cause);
    }

    public static void errorThrottled(
            @NotNull BazaarUtilsLogger log,
            @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> sourceKey,
            @NotNull Duration interval,
            @NotNull String message,
            @Nullable Throwable cause,
            @Nullable ErrorReport report) {
        DEFAULT.errorThrottled(log, sourceKey, interval, message, cause, report);
    }

    static final class Dispatcher {
        private final @NotNull Ticker ticker;
        private final @NotNull KeyedThrottle<String> chatThrottles;
        private final @NotNull KeyedThrottle<DiagnosticKey.Of<DiagnosticKey.Role.Error>> errorThrottles;
        private final @NotNull LoadingCache<DiagnosticKey.Of<DiagnosticKey.Role.Error>, ReportCaptureWindow> reportCaptureWindows = CacheBuilder.newBuilder()
                .maximumSize(MAX_TRACKED_COOLDOWNS)
                .build(CacheLoader.from(ignored -> new ReportCaptureWindow()));

        // Accessed strictly inside client.execute(...) / tick callbacks on the client thread.
        private final @NotNull Cache<DiagnosticKey.Of<DiagnosticKey.Role.Error>, Boolean> errorCooldowns;
        private final @NotNull Map<DiagnosticKey.Of<DiagnosticKey.Role.Error>, PendingError> pendingErrors =
                new LinkedHashMap<>(MAX_PENDING_ERRORS + 1, 0.75f, false) {
                    @Override
                    protected boolean removeEldestEntry(@NotNull Map.Entry<DiagnosticKey.Of<DiagnosticKey.Role.Error>, PendingError> eldest) {
                        return size() > MAX_PENDING_ERRORS;
                    }
                };
        private boolean errorRetryScheduled;

        Dispatcher(@NotNull Ticker ticker) {
            this.ticker = ticker;
            this.chatThrottles = new KeyedThrottle<>(MAX_TRACKED_COOLDOWNS, ticker);
            this.errorThrottles = new KeyedThrottle<>(MAX_TRACKED_COOLDOWNS, ticker);
            this.errorCooldowns = newCooldownCache(ticker);
        }

        void info(@NotNull String message) {
            info(Component.literal(message).withStyle(ChatFormatting.WHITE));
        }

        void info(@NotNull Component message) {
            MutableComponent formatted = Component.literal("[" + BazaarUtils.MOD_NAME + "] ")
                    .withStyle(ChatFormatting.GOLD)
                    .append(Component.empty().withStyle(ChatFormatting.WHITE).append(message.copy()));

            sendToPlayer(formatted);
        }

        void warn(@NotNull String message) {
            warn(Component.literal(message).withStyle(ChatFormatting.YELLOW));
        }

        void warn(@NotNull Component message) {
            MutableComponent formatted = Component.literal("[" + BazaarUtils.MOD_NAME + "] ")
                    .withStyle(ChatFormatting.GOLD)
                    .append(Component.empty().withStyle(ChatFormatting.YELLOW).append(message.copy()));

            sendToPlayer(formatted);
        }

        void warnThrottled(
                @NotNull BazaarUtilsLogger log,
                @NotNull String key,
                @NotNull Duration interval,
                @NotNull String message) {
            chatThrottles.tryAcquire(key, interval).ifAllowed(allowed -> {
                log.warn(allowed.annotate(message));
                warn(message);
            });
        }

        void command(@NotNull MutableComponent message, @NotNull String command) {
            String slashCommand = command.startsWith("/") ? command : "/" + command;

            MutableComponent clickable = message.copy().withStyle(style -> style
                    .withClickEvent(new ClickEvent.RunCommand(slashCommand))
                    .withHoverEvent(new HoverEvent.ShowText(Component.literal("Run " + slashCommand))));

            info(clickable);
        }

        void commandThrottled(
                @NotNull String key,
                @NotNull Duration interval,
                @NotNull MutableComponent message,
                @NotNull String command) {
            if (chatThrottles.tryAcquire(key, interval).isAllowed()) {
                command(message, command);
            }
        }

        void resetThrottle(@NotNull String key) {
            chatThrottles.reset(key);
        }

        long lastThrottledAtMs(@NotNull String key) {
            return chatThrottles.lastAllowedWallMs(key);
        }

        void error(
                @NotNull BazaarUtilsLogger log,
                @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> sourceKey,
                @NotNull String message,
                @Nullable Throwable cause) {
            emitError(log, sourceKey, message, cause, ErrorReport.create(), true);
        }

        void error(
                @NotNull BazaarUtilsLogger log,
                @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> sourceKey,
                @NotNull String message,
                @NotNull ErrorReport report) {
            emitError(log, sourceKey, message, null, report, true);
        }

        void error(
                @NotNull BazaarUtilsLogger log,
                @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> sourceKey,
                @NotNull String message,
                @Nullable Throwable cause,
                @Nullable ErrorReport report) {
            emitError(log, sourceKey, message, cause, report, true);
        }

        void errorSilent(
                @NotNull BazaarUtilsLogger log,
                @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> sourceKey,
                @NotNull String message,
                @Nullable Throwable cause) {
            emitError(log, sourceKey, message, cause, ErrorReport.create(), false);
        }

        void errorSilent(
                @NotNull BazaarUtilsLogger log,
                @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> sourceKey,
                @NotNull String message,
                @Nullable Throwable cause,
                @Nullable ErrorReport report) {
            emitError(log, sourceKey, message, cause, report, false);
        }

        void errorThrottled(
                @NotNull BazaarUtilsLogger log,
                @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> sourceKey,
                @NotNull Duration interval,
                @NotNull String message,
                @Nullable Throwable cause) {
            errorThrottled(log, sourceKey, interval, message, cause, ErrorReport.create());
        }

        void errorThrottled(
                @NotNull BazaarUtilsLogger log,
                @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> sourceKey,
                @NotNull Duration interval,
                @NotNull String message,
                @Nullable Throwable cause,
                @Nullable ErrorReport report) {
            errorThrottles.tryAcquire(sourceKey, interval).ifAllowed(allowed ->
                    emitError(log, sourceKey, allowed.annotate(message), message, cause, report, true));
        }

        private void emitError(
                @NotNull BazaarUtilsLogger log,
                @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> sourceKey,
                @NotNull String message,
                @Nullable Throwable cause,
                @Nullable ErrorReport report,
                boolean notifyChat) {
            emitError(log, sourceKey, message, message, cause, report, notifyChat);
        }

        private void emitError(
                @NotNull BazaarUtilsLogger log,
                @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> sourceKey,
                @NotNull String logMessage,
                @NotNull String bannerMessage,
                @Nullable Throwable cause,
                @Nullable ErrorReport report,
                boolean notifyChat) {
            log.error(logMessage, cause);

            Minecraft client = Minecraft.getInstance();
            Runnable handle = () -> {
                boolean canNotifyChat = notifyChat
                        && !areErrorNotificationsDisabled()
                        && tryAcquireErrorCooldown(sourceKey);

                String dumpId = null;
                if (report != null) {
                    ReportCaptureWindow window = reportCaptureWindows.getUnchecked(sourceKey);
                    String signature = reportSignature(bannerMessage, cause);
                    if (window.tryAcquire(ticker.read(), ERROR_REPORT_WINDOW.toNanos(), signature)) {
                        dumpId = captureErrorReport(log, sourceKey, bannerMessage, cause, report);
                        if (dumpId != null) {
                            window.recordDumpId(dumpId);
                            log.info("Saved error report {} (source={})", dumpId, sourceKey);
                        }
                    } else if (canNotifyChat) {
                        dumpId = window.lastDumpId();
                    }
                }

                if (canNotifyChat) {
                    sendErrorMessage(sourceKey, buildErrorBanner(bannerMessage, dumpId));
                }
            };

            if (client == null || client.isSameThread()) {
                handle.run();
            } else {
                client.execute(handle);
            }
        }

        private @Nullable String captureErrorReport(
                @NotNull BazaarUtilsLogger log,
                @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> sourceKey,
                @NotNull String message,
                @Nullable Throwable cause,
                @NotNull ErrorReport report) {
            try {
                return ErrorReportStorage.store(sourceKey, message, report.render(sourceKey, message, cause)).id();
            } catch (Exception exception) {
                log.warn("Failed to capture diagnostic error report for {}", sourceKey.describe(), exception);
                return null;
            }
        }

        private void sendToPlayer(@NotNull Component message) {
            sendToPlayer(message, MAX_MESSAGE_RETRY_ATTEMPTS);
        }

        private void sendToPlayer(@NotNull Component message, int attemptsRemaining) {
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

        void sendErrorMessage(@NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> sourceKey, @NotNull Component banner) {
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
                    TickScheduler.schedule(RETRY_DELAY_TICKS, this::sendPendingErrors);
                }
            };

            if (client.isSameThread()) {
                deliver.run();
            } else {
                client.execute(deliver);
            }
        }

        private boolean tryAcquireErrorCooldown(@NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> sourceKey) {
            return errorCooldowns.asMap().putIfAbsent(sourceKey, Boolean.TRUE) == null;
        }

        private void sendPendingErrors() {
            if (pendingErrors.isEmpty()) {
                errorRetryScheduled = false;
                return;
            }

            Minecraft client = Minecraft.getInstance();
            if (client == null || client.player == null) {
                TickScheduler.schedule(RETRY_DELAY_TICKS, this::sendPendingErrors);
                return;
            }

            List<PendingError> queued = List.copyOf(pendingErrors.values());
            pendingErrors.clear();
            errorRetryScheduled = false;

            for (PendingError entry : queued) {
                client.player.sendSystemMessage(entry.banner());
            }
        }
    }

    private static @NotNull Component buildErrorBanner(@NotNull String message, @Nullable String dumpId) {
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

    private static @NotNull Cache<DiagnosticKey.Of<DiagnosticKey.Role.Error>, Boolean> newCooldownCache(@NotNull Ticker ticker) {
        return CacheBuilder.newBuilder()
                .maximumSize(MAX_TRACKED_COOLDOWNS)
                .expireAfterWrite(ERROR_BANNER_COOLDOWN)
                .ticker(ticker)
                .build();
    }

    private static @NotNull String reportSignature(@NotNull String message, @Nullable Throwable cause) {
        if (cause == null) return message;
        return message + "\0" + cause.getClass().getName() + ":" + Objects.toString(cause.getMessage(), "");
    }

    private static final class ReportCaptureWindow {
        private long windowStartNanos;
        private boolean initialized;
        private int capturedCount;
        private final @NotNull Set<String> seenSignatures = new HashSet<>();
        private @Nullable String lastDumpId;

        synchronized boolean tryAcquire(long nowNanos, long windowNanos, @NotNull String signature) {
            if (!initialized || (nowNanos - windowStartNanos) >= windowNanos) {
                initialized = true;
                windowStartNanos = nowNanos;
                capturedCount = 0;
                seenSignatures.clear();
                lastDumpId = null;
            }
            if (capturedCount >= MAX_REPORTS_PER_KEY_PER_WINDOW) {
                return false;
            }
            if (!seenSignatures.add(signature)) {
                return false;
            }
            capturedCount++;
            return true;
        }

        synchronized void recordDumpId(@NotNull String dumpId) {
            this.lastDumpId = dumpId;
        }

        synchronized @Nullable String lastDumpId() {
            return lastDumpId;
        }
    }

    private record PendingError(@NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> sourceKey, @NotNull Component banner) {}
}
