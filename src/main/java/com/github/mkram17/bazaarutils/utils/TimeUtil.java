package com.github.mkram17.bazaarutils.utils;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import com.github.mkram17.bazaarutils.core.module.InitPhase;
import lombok.Getter;
import org.jetbrains.annotations.NotNull;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

public final class TimeUtil {
    @Getter
    private static volatile ZonedDateTime modInitTime;

    @Getter
    private static volatile long modInitEpochMs;

    public static final ZonedDateTime LAST_BAZAAR_LIMIT_RESET_TIME = ZonedDateTime.of(LocalDate.now(ZoneOffset.UTC), LocalTime.MIDNIGHT, ZoneOffset.UTC);

    private static final DateTimeFormatter LOCAL_TIME_FORMAT =
            DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(ZoneId.systemDefault());

    @BazaarUtilsBinding(phase = InitPhase.PRE_INIT)
    public static final OnModuleInit ON_INIT = () -> {
        ZonedDateTime initTime = ZonedDateTime.now(ZoneOffset.UTC);
        modInitTime = initTime;
        modInitEpochMs = initTime.toInstant().toEpochMilli();
    };

    private TimeUtil() {}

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

    public static @NotNull Describable localTime(long epochMs) {
        return () -> formatLocalTime(epochMs);
    }

    public static @NotNull Describable age(long timestampMs) {
        return () -> formatAge(System.currentTimeMillis(), timestampMs);
    }

    public static @NotNull Describable age(long nowMs, long timestampMs) {
        return () -> formatAge(nowMs, timestampMs);
    }

    public static @NotNull Describable timestampWithAge(long epochMs) {
        return () -> formatTimestampWithAge(epochMs);
    }

    public static @NotNull ZonedDateTime getNextBazaarLimitReset() {
        return LocalDate.now(ZoneOffset.UTC).plusDays(1).atStartOfDay(ZoneOffset.UTC);
    }

    public static long getTimeToBazaarLimitReset() {
        ZonedDateTime now = ZonedDateTime.now(ZoneOffset.UTC);

        return Duration.between(now, getNextBazaarLimitReset()).toSeconds();
    }
}
