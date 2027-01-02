package com.github.mkram17.bazaarutils.utils;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;

@Tag("unit")
@DisplayName("TimeUtil")
class TimeUtilTest {
    @Test
    @DisplayName("lastBazaarLimitReset and getNextBazaarLimitReset advance cleanly across UTC midnight rollover")
    void bazaarLimitResetAdvancesAcrossUtcMidnight() {
        Instant beforeMidnight = Instant.parse("2026-06-15T23:59:59Z");
        Instant exactMidnight = Instant.parse("2026-06-16T00:00:00Z");
        Instant afterMidnight = Instant.parse("2026-06-16T00:00:01Z");

        assertEquals(
                Instant.parse("2026-06-15T00:00:00Z"),
                TimeUtil.lastBazaarLimitReset(beforeMidnight).toInstant());
        assertEquals(
                Instant.parse("2026-06-16T00:00:00Z"),
                TimeUtil.lastBazaarLimitReset(exactMidnight).toInstant());
        assertEquals(
                Instant.parse("2026-06-16T00:00:00Z"),
                TimeUtil.lastBazaarLimitReset(afterMidnight).toInstant());

        assertEquals(
                Instant.parse("2026-06-16T00:00:00Z"),
                TimeUtil.getNextBazaarLimitReset(beforeMidnight).toInstant());
        assertEquals(
                Instant.parse("2026-06-17T00:00:00Z"),
                TimeUtil.getNextBazaarLimitReset(exactMidnight).toInstant());
        assertEquals(
                Instant.parse("2026-06-17T00:00:00Z"),
                TimeUtil.getNextBazaarLimitReset(afterMidnight).toInstant());
    }
}
