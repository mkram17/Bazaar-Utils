package com.github.mkram17.bazaarutils.utils;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.generated.BazaarUtilsModules;
import com.github.mkram17.bazaarutils.utils.annotations.autoregistration.RunOnInit;
import lombok.AllArgsConstructor;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.ChatFormatting;
import org.apache.logging.log4j.LogManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Arrays;
import java.util.LinkedList;
import java.util.List;

public class Util {
    private static final LinkedList<ScheduledTask> tasks = new LinkedList<>();

    public static final String HELP_MESSAGE = "Commands: /bu or /bazaarutils to open settings gui. \n---------------------------\n " +
            "/bu tax {amount} to set bazaar tax. This is important for the mod to function correctly. /bu customorders to see current Custom Orders. /bu customorder {order amount} {slot number} to make new Custom Order /bu customorder remove {customorder number} to remove Custom Order (find number by using /bu customorders) \n---------------------------\n  ";
    public static final String DISCORD_LINK = "https://discord.gg/xDKjvm5hQd";

    public static final Component DISCORD_TEXT = Component.literal("Discord server")
            .withStyle(style -> {
                try {
                    return style
                            .withBold(true)
                            .withClickEvent(new ClickEvent.OpenUrl(new URI(DISCORD_LINK)))
                            .withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to join the Discord!")));
                } catch (URISyntaxException e) {
                    throw new RuntimeException(e);
                }
            });

    public static final Component CHANGELOG = Component.literal("Click To See Changelog")
            .withStyle(style -> {
                try {
                    return style
                            .withBold(true)
                            .withClickEvent(new ClickEvent.OpenUrl(new URI("https://modrinth.com/mod/bazaar-utils/changelog")))
                            .withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to see the changelog")))
                            .applyFormat(ChatFormatting.GREEN);
                } catch (URISyntaxException e) {
                    throw new RuntimeException(e);
                }
            });

    public static void logMessage(@NotNull String message) {
        String callingName = getCallingClassName();
        LogManager.getLogger(callingName).info("[" + BazaarUtils.MOD_NAME + "] Message [{}]", message);
    }

    public static void logError(@NotNull String message, @NotNull Throwable e) {
        String callingName = getCallingClassName();
        logError(message, callingName, e);
    }

    private static void logError(@NotNull String message, @NotNull String callingName, @Nullable Throwable e) {
        if (e == null) {
            LogManager.getLogger(callingName).error("[" + BazaarUtils.MOD_NAME + " Error]({}) Developer Message: {}", callingName, message);
        } else {
            LogManager.getLogger(callingName).error("[" + BazaarUtils.MOD_NAME + " Error]({}) Developer Message: {}\n Throwable Message {}\n Stacktrace: {}", callingName, message, e.getMessage(), Arrays.toString(e.getStackTrace()));
        }
    }

    public static void notifyError(@NotNull String message, @NotNull Throwable e) {
        String callingName = getCallingClassName();
        String simpleCallingName = callingName.substring(callingName.lastIndexOf(".") + 1);
        // Log every occurrence before dispatch; only pending chat notifications are coalesced.
        logError(message, simpleCallingName, e);

        Component messageText = Component.literal("[" + BazaarUtils.MOD_NAME + " Error]: " + message + ". Click here for support.")
                .withStyle(style -> {
                    try {
                        return style.withColor(ChatFormatting.RED)
                                .withClickEvent(new ClickEvent.OpenUrl(new URI("https://discord.gg/xDKjvm5hQd")))
                                .withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to join the Discord for support")));
                    } catch (URISyntaxException uriSyntaxException) {
                        throw new RuntimeException(uriSyntaxException);
                    }
                });

        if (!BazaarUtilsModules.DisableErrorNotifications.isEnabled()) {
            PlayerActionUtil.sendErrorMessage(callingName, messageText);
        }
    }

    @RunOnInit
    public static void subscribeTicks() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            List<Runnable> actionsToRun = new LinkedList<>();
            List<ScheduledTask> tasksToRemove = new LinkedList<>();

            synchronized (tasks) {
                for (ScheduledTask task : tasks) {
                    task.ticksLeft--;
                    if (task.ticksLeft <= 0) {
                        actionsToRun.add(task.action);
                        tasksToRemove.add(task);
                    }
                }
                if (!tasksToRemove.isEmpty()) {
                    tasks.removeAll(tasksToRemove);
                }
            }

            for (Runnable action : actionsToRun) {
                try {
                    action.run();
                } catch (Exception e) {
                    notifyError("Error executing scheduled task", e);
                }
            }
        });
    }

    @AllArgsConstructor
    private static class ScheduledTask {
        int ticksLeft;
        Runnable action;
    }

    /** Queues an action for END_CLIENT_TICK on the client thread; delays are ticks, not milliseconds. */
    public static void tickExecuteLater(int ticks, @NotNull Runnable action) {
        synchronized (tasks) {
            tasks.add(new ScheduledTask(ticks, action));
        }
    }

    public static @NotNull String getCallingClassName() {
        StackTraceElement[] stackTrace = Thread.currentThread().getStackTrace();
        if (stackTrace.length > 3) {
            String className = stackTrace[3].getClassName();
            return className.substring(className.lastIndexOf(".") + 1);
        }
        return "UnknownClass";
    }

    public static boolean genericIsSimilarValue(double value1, double value2, double tolerance) {
        return Math.abs(value1 - value2) <= tolerance;
    }

    public static @NotNull String stripFormatCodes(@NotNull String s) {
        return s.replaceAll("§.", "");
    }

    public static @NotNull String removeFormatting(@NotNull String s) {
        return stripFormatCodes(s).replace(",", "").trim();
    }

    public static int parseNumber(@NotNull String input) {
        input = input.toUpperCase();
        double value = Double.parseDouble(input.replaceAll("[^0-9.]", ""));

        if (input.endsWith("K")) return (int) (value * 1_000);
        if (input.endsWith("M")) return (int) (value * 1_000_000);
        if (input.endsWith("B")) return (int) (value * 1_000_000_000);

        return (int) value;
    }

    public static @NotNull String formatNumberWithPrefix(double number) {
        String prefix;
        double value;

        if (number >= 1_000_000_000) {
            prefix = "B";
            value = number / 1_000_000_000.0;
        } else {
            prefix = "M";
            value = number / 1_000_000.0;
        }

        return String.format("%.2f", value) + prefix;
    }

    public static @NotNull String extractTextAfterWord(@Nullable String text, @Nullable String word) {
        if (text == null || word == null || text.isEmpty() || word.isEmpty()) return "";

        int wordIndex = text.indexOf(word);
        if (wordIndex == -1) {
            return ""; // Word not found
        }

        int startIndex = wordIndex + word.length();
        if (startIndex >= text.length()) {
            return ""; // Word is at the end of the text
        }

        while (startIndex < text.length() && Character.isWhitespace(text.charAt(startIndex))) {
            startIndex++;
        }

        if (startIndex >= text.length()) {
            return ""; // No non-space characters after the word
        }

        int endIndex = startIndex;
        while (endIndex < text.length() && !Character.isWhitespace(text.charAt(endIndex))) {
            endIndex++;
        }

        return removeFormatting(text.substring(startIndex, endIndex));
    }

    public static @NotNull String getPrettyString(double num) {
        return String.format("%,.1f", num);
    }
}
