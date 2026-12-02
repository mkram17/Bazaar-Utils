package com.github.mkram17.bazaarutils.utils;

import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.annotations.autoregistration.RunOnInit;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.google.common.math.DoubleMath;
import lombok.AllArgsConstructor;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.ChatFormatting;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.LinkedList;
import java.util.List;

public class Util {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(Util.class);
    private static final LinkedList<ScheduledTask> tasks = new LinkedList<>();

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
                    PlayerChat.error(LOG, "TickScheduler", "Error executing scheduled task", e);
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
    public static void tickExecuteLater(int ticks, Runnable action) {
        synchronized (tasks) {
            tasks.add(new ScheduledTask(ticks, action));
        }
    }

    public static boolean genericIsSimilarValue(double value1, double value2, double tolerance) {
        return DoubleMath.fuzzyEquals(value1, value2, tolerance);
    }

    public static String stripFormatCodes(String s) {
        return s.replaceAll("§.", "");
    }

    public static String removeFormatting(String s) {
        return stripFormatCodes(s).replace(",", "").trim();
    }

    public static int parseNumber(String input) {
        return (int) parseDoubleNumber(input);
    }

    /**
     * Parses a possibly k/M/B-suffixed numeric string into a {@code double}, preserving
     * decimals and avoiding 32-bit integer truncation/overflow for large coin totals.
     */
    public static double parseDoubleNumber(String input) {
        input = input.toUpperCase(java.util.Locale.ROOT).trim();
        double value = Double.parseDouble(input.replaceAll("[^0-9.]", ""));

        if (input.endsWith("K")) return value * 1_000.0;
        if (input.endsWith("M")) return value * 1_000_000.0;
        if (input.endsWith("B")) return value * 1_000_000_000.0;

        return value;
    }

    public static String formatNumberWithPrefix(double number) {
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

    public static String extractTextAfterWord(String text, String word) {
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

    public static String getPrettyString(double num) {
        return String.format("%,.1f", num);
    }
}
