package com.github.mkram17.bazaarutils.utils.minecraft.player;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.data.stored.ErrorReportStorage;
import com.github.mkram17.bazaarutils.features.dev.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DeveloperTool;
import com.github.mkram17.bazaarutils.utils.dumps.ErrorReport;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.google.common.base.Ticker;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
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
import java.util.function.Supplier;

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

    private record PendingError(String sourceKey, Supplier<Component> bannerFactory) {}

    // Accessed strictly inside client.execute(...) / tick callbacks on the client thread.
    private static Cache<String, Boolean> errorCooldowns = newCooldownCache(Ticker.systemTicker());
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

    public static void command(@NotNull MutableComponent message, @NotNull String command) {
        String slashCommand = command.startsWith("/") ? command : "/" + command;

        MutableComponent clickable = message.copy().withStyle(style -> style
                .withClickEvent(new ClickEvent.RunCommand(slashCommand))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("Run " + slashCommand))));

        info(clickable);
    }

    public static void error(
            @NotNull BazaarUtilsLogger log,
            @NotNull String sourceKey,
            @NotNull String message,
            @Nullable Throwable cause) {
        emitError(log, sourceKey, message, cause, ErrorReport.create());
    }

    public static void error(
            @NotNull BazaarUtilsLogger log,
            @NotNull String sourceKey,
            @NotNull String message,
            @NotNull ErrorReport report) {
        emitError(log, sourceKey, message, null, report);
    }

    public static void error(
            @NotNull BazaarUtilsLogger log,
            @NotNull String sourceKey,
            @NotNull String message,
            @Nullable Throwable cause,
            @Nullable ErrorReport report) {
        emitError(log, sourceKey, message, cause, report);
    }

    private static void emitError(
            @NotNull BazaarUtilsLogger log,
            @NotNull String sourceKey,
            @NotNull String message,
            @Nullable Throwable cause,
            @Nullable ErrorReport report) {
        log.error(message, cause);

        if (areErrorNotificationsDisabled()) {
            captureSilentErrorReport(log, sourceKey, message, cause, report);
            return;
        }

        sendErrorMessage(sourceKey, () -> buildErrorBanner(log, sourceKey, message, cause, report));
    }

    private static void captureSilentErrorReport(
            BazaarUtilsLogger log,
            String sourceKey,
            String message,
            @Nullable Throwable cause,
            @Nullable ErrorReport report) {
        if (report == null) return;

        Minecraft client = Minecraft.getInstance();
        Runnable persist = () -> {
            if (tryAcquireErrorCooldown(sourceKey)) {
                captureErrorReport(log, sourceKey, message, cause, report);
            }
        };

        if (client != null) {
            client.execute(persist);
        } else {
            persist.run();
        }
    }

    private static Component buildErrorBanner(
            BazaarUtilsLogger log,
            String sourceKey,
            String message,
            @Nullable Throwable cause,
            @Nullable ErrorReport report) {
        String punctuated = message.endsWith(".") ? message : message + ".";
        MutableComponent banner = Component.literal("[" + BazaarUtils.MOD_NAME + " Error]: " + punctuated + " ")
                .withStyle(ChatFormatting.RED)
                .append(Component.literal("Click here for support.")
                        .withStyle(style -> style
                                .withColor(ChatFormatting.RED)
                                .withUnderlined(true)
                                .withClickEvent(new ClickEvent.OpenUrl(DISCORD_URI))
                                .withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to join the Discord for support")))));

        String dumpId = captureErrorReport(log, sourceKey, message, cause, report);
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
                Util.tickExecuteLater(RETRY_DELAY_TICKS, () -> sendToPlayer(message, attemptsRemaining - 1));
            }
        });
    }

    static void sendErrorMessage(@NotNull String sourceKey, @NotNull Supplier<Component> bannerFactory) {
        Minecraft client = Minecraft.getInstance();
        if (client == null) return;

        client.execute(() -> {
            if (client.player != null) {
                tryDeliverError(client.player, sourceKey, bannerFactory);
                return;
            }

            pendingErrors.put(sourceKey, new PendingError(sourceKey, bannerFactory));
            if (!errorRetryScheduled) {
                errorRetryScheduled = true;
                Util.tickExecuteLater(RETRY_DELAY_TICKS, PlayerChat::sendPendingErrors);
            }
        });
    }

    private static boolean tryAcquireErrorCooldown(String sourceKey) {
        return errorCooldowns.asMap().putIfAbsent(sourceKey, Boolean.TRUE) == null;
    }

    private static void tryDeliverError(LocalPlayer player, String sourceKey, Supplier<Component> bannerFactory) {
        if (!tryAcquireErrorCooldown(sourceKey)) {
            return;
        }

        pendingErrors.remove(sourceKey);
        player.sendSystemMessage(bannerFactory.get());
    }

    private static void sendPendingErrors() {
        if (pendingErrors.isEmpty()) {
            errorRetryScheduled = false;
            return;
        }

        Minecraft client = Minecraft.getInstance();
        if (client == null || client.player == null) {
            Util.tickExecuteLater(RETRY_DELAY_TICKS, PlayerChat::sendPendingErrors);
            return;
        }

        List<PendingError> queued = List.copyOf(pendingErrors.values());
        pendingErrors.clear();
        errorRetryScheduled = false;

        for (PendingError entry : queued) {
            tryDeliverError(client.player, entry.sourceKey(), entry.bannerFactory());
        }
    }

    static void resetStateForTests(@NotNull Ticker ticker) {
        pendingErrors.clear();
        errorCooldowns = newCooldownCache(ticker);
        errorRetryScheduled = false;
    }
}
