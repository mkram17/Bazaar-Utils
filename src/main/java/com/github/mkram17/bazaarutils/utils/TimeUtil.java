package com.github.mkram17.bazaarutils.utils;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import com.github.mkram17.bazaarutils.core.module.InitPhase;

import lombok.Getter;
import org.jspecify.annotations.NullMarked;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

@NullMarked
public final class TimeUtil {
    @Getter
    private static volatile ZonedDateTime modInitTime = ZonedDateTime.now(ZoneOffset.UTC);

    @Getter
    private static volatile long modInitEpochMs;

    private static final DateTimeFormatter LOCAL_TIME_FORMAT =
            DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(ZoneId.systemDefault());

    @BazaarUtilsBinding(phase = InitPhase.PRE_INIT)
    public static final OnModuleInit ON_INIT = () -> {
        ZonedDateTime initTime = ZonedDateTime.now(ZoneOffset.UTC);
        modInitTime = initTime;
        modInitEpochMs = initTime.toInstant().toEpochMilli();
    };

    private TimeUtil() {}

    public static String formatLocalTime(long epochMs) {
        return LOCAL_TIME_FORMAT.format(Instant.ofEpochMilli(epochMs));
    }

    public static String formatAge(long nowMs, long timestampMs) {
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

    public static String formatTimestampWithAge(long epochMs) {
        long now = System.currentTimeMillis();

        return formatLocalTime(epochMs) + " (" + formatAge(now, epochMs) + ")";
    }

    public static Describable localTime(long epochMs) {
        return () -> formatLocalTime(epochMs);
    }

    public static Describable age(long timestampMs) {
        return () -> formatAge(System.currentTimeMillis(), timestampMs);
    }

    public static Describable age(long nowMs, long timestampMs) {
        return () -> formatAge(nowMs, timestampMs);
    }

    public static Describable timestampWithAge(long epochMs) {
        return () -> formatTimestampWithAge(epochMs);
    }

    public static ZonedDateTime lastBazaarLimitReset() {
        return lastBazaarLimitReset(Instant.now());
    }

    public static ZonedDateTime lastBazaarLimitReset(Instant now) {
        return LocalDate.ofInstant(now, ZoneOffset.UTC).atStartOfDay(ZoneOffset.UTC);
    }

    public static ZonedDateTime getNextBazaarLimitReset() {
        return getNextBazaarLimitReset(Instant.now());
    }

    public static ZonedDateTime getNextBazaarLimitReset(Instant now) {
        return LocalDate.ofInstant(now, ZoneOffset.UTC).plusDays(1).atStartOfDay(ZoneOffset.UTC);
    }

    public static long getTimeToBazaarLimitReset() {
        Instant now = Instant.now();

        return Duration.between(now, getNextBazaarLimitReset(now)).toSeconds();
    }
}
