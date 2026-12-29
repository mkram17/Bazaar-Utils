package com.github.mkram17.bazaarutils.utils;

import com.github.mkram17.bazaarutils.utils.debug.DiagnosticKey;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.google.common.base.Ticker;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("KeyedThrottle")
class KeyedThrottleTest {
    @Test
    void rejectsNonPositiveMaxKeys() {
        assertThrows(IllegalArgumentException.class, () -> KeyedThrottle.system(0));
        assertThrows(IllegalArgumentException.class, () -> KeyedThrottle.system(-5));
    }

    @Test
    void tracksIntervalsSuppressedCountsAnnotationWallClockAndReset() {
        AtomicLong nanos = new AtomicLong(1_000_000_000L);
        AtomicLong wallMs = new AtomicLong(50_000L);
        Ticker ticker = new Ticker() {
            @Override
            public long read() {
                return nanos.get();
            }
        };
        KeyedThrottle<String> throttle = new KeyedThrottle<>(8, ticker, wallMs::get);
        Duration interval = Duration.ofSeconds(10);

        assertEquals(0L, throttle.lastAllowedWallMs("a"));

        var first = assertInstanceOf(KeyedThrottle.Permit.Allowed.class, throttle.tryAcquire("a", interval));
        assertEquals(0, first.suppressedBefore());
        assertEquals("msg", first.annotate("msg"));
        assertTrue(first.isAllowed());
        assertEquals(50_000L, throttle.lastAllowedWallMs("a"));

        // Different key is independent.
        assertInstanceOf(KeyedThrottle.Permit.Allowed.class, throttle.tryAcquire("b", interval));

        nanos.addAndGet(Duration.ofSeconds(4).toNanos());
        assertSame(KeyedThrottle.Permit.Suppressed.INSTANCE, throttle.tryAcquire("a", interval));
        assertFalse(KeyedThrottle.Permit.Suppressed.INSTANCE.isAllowed());
        nanos.addAndGet(Duration.ofSeconds(5).toNanos());
        assertSame(KeyedThrottle.Permit.Suppressed.INSTANCE, throttle.tryAcquire("a", interval));

        nanos.addAndGet(Duration.ofSeconds(1).toNanos());
        wallMs.set(60_000L);
        var resumed = assertInstanceOf(KeyedThrottle.Permit.Allowed.class, throttle.tryAcquire("a", interval));
        assertEquals(2, resumed.suppressedBefore());
        assertEquals("msg (+2 suppressed)", resumed.annotate("msg"));
        assertEquals(60_000L, throttle.lastAllowedWallMs("a"));

        throttle.reset("a");
        assertEquals(0L, throttle.lastAllowedWallMs("a"));
        var afterReset = assertInstanceOf(KeyedThrottle.Permit.Allowed.class, throttle.tryAcquire("a", interval));
        assertEquals(0, afterReset.suppressedBefore());
    }

    @Test
    void supportsStronglyTypedDiagnosticKeysAndIfAllowed() {
        KeyedThrottle<DiagnosticKey> throttle = KeyedThrottle.system(4);
        AtomicInteger calls = new AtomicInteger();

        ErrorSource apiFetch = ErrorSource.of("data/book/remote/fetcher/fetch");
        ErrorSource storageSave = ErrorSource.of("storage/data/save");

        throttle.tryAcquire(apiFetch, Duration.ofMinutes(1))
                .ifAllowed(ignored -> calls.incrementAndGet());
        throttle.tryAcquire(apiFetch, Duration.ofMinutes(1))
                .ifAllowed(ignored -> calls.incrementAndGet());
        throttle.tryAcquire(storageSave, Duration.ofMinutes(1))
                .ifAllowed(ignored -> calls.incrementAndGet());

        assertEquals(2, calls.get());

        assertEquals(
                Optional.of("ok"),
                throttle.tryAcquire(ErrorSource.of("runtime/tick_scheduler"), Duration.ofMinutes(1))
                        .mapAllowed(allowed -> allowed.annotate("ok")));
        assertEquals(
                Optional.empty(),
                throttle.tryAcquire(ErrorSource.of("runtime/tick_scheduler"), Duration.ofMinutes(1))
                        .mapAllowed(allowed -> allowed.annotate("suppressed")));
    }
}
