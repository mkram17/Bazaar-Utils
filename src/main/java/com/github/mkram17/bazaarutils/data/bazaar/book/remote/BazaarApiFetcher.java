package com.github.mkram17.bazaarutils.data.bazaar.book.remote;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataRegistry;
import com.github.mkram17.bazaarutils.events.bazaar.remote.ApiSnapshotEvent;
import com.github.mkram17.bazaarutils.features.dev.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.APIUtil;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.annotations.autoregistration.RunOnInit;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DebugDump;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DeveloperTool;
import com.github.mkram17.bazaarutils.utils.dev.dumps.DebugDumpBuilder;
import com.github.mkram17.bazaarutils.utils.dev.dumps.DebugDumpProvider;
import com.github.mkram17.bazaarutils.utils.dev.dumps.ErrorReport;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import lombok.Getter;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugSelect;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugToggle;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static com.github.mkram17.bazaarutils.BazaarUtils.EVENT_BUS;

/**
 * Polls the Hypixel Bazaar HTTP endpoint at a fixed interval and posts
 * {@link com.github.mkram17.bazaarutils.events.bazaar.remote.ApiSnapshotEvent} on the game thread
 * whenever a newer snapshot is received.
 *
 * <p>The next fetch is scheduled relative to the snapshot's own {@code lastUpdated} timestamp
 * ({@code lastUpdated + baseIntervalMs + postOffsetMs}) rather than wall-clock time, so
 * fetches stay aligned with Hypixel's actual update cadence rather than drifting.
 *
 * <p>At most one fetch task is outstanding at a time; {@code SCHED_LOCK} serializes
 * schedule/cancel. Consecutive failures back off to {@code failureRetryMs} and surface an
 * error to the player after {@code failureErrorThreshold} consecutive failures.
 * Consecutive identical snapshots are tracked; a warning fires at {@code staleWarningThreshold}.
 */
public final class BazaarApiFetcher {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(BazaarApiFetcher.class);

    private static final Duration THROTTLE_INTERVAL = Duration.ofSeconds(30);

    public static final long DEFAULT_BASE_INTERVAL_MS = 20_000L;
    public static final long DEFAULT_POST_OFFSET_MS = 500L;
    public static final long DEFAULT_STALE_BACKOFF_MS = 750L;
    public static final long DEFAULT_FAILURE_RETRY_MS = 500L;
    public static final long DEFAULT_FAILURE_ERROR_THRESHOLD = 4L;
    public static final int DEFAULT_STALE_WARNING_THRESHOLD = 5;

    @DeveloperTool
    public static final DebugToggle PAUSE_POLLING = DeveloperTools.toggle(
            "data/api/pause_polling",
            "Pauses background Hypixel Bazaar API polling."
    );


    public static boolean isPollingPaused() {
        return PAUSE_POLLING.get();
    }

    @DeveloperTool
    public static final DebugSelect<Long> BASE_INTERVAL_MS = DeveloperTools.select(
            "data/api/base_interval_ms",
            "Base interval between Bazaar API snapshot polls.",
            DEFAULT_BASE_INTERVAL_MS,
            List.of(5_000L, 10_000L, 15_000L, 20_000L, 30_000L, 60_000L, 120_000L),
            millis -> millis + "ms"
    );

    public static long getBaseIntervalMs() {
        return Objects.requireNonNullElse(BASE_INTERVAL_MS.get(), DEFAULT_BASE_INTERVAL_MS);
    }

    @DeveloperTool
    public static final DebugSelect<Long> POST_OFFSET_MS = DeveloperTools.select(
            "data/api/post_offset_ms",
            "Safety offset after expected Hypixel API refresh before polling.",
            DEFAULT_POST_OFFSET_MS,
            List.of(0L, 250L, 500L, 1_000L, 2_000L, 5_000L),
            millis -> millis + "ms"
    );

    public static long getPostOffsetMs() {
        return Objects.requireNonNullElse(POST_OFFSET_MS.get(), DEFAULT_POST_OFFSET_MS);
    }

    @DeveloperTool
    public static final DebugSelect<Long> STALE_BACKOFF_MS = DeveloperTools.select(
            "data/api/stale_backoff_ms",
            "Backoff delay when Hypixel returns an unchanged snapshot.",
            DEFAULT_STALE_BACKOFF_MS,
            List.of(250L, 500L, 750L, 1_500L, 3_000L, 5_000L),
            millis -> millis + "ms"
    );

    public static long getStaleBackoffMs() {
        return Objects.requireNonNullElse(STALE_BACKOFF_MS.get(), DEFAULT_STALE_BACKOFF_MS);
    }

    @DeveloperTool
    public static final DebugSelect<Long> FAILURE_RETRY_MS = DeveloperTools.select(
            "data/api/failure_retry_ms",
            "Retry delay after a failed Bazaar API fetch.",
            DEFAULT_FAILURE_RETRY_MS,
            List.of(250L, 500L, 1_000L, 2_500L, 5_000L, 10_000L),
            millis -> millis + "ms"
    );

    public static long getFailureRetryMs() {
        return Objects.requireNonNullElse(FAILURE_RETRY_MS.get(), DEFAULT_FAILURE_RETRY_MS);
    }

    @DeveloperTool
    public static final DebugSelect<Long> FAILURE_ERROR_THRESHOLD = DeveloperTools.select(
            "data/api/failure_error_threshold",
            "Consecutive failed fetches before emitting an error warning.",
            DEFAULT_FAILURE_ERROR_THRESHOLD,
            List.of(1L, 2L, 3L, 4L, 5L, 10L, 20L),
            String::valueOf
    );

    public static long getFailureErrorThreshold() {
        return Objects.requireNonNullElse(FAILURE_ERROR_THRESHOLD.get(), DEFAULT_FAILURE_ERROR_THRESHOLD);
    }

    @DeveloperTool
    public static final DebugSelect<Integer> STALE_WARNING_THRESHOLD = DeveloperTools.select(
            "data/api/stale_warning_threshold",
            "Consecutive stale responses before logging a warning.",
            DEFAULT_STALE_WARNING_THRESHOLD,
            List.of(1, 3, 5, 10, 20, 50),
            String::valueOf
    );

    public static int getStaleWarningThreshold() {
        return Objects.requireNonNullElse(STALE_WARNING_THRESHOLD.get(), DEFAULT_STALE_WARNING_THRESHOLD);
    }

    @DebugDump
    public static final DebugDumpProvider DEBUG_DUMP = DebugDumpProvider.of("api", 20, BazaarApiFetcher::buildDebugDump);

    private BazaarApiFetcher() {}

    // Serializes schedule/cancel so only one pending fetch task exists at a time.
    private static final Object SCHED_LOCK = new Object();
    private static volatile ScheduledFuture<?> scheduledTask;
    private static volatile long nextPollAtMs = -1L;

    private static final AtomicInteger consecutiveFailures = new AtomicInteger(0);
    private static final AtomicBoolean failureBannerEmitted = new AtomicBoolean(false);
    private static final AtomicInteger consecutiveIdenticalSnapshots = new AtomicInteger(0);

    /** Timestamp of the most recently processed snapshot, or {@code -1} if none has been received this session. */
    @Getter
    private static volatile long lastSnapshotTs = -1;

    public static int getConsecutiveFailures() {
        return consecutiveFailures.get();
    }

    public static int getConsecutiveIdenticalSnapshots() {
        return consecutiveIdenticalSnapshots.get();
    }

    public static long getNextPollDelayMs() {
        long deadline = nextPollAtMs;

        return deadline <= 0L ? -1L : Math.max(0L, deadline - System.currentTimeMillis());
    }


    @RunOnInit
    public static void init() {
        scheduleFetch(0);

        LOG.info("Initialized — base interval {}ms, post-offset {}ms", getBaseIntervalMs(), getPostOffsetMs());
    }

    private static void scheduleFetch(long delayMs) {
        long boundedDelayMs = Math.max(0L, delayMs);

        synchronized (SCHED_LOCK) {
            if (scheduledTask != null && !scheduledTask.isDone()) {
                scheduledTask.cancel(false);
            }

            nextPollAtMs = System.currentTimeMillis() + boundedDelayMs;
            scheduledTask = BazaarUtils.BUExecutorService.schedule(BazaarApiFetcher::fetchOnceSafely, boundedDelayMs, TimeUnit.MILLISECONDS);
        }
    }

    private static void fetchOnceSafely() {
        try {
            fetchOnce();
        } catch (Throwable throwable) {
            PlayerChat.error(
                    LOG,
                    "bazaar_api_fetch_unexpected",
                    "Unexpected error in Bazaar API fetch loop — retrying",
                    throwable,
                    ErrorReport.withTopics("api"));

            scheduleFailureRetry();
        }
    }

    private static void fetchOnce() {
        if (PAUSE_POLLING.get()) {
            long baseIntervalMs = getBaseIntervalMs();

            LOG.debug("API polling paused via dev override — rescheduling in {}ms", baseIntervalMs);
            scheduleFetch(baseIntervalMs);

            return;
        }

        APIUtil.API.getSkyBlockBazaar().whenComplete((reply, throwable) -> {
            try {
                if (throwable != null) {
                    handleFetchFailure(throwable.getClass().getSimpleName(), throwable, true);

                    return;
                }

                if (reply == null || !reply.isSuccess()) {
                    handleFetchFailure("unsuccessful reply", new RuntimeException("API reply was null or not successful"), true);

                    return;
                }

                ApiSnapshotEvent event = BazaarApiConverter.convert(reply);
                long snapshotTs = event.getTimestamp();

                if (snapshotTs <= 0) {
                    handleFetchFailure("lastUpdated <= 0", new RuntimeException("lastUpdated <= 0"), false);

                    return;
                }

                consecutiveFailures.set(0);
                failureBannerEmitted.set(false);

                handleSnapshotResult(event, snapshotTs);
                scheduleNextFromSnapshot(Math.max(snapshotTs, lastSnapshotTs));
            } catch (Throwable t) {
                handleFetchFailure("Unexpected error in fetch completion. Retry in " + getFailureRetryMs() + "ms", t, true);
            }
        });
    }

    private static void handleFetchFailure(String reason, Throwable cause, boolean countFailures) {
        int failureCount = countFailures ? consecutiveFailures.incrementAndGet() : consecutiveFailures.get();
        long threshold = getFailureErrorThreshold();

        if (countFailures && failureCount >= threshold && failureBannerEmitted.compareAndSet(false, true)) {
            PlayerChat.error(
                    LOG,
                    "bazaar_api_fetch",
                    "API fetch has failed " + failureCount + " times in a row — price data is stale",
                    cause,
                    ErrorReport.create().field("reason", reason).attach("api"));
        } else if (countFailures && failureCount >= threshold) {
            LOG.warnThrottled("fetch-failure-ongoing", THROTTLE_INTERVAL,
                    "Fetch failure: {} — retry in {}ms (consecutive={})",
                    reason, getFailureRetryMs(), failureCount, cause);
        } else {
            LOG.warnThrottled("fetch-failure", THROTTLE_INTERVAL,
                    "Fetch failure: {} — retry in {}ms (consecutive={})",
                    reason, getFailureRetryMs(), failureCount, cause);
        }

        scheduleFailureRetry();
    }

    private static void scheduleFailureRetry() {
        scheduleFetch(getFailureRetryMs());
    }

    private static void handleSnapshotResult(ApiSnapshotEvent event, long snapshotTs) {
        if (snapshotTs > lastSnapshotTs) {
            handleNewSnapshot(event, snapshotTs);
            return;
        }

        if (snapshotTs == lastSnapshotTs) {
            handleUnchangedSnapshot(snapshotTs);
            return;
        }

        LOG.warnThrottled("out-of-order", THROTTLE_INTERVAL, "Ignoring out-of-order API snapshot — ts={} < last={}", snapshotTs, lastSnapshotTs);
    }

    private static void handleNewSnapshot(ApiSnapshotEvent event, long snapshotTs) {
        long previousSnapshotTs = lastSnapshotTs;

        lastSnapshotTs = snapshotTs;
        consecutiveIdenticalSnapshots.set(0);

        // Marshall to game thread before posting — the event bus has no thread
        // safety guarantees and all subscribers expect to run on the game thread.
        Minecraft.getInstance().execute(() -> event.post(EVENT_BUS));

        if (previousSnapshotTs == -1) {
            LOG.info("First API snapshot received — ts={}", snapshotTs);

            return;
        }

        LOG.debug("API snapshot received — ts={} (Δ{}ms)", snapshotTs, snapshotTs - previousSnapshotTs);
    }

    private static void handleUnchangedSnapshot(long snapshotTs) {
        int count = consecutiveIdenticalSnapshots.incrementAndGet();

        LOG.debug("Snapshot unchanged — ts={} x{}", snapshotTs, count);

        if (count >= getStaleWarningThreshold()) {
            LOG.warnThrottled("stale-snapshot", THROTTLE_INTERVAL,
                    "API stale snapshot x{} — ts={} — server may be lagging or baseIntervalMs too short",
                    count, snapshotTs);
        }
    }

    private static void scheduleNextFromSnapshot(long snapshotTs) {
        long baseIntervalMs = getBaseIntervalMs();
        long staleBackoffMs = getStaleBackoffMs();
        long nowMs = System.currentTimeMillis();
        long expectedNextFetchAtMs = snapshotTs + baseIntervalMs + getPostOffsetMs();

        long nextDelayMs;
        if (nowMs >= expectedNextFetchAtMs) {
            int staleStreak = Math.min(consecutiveIdenticalSnapshots.get(), 5);
            nextDelayMs = Math.min(staleBackoffMs << staleStreak, baseIntervalMs);
        } else {
            long idealDelayMs = expectedNextFetchAtMs - nowMs;
            nextDelayMs = Math.max(idealDelayMs, staleBackoffMs);
        }

        LOG.trace("Next fetch in {}ms — expected={} now={}", nextDelayMs, expectedNextFetchAtMs, nowMs);

        scheduleFetch(nextDelayMs);
    }

    public static @NotNull DebugDumpBuilder.RootDump buildDebugDump() {
        long lastTs = getLastSnapshotTs();
        long nextDelayMs = getNextPollDelayMs();
        boolean paused = isPollingPaused();
        long baseIntervalMs = getBaseIntervalMs();
        long postOffsetMs = getPostOffsetMs();
        long staleBackoffMs = getStaleBackoffMs();
        long failureRetryMs = getFailureRetryMs();
        long failureErrorThreshold = getFailureErrorThreshold();
        int staleWarningThreshold = getStaleWarningThreshold();

        var root = DebugDumpBuilder.root("Bazaar Utils - API & Market Poller");
        if (lastTs <= 0L) {
            root.field("Last Snapshot", "none");
        } else {
            root.field("Last Snapshot", TimeUtil.formatTimestampWithAge(lastTs));
        }

        String nextPollText;
        if (nextDelayMs < 0L) {
            nextPollText = "unscheduled (paused: " + paused + ")";
        } else if (nextDelayMs == 0L) {
            nextPollText = "in-flight (paused: " + paused + ")";
        } else {
            nextPollText = String.format(Locale.US, "in %.1fs (paused: %s)", nextDelayMs / 1000.0, paused);
        }

        root.field("Next Poll", nextPollText)
                .field("Consecutive Failures", getConsecutiveFailures() + " / " + failureErrorThreshold)
                .field("Identical Snapshots", getConsecutiveIdenticalSnapshots() + " / " + staleWarningThreshold)
                .field("Settings", "base=%dms, postOffset=%dms, staleBackoff=%dms, failureRetry=%dms, failureErrorThreshold=%d, staleWarningThreshold=%d"
                        .formatted(baseIntervalMs, postOffsetMs, staleBackoffMs, failureRetryMs, failureErrorThreshold, staleWarningThreshold))
                .field("Loaded Products", BazaarDataRegistry.productIds().size());

        return root;
    }
}