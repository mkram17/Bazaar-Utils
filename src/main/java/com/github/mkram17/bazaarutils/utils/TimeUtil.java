package com.github.mkram17.bazaarutils.utils;

import java.time.*;
import java.time.format.DateTimeFormatter;

import javax.swing.Timer;

import com.github.mkram17.bazaarutils.utils.annotations.autoregistration.RunOnInit;
import lombok.Getter;
import org.jetbrains.annotations.NotNull;

public class TimeUtil {
    @Getter
    private static ZonedDateTime modInitTime;
    @Getter
    private static long modInitEpochMs;
    public static final ZonedDateTime LAST_BAZAAR_LIMIT_RESET_TIME = ZonedDateTime.of(LocalDate.now(ZoneOffset.UTC), LocalTime.MIDNIGHT, ZoneOffset.UTC);
    @Getter
    private static ZonedDateTime nextBazaarLimitReset;
    @Getter
    private static long timeToBazaarLimitReset;

    private static final DateTimeFormatter LOCAL_TIME_FORMAT =
            DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(ZoneId.systemDefault());

    public static @NotNull String formatLocalTime(long epochMs) {
        return LOCAL_TIME_FORMAT.format(Instant.ofEpochMilli(epochMs));
    }

    public static @NotNull String formatAge(long nowMs, long timestampMs) {
        Duration elapsed = Duration.ofMillis(Math.max(0L, nowMs - timestampMs));
        if (elapsed.toMinutes() < 1L) return elapsed.toSeconds() + "s ago";

        long hours = elapsed.toHours();
        if (hours < 1L) {
            int remainingSeconds = elapsed.toSecondsPart();
            return remainingSeconds == 0
                    ? elapsed.toMinutes() + "m ago"
                    : elapsed.toMinutes() + "m " + remainingSeconds + "s ago";
        }

        int remainingMinutes = elapsed.toMinutesPart();
        return remainingMinutes == 0
                ? hours + "h ago"
                : hours + "h " + remainingMinutes + "m ago";
    }

    public static @NotNull String formatTimestampWithAge(long epochMs) {
        long now = System.currentTimeMillis();
        return formatLocalTime(epochMs) + " (" + formatAge(now, epochMs) + ")";
    }

    private static void updateTime() {
        nextBazaarLimitReset = modInitTime.toLocalDate().plusDays(1).atStartOfDay(ZoneOffset.UTC);
        timeToBazaarLimitReset = Duration.between(modInitTime, nextBazaarLimitReset).toSeconds();
    }

    @RunOnInit
    public static void startTimer() {
        modInitTime = ZonedDateTime.now(ZoneOffset.UTC);
        modInitEpochMs = modInitTime.toInstant().toEpochMilli();

        updateTime();

        Timer timer = new Timer(10 * 1000, e -> {
            updateTime();
        });

        timer.setRepeats(true);
        timer.start();
    }
}
