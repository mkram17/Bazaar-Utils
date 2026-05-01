package com.github.mkram17.bazaarutils.data.bazaar.book.remote;

import com.github.mkram17.bazaarutils.utils.Describable;
import org.jetbrains.annotations.NotNull;

/** Tuning parameters for {@link BazaarApiFetcher}'s polling cadence, backoff, and error thresholds. */
public record BazaarApiFetcherSettings(
        long baseIntervalMs,
        long postOffsetMs,
        long staleBackoffMs,
        long failureRetryMs,
        long failureErrorThreshold,
        int staleWarningThreshold
) implements Describable {

    public static final long DEFAULT_BASE_INTERVAL_MS = 20_000L;
    public static final long DEFAULT_POST_OFFSET_MS = 500L;
    public static final long DEFAULT_STALE_BACKOFF_MS = 750L;
    public static final long DEFAULT_FAILURE_RETRY_MS = 500L;
    public static final long DEFAULT_REQUEST_TIMEOUT_MS = 15_000L;
    public static final long DEFAULT_FAILURE_ERROR_THRESHOLD = 4L;
    public static final int DEFAULT_STALE_WARNING_THRESHOLD = 5;

    public static final BazaarApiFetcherSettings DEFAULT = new BazaarApiFetcherSettings(
            DEFAULT_BASE_INTERVAL_MS,
            DEFAULT_POST_OFFSET_MS,
            DEFAULT_STALE_BACKOFF_MS,
            DEFAULT_FAILURE_RETRY_MS,
            DEFAULT_FAILURE_ERROR_THRESHOLD,
            DEFAULT_STALE_WARNING_THRESHOLD);

    @Override
    public @NotNull String describe() {
        return "base=%dms, postOffset=%dms, staleBackoff=%dms, failureRetry=%dms, failureErrorThreshold=%d, staleWarningThreshold=%d".formatted(baseIntervalMs, postOffsetMs, staleBackoffMs, failureRetryMs, failureErrorThreshold, staleWarningThreshold);
    }
}
