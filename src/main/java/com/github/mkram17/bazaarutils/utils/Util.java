package com.github.mkram17.bazaarutils.utils;

import com.github.mkram17.bazaarutils.utils.annotations.autoregistration.RunOnInit;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.google.common.math.DoubleMath;
import lombok.AllArgsConstructor;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.regex.Pattern;

public final class Util {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(Util.class);
    private static final Pattern FORMAT_CODE_PATTERN = Pattern.compile("§.");

    private static final LinkedList<ScheduledTask> tasks = new LinkedList<>();

    private Util() {}

    @RunOnInit
    public static void subscribeTicks() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            List<Runnable> actionsToRun = null;

            synchronized (tasks) {
                if (tasks.isEmpty()) return;

                Iterator<ScheduledTask> iterator = tasks.iterator();
                while (iterator.hasNext()) {
                    ScheduledTask task = iterator.next();
                    task.ticksLeft--;
                    if (task.ticksLeft <= 0) {
                        if (actionsToRun == null) actionsToRun = new ArrayList<>();
                        actionsToRun.add(task.action);
                        iterator.remove();
                    }
                }
            }

            if (actionsToRun == null) return;

            for (Runnable action : actionsToRun) {
                try {
                    action.run();
                } catch (Exception exception) {
                    PlayerChat.error(
                            LOG,
                            "tick-scheduler",
                            "Error executing scheduled task",
                            exception,
                            ErrorReport.create());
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

    public static boolean genericIsSimilarValue(double value1, double value2, double tolerance) {
        return DoubleMath.fuzzyEquals(value1, value2, tolerance);
    }

    public static @NotNull String stripFormatCodes(@NotNull String text) {
        return FORMAT_CODE_PATTERN.matcher(text).replaceAll("");
    }

    public static @NotNull String removeFormatting(@NotNull String s) {
        return stripFormatCodes(s).replace(",", "").trim();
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
