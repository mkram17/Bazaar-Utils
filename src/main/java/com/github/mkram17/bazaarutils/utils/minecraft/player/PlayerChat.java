package com.github.mkram17.bazaarutils.utils.minecraft.player;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.misc.NotificationType;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.debug.DeveloperTool;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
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

    private static final int RETRY_DELAY_TICKS = 100;

    @DeveloperTool
    public static final DebugToggle DISABLE_ERRORS_NOTIFICATIONS = DeveloperTools.toggle(
            "observability/notifications_disable_errors",
            "Suppresses error notification banners in chat (errors are still logged)."
    );

    private static final long ERROR_BANNER_COOLDOWN_MS = 10_000L;

    // Accessed strictly inside client.execute(...) / tick callbacks on the client thread.
    private static final Map<String, Component> pendingErrors = new LinkedHashMap<>();
    private static final Map<String, Long> lastErrorSentAtMs = new LinkedHashMap<>();
    private static boolean errorRetryScheduled;

    private PlayerChat() {}

    public static boolean areErrorNotificationsDisabled() {
        return DISABLE_ERRORS_NOTIFICATIONS.get();
    }

    public static void info(@NotNull String message) {
        info(Component.literal(message).withStyle(ChatFormatting.WHITE));
    }

    public static void info(@NotNull String message, @NotNull NotificationType notificationType) {
        String callingName = Util.getCallingClassName();
        String simpleCallingName = callingName.substring(callingName.lastIndexOf(".") + 1);
        MutableComponent messageText = Component.literal("(" + simpleCallingName + ") ")
                .withStyle(ChatFormatting.GOLD)
                .append(Component.literal(message).withStyle(ChatFormatting.DARK_GREEN));

        if (notificationType.isEnabled()) info(messageText);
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
        log.error(message, cause);

        if (areErrorNotificationsDisabled()) {
            return;
        }

        String punctuated = message.endsWith(".") ? message : message + ".";
        Component banner = Component.literal("[" + BazaarUtils.MOD_NAME + " Error]: " + punctuated + " Click here for support.")
                .withStyle(style -> style
                        .withColor(ChatFormatting.RED)
                        .withClickEvent(new ClickEvent.OpenUrl(DISCORD_URI))
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to join the Discord for support"))));

        sendErrorMessage(sourceKey, banner);
    }

    private static final int MAX_MESSAGE_RETRY_ATTEMPTS = 6;

    private static void sendToPlayer(@NotNull Component message) {
        sendToPlayer(message, MAX_MESSAGE_RETRY_ATTEMPTS);
    }

    private static void sendToPlayer(@NotNull Component message, int attemptsRemaining) {
        Minecraft client = Minecraft.getInstance();

        client.execute(() -> {
            if (client.player != null) {
                client.player.sendSystemMessage(message);
            } else if (attemptsRemaining > 1) {
                Util.tickExecuteLater(RETRY_DELAY_TICKS, () -> sendToPlayer(message, attemptsRemaining - 1));
            }
        });
    }

    /** Keeps the latest pending error per source on the client thread until a player is available. */
    static void sendErrorMessage(@NotNull String sourceKey, @NotNull Component message) {
        Minecraft client = Minecraft.getInstance();

        client.execute(() -> {
            if (client.player != null) {
                long now = System.currentTimeMillis();
                Long lastSent = lastErrorSentAtMs.get(sourceKey);
                if (lastSent != null && now - lastSent < ERROR_BANNER_COOLDOWN_MS) {
                    return;
                }

                lastErrorSentAtMs.put(sourceKey, now);
                pendingErrors.remove(sourceKey);
                client.player.sendSystemMessage(message);
                return;
            }

            pendingErrors.put(sourceKey, message.copy());
            if (!errorRetryScheduled) {
                errorRetryScheduled = true;
                Util.tickExecuteLater(RETRY_DELAY_TICKS, PlayerChat::sendPendingErrors);
            }
        });
    }

    private static void sendPendingErrors() {
        if (pendingErrors.isEmpty()) {
            errorRetryScheduled = false;
            return;
        }

        Minecraft client = Minecraft.getInstance();
        if (client.player == null) {
            Util.tickExecuteLater(RETRY_DELAY_TICKS, PlayerChat::sendPendingErrors);
            return;
        }

        List<Component> messages = List.copyOf(pendingErrors.values());
        pendingErrors.clear();
        errorRetryScheduled = false;

        for (Component message : messages) {
            client.player.sendSystemMessage(message);
        }
    }
}
