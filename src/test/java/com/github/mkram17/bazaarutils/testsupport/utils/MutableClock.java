package com.github.mkram17.bazaarutils.testsupport.utils;

import com.google.common.base.Ticker;
import org.jetbrains.annotations.NotNull;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.TimeUnit;

/**
 * Deterministic UTC {@link Clock} for testing time-based buffering, expiry, and throttling
 * without wall-clock sleeps.
 */
public final class MutableClock extends Clock {
    private @NotNull Instant current;

    public MutableClock(@NotNull Instant start) {
        this.current = start;
    }

    // ── Public API ────────────────────────────────────────────────────────

    public static @NotNull MutableClock at(@NotNull Instant start) {
        return new MutableClock(start);
    }

    public static @NotNull MutableClock utc(@NotNull String isoInstant) {
        return new MutableClock(Instant.parse(isoInstant));
    }

    public @NotNull MutableClock advance(@NotNull Duration delta) {
        this.current = this.current.plus(delta);
        return this;
    }

    public @NotNull MutableClock advanceMillis(long millis) {
        this.current = this.current.plusMillis(millis);
        return this;
    }

    public @NotNull MutableClock set(@NotNull Instant instant) {
        this.current = instant;
        return this;
    }

    public @NotNull Ticker asTicker() {
        return new Ticker() {
            @Override
            public long read() {
                Instant now = current;
                return TimeUnit.SECONDS.toNanos(now.getEpochSecond()) + now.getNano();
            }
        };
    }

    @Override
    public @NotNull ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public @NotNull Clock withZone(@NotNull ZoneId zone) {
        return this;
    }

    @Override
    public @NotNull Instant instant() {
        return current;
    }
}
