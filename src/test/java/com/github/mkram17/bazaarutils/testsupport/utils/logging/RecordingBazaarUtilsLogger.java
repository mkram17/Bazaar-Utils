package com.github.mkram17.bazaarutils.testsupport.utils.logging;

import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.logging.DefaultBazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.logging.DefaultBazaarUtilsLoggerBridge;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Marker;
import org.slf4j.event.Level;
import org.slf4j.helpers.AbstractLogger;
import org.slf4j.helpers.MessageFormatter;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * In-memory recording fake for {@link BazaarUtilsLogger} backed by a real
 * {@link DefaultBazaarUtilsLogger} and an SLF4J {@link AbstractLogger} sink.
 *
 * <p>Avoids mocking the sealed {@link BazaarUtilsLogger} hierarchy or coupling tests to
 * {@link DefaultBazaarUtilsLogger} internals, while exercising real formatting, deduplication,
 * and throttling behavior with a controllable monotonic clock.
 */
public final class RecordingBazaarUtilsLogger {
    private final List<LogEntry> entries = new ArrayList<>();
    private final AtomicLong nanoClock = new AtomicLong(1_000_000_000L);
    private final DefaultBazaarUtilsLogger logger;

    public RecordingBazaarUtilsLogger(
            @NotNull String scope,
            boolean devEnvironment,
            @NotNull BooleanSupplier localPromotion
    ) {
        this.logger = DefaultBazaarUtilsLoggerBridge.create(
                new CapturingSlf4jLogger(entries),
                scope,
                devEnvironment,
                localPromotion,
                nanoClock::get);
    }

    public RecordingBazaarUtilsLogger() {
        this("Test", false, () -> false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public @NotNull BazaarUtilsLogger logger() {
        return logger;
    }

    public void advanceClock(@NotNull Duration duration) {
        nanoClock.addAndGet(duration.toNanos());
    }

    public @NotNull List<LogEntry> entries() {
        return List.copyOf(entries);
    }

    public @NotNull List<LogEntry> entries(@NotNull Level level) {
        return entries.stream().filter(entry -> entry.level() == level).toList();
    }

    public @NotNull List<LogEntry> warnings() {
        return entries(Level.WARN);
    }

    public @NotNull List<LogEntry> errors() {
        return entries(Level.ERROR);
    }

    public void clear() {
        entries.clear();
    }

    public void assertNoErrors() {
        List<LogEntry> errorEntries = errors();
        assertTrue(errorEntries.isEmpty(), () -> "Expected no ERROR logs, found: " + errorEntries);
    }

    public @NotNull LogEntry assertWarningContaining(@NotNull String expectedSnippet) {
        return warnings().stream()
                .filter(entry -> entry.message().contains(expectedSnippet))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "Expected WARN log containing '" + expectedSnippet + "', but warnings were: " + warnings()));
    }

    public @NotNull LogEntry assertErrorContaining(@NotNull String expectedSnippet) {
        return errors().stream()
                .filter(entry -> entry.message().contains(expectedSnippet))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "Expected ERROR log containing '" + expectedSnippet + "', but errors were: " + errors()));
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    public record LogEntry(
            @NotNull Level level,
            @NotNull String message,
            @Nullable Throwable throwable
    ) {}

    private static final class CapturingSlf4jLogger extends AbstractLogger {
        private final List<LogEntry> sink;

        private CapturingSlf4jLogger(@NotNull List<LogEntry> sink) {
            this.name = "RecordingBazaarUtilsLogger";
            this.sink = sink;
        }

        @Override
        public boolean isTraceEnabled() {
            return true;
        }

        @Override
        public boolean isTraceEnabled(Marker marker) {
            return true;
        }

        @Override
        public boolean isDebugEnabled() {
            return true;
        }

        @Override
        public boolean isDebugEnabled(Marker marker) {
            return true;
        }

        @Override
        public boolean isInfoEnabled() {
            return true;
        }

        @Override
        public boolean isInfoEnabled(Marker marker) {
            return true;
        }

        @Override
        public boolean isWarnEnabled() {
            return true;
        }

        @Override
        public boolean isWarnEnabled(Marker marker) {
            return true;
        }

        @Override
        public boolean isErrorEnabled() {
            return true;
        }

        @Override
        public boolean isErrorEnabled(Marker marker) {
            return true;
        }

        @Override
        protected String getFullyQualifiedCallerName() {
            return CapturingSlf4jLogger.class.getName();
        }

        @Override
        protected void handleNormalizedLoggingCall(
                Level level,
                Marker marker,
                String messagePattern,
                Object[] arguments,
                Throwable throwable
        ) {
            String formatted = arguments == null || arguments.length == 0
                    ? (messagePattern == null ? "" : messagePattern)
                    : MessageFormatter.basicArrayFormat(messagePattern, arguments);
            sink.add(new LogEntry(level, formatted, throwable));
        }
    }
}
