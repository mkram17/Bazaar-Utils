package com.github.mkram17.bazaarutils.data.bazaar.book.remote;

import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.debug.DeveloperTool;

import org.jspecify.annotations.NullMarked;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugSelect;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugToggle;

import java.util.List;
import java.util.Objects;

@NullMarked
public final class BazaarApiFetcherSettings {
    public static final long DEFAULT_BASE_INTERVAL_MS = 20_000L;
    public static final long DEFAULT_POST_OFFSET_MS = 500L;
    public static final long DEFAULT_STALE_BACKOFF_MS = 750L;
    public static final long DEFAULT_FAILURE_RETRY_MS = 500L;
    public static final long DEFAULT_REQUEST_TIMEOUT_MS = 15_000L;
    public static final long DEFAULT_FAILURE_ERROR_THRESHOLD = 4L;
    public static final int DEFAULT_STALE_WARNING_THRESHOLD = 5;

    @DeveloperTool
    public static final DebugToggle PAUSE_POLLING = DeveloperTools.toggle(
            "data/book/remote/fetcher/pause_polling",
            "Pauses background Hypixel Bazaar API polling."
    );

    @DeveloperTool
    public static final DebugSelect<Long> BASE_INTERVAL_MS = DeveloperTools.durationMs(
            "data/book/remote/fetcher/base_interval_ms",
            "Base interval between Bazaar API snapshot polls.",
            DEFAULT_BASE_INTERVAL_MS,
            5_000L, 10_000L, 15_000L, 20_000L, 30_000L, 60_000L, 120_000L
    );

    @DeveloperTool
    public static final DebugSelect<Long> POST_OFFSET_MS = DeveloperTools.durationMs(
            "data/book/remote/fetcher/post_offset_ms",
            "Safety offset after expected Hypixel API refresh before polling.",
            DEFAULT_POST_OFFSET_MS,
            0L, 250L, 500L, 1_000L, 2_000L, 5_000L
    );

    @DeveloperTool
    public static final DebugSelect<Long> STALE_BACKOFF_MS = DeveloperTools.durationMs(
            "data/book/remote/fetcher/stale_backoff_ms",
            "Backoff delay when Hypixel returns an unchanged snapshot.",
            DEFAULT_STALE_BACKOFF_MS,
            250L, 500L, 750L, 1_500L, 3_000L, 5_000L
    );

    @DeveloperTool
    public static final DebugSelect<Long> FAILURE_RETRY_MS = DeveloperTools.durationMs(
            "data/book/remote/fetcher/failure_retry_ms",
            "Retry delay after a failed Bazaar API fetch.",
            DEFAULT_FAILURE_RETRY_MS,
            250L, 500L, 1_000L, 2_500L, 5_000L, 10_000L
    );

    @DeveloperTool
    public static final DebugSelect<Long> REQUEST_TIMEOUT_MS = DeveloperTools.durationMs(
            "data/book/remote/fetcher/request_timeout_ms",
            "Timeout before an in-flight Bazaar API request is aborted and retried.",
            DEFAULT_REQUEST_TIMEOUT_MS,
            5_000L, 10_000L, 15_000L, 30_000L, 60_000L
    );

    @DeveloperTool
    public static final DebugSelect<Long> FAILURE_ERROR_THRESHOLD = DeveloperTools.select(
            "data/book/remote/fetcher/failure_error_threshold",
            "Consecutive failed fetches before emitting an error warning.",
            DEFAULT_FAILURE_ERROR_THRESHOLD,
            List.of(1L, 2L, 3L, 4L, 5L, 10L, 20L),
            String::valueOf
    );

    @DeveloperTool
    public static final DebugSelect<Integer> STALE_WARNING_THRESHOLD = DeveloperTools.select(
            "data/book/remote/fetcher/stale_warning_threshold",
            "Consecutive stale responses before logging a warning.",
            DEFAULT_STALE_WARNING_THRESHOLD,
            List.of(1, 3, 5, 10, 20, 50),
            String::valueOf
    );

    private BazaarApiFetcherSettings() {}

    /** Reads every fetcher setting once so a single poll decision sees a consistent set of values. */
    public static Settings current() {
        return new Settings(
                PAUSE_POLLING.get(),
                Objects.requireNonNullElse(BASE_INTERVAL_MS.get(), DEFAULT_BASE_INTERVAL_MS),
                Objects.requireNonNullElse(POST_OFFSET_MS.get(), DEFAULT_POST_OFFSET_MS),
                Objects.requireNonNullElse(STALE_BACKOFF_MS.get(), DEFAULT_STALE_BACKOFF_MS),
                Objects.requireNonNullElse(FAILURE_RETRY_MS.get(), DEFAULT_FAILURE_RETRY_MS),
                Objects.requireNonNullElse(REQUEST_TIMEOUT_MS.get(), DEFAULT_REQUEST_TIMEOUT_MS),
                Objects.requireNonNullElse(FAILURE_ERROR_THRESHOLD.get(), DEFAULT_FAILURE_ERROR_THRESHOLD),
                Objects.requireNonNullElse(STALE_WARNING_THRESHOLD.get(), DEFAULT_STALE_WARNING_THRESHOLD));
    }

    /** Immutable snapshot of the fetcher's developer-tunable settings. */
    public record Settings(
            boolean pollingPaused,
            long baseIntervalMs,
            long postOffsetMs,
            long staleBackoffMs,
            long failureRetryMs,
            long requestTimeoutMs,
            long failureErrorThreshold,
            int staleWarningThreshold
    ) {
        public static final Settings DEFAULTS = new Settings(
                false,
                DEFAULT_BASE_INTERVAL_MS,
                DEFAULT_POST_OFFSET_MS,
                DEFAULT_STALE_BACKOFF_MS,
                DEFAULT_FAILURE_RETRY_MS,
                DEFAULT_REQUEST_TIMEOUT_MS,
                DEFAULT_FAILURE_ERROR_THRESHOLD,
                DEFAULT_STALE_WARNING_THRESHOLD);

        /** Delay from a snapshot's {@code lastUpdated} until Hypixel is expected to publish the next one. */
        public long refreshDelayMs() {
            return baseIntervalMs + postOffsetMs;
        }

        public String describe() {
            return "base=%dms, postOffset=%dms, staleBackoff=%dms, failureRetry=%dms, timeout=%dms, failureErrorThreshold=%d, staleWarningThreshold=%d"
                    .formatted(baseIntervalMs, postOffsetMs, staleBackoffMs, failureRetryMs, requestTimeoutMs,
                            failureErrorThreshold, staleWarningThreshold);
        }
    }
}
