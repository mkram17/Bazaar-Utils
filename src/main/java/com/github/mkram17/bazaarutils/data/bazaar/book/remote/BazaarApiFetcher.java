package com.github.mkram17.bazaarutils.data.bazaar.book.remote;

import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.lifecycle.OnClientStarted;
import com.github.mkram17.bazaarutils.core.lifecycle.OnClientStopping;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.core.BazaarUtilsWorkerExecutor;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataRegistry;
import com.github.mkram17.bazaarutils.events.bazaar.remote.ApiSnapshotEvent;
import com.github.mkram17.bazaarutils.utils.APIUtil;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.debug.DebugDump;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import lombok.Getter;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static com.github.mkram17.bazaarutils.BazaarUtils.EVENT_BUS;

/**
 * Polls the Hypixel Bazaar HTTP endpoint at a fixed interval and posts
 * {@link ApiSnapshotEvent} on the game thread whenever a newer snapshot is received.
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
@BazaarUtilsModule(priority = Priority.LOW)
public final class BazaarApiFetcher implements OnClientStarted, OnClientStopping {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(BazaarApiFetcher.class);
    private static final Duration THROTTLE_INTERVAL = Duration.ofSeconds(30);

    // Serializes schedule/cancel so only one pending fetch task exists at a time.
    private static final Object SCHED_LOCK = new Object();

    private static final AtomicInteger consecutiveFailures = new AtomicInteger(0);
    private static final AtomicBoolean failureBannerEmitted = new AtomicBoolean(false);
    private static final AtomicInteger consecutiveIdenticalSnapshots = new AtomicInteger(0);
    private static final AtomicLong deliveryGeneration = new AtomicLong(0L);
    private static final AtomicBoolean started = new AtomicBoolean(false);
    private static final AtomicBoolean stopping = new AtomicBoolean(false);

    private static volatile ScheduledFuture<?> scheduledTask;
    private static volatile long nextPollAtMs = -1L;
    private static volatile @Nullable FailureRecord lastFailure = null;

    /** Timestamp of the most recently processed snapshot, or {@code -1} if none has been received this session. */
    @Getter
    private static volatile long lastSnapshotTs = -1;

    @Getter
    private static volatile long lastAppliedSnapshotTs = -1L;

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    @Override
    public void onClientStarted(@NotNull Minecraft client) {
        init();
    }

    @Override
    public void onClientStopping(@NotNull Minecraft client) {
        stopping.set(true);

        synchronized (SCHED_LOCK) {
            if (scheduledTask != null && !scheduledTask.isDone()) {
                scheduledTask.cancel(false);
            }
            nextPollAtMs = -1L;
        }

        if (started.compareAndSet(true, false)) {
            APIUtil.API.shutdown();
        }
    }

    public static void init() {
        stopping.set(false);
        started.set(true);
        scheduleFetch(0);

        LOG.info("Initialized — base interval {}ms, post-offset {}ms",
                BazaarApiFetcherSettings.getBaseIntervalMs(), BazaarApiFetcherSettings.getPostOffsetMs());
    }

    // ── Public API ────────────────────────────────────────────────────────────

    public static boolean hasAppliedSnapshot() {
        return lastAppliedSnapshotTs >= 0L;
    }

    public static void markSnapshotApplied(long snapshotTs) {
        lastAppliedSnapshotTs = Math.max(lastAppliedSnapshotTs, snapshotTs);
    }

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

    // ── Debug ─────────────────────────────────────────────────────────────────

    public static final @NotNull DebugDumpTopic TOPIC =
            DebugDumpTopic.of("data/api", "API & Market Poller");

    private static final @NotNull ErrorSource.Scope ERRORS =
            ErrorSource.scope("data/book/remote/fetcher", TOPIC);

    @DebugDump
    public static final DebugDumpEntry DUMP = DebugDumpEntry.live(TOPIC, dump -> {
        boolean paused = BazaarApiFetcherSettings.isPollingPaused();
        long baseIntervalMs = BazaarApiFetcherSettings.getBaseIntervalMs();
        long postOffsetMs = BazaarApiFetcherSettings.getPostOffsetMs();
        long staleBackoffMs = BazaarApiFetcherSettings.getStaleBackoffMs();
        long failureRetryMs = BazaarApiFetcherSettings.getFailureRetryMs();
        long failureErrorThreshold = BazaarApiFetcherSettings.getFailureErrorThreshold();
        int staleWarningThreshold = BazaarApiFetcherSettings.getStaleWarningThreshold();

        long snapshotTs = getLastSnapshotTs();
        long nextDelayMs = getNextPollDelayMs();
        String nextPollText;
        if (paused) {
            nextPollText = nextDelayMs > 0L
                    ? String.format(Locale.US, "paused (next check in %.1fs)", nextDelayMs / 1000.0)
                    : "paused";
        } else if (nextDelayMs < 0L) {
            nextPollText = "unscheduled";
        } else if (nextDelayMs == 0L) {
            nextPollText = "in-flight";
        } else {
            nextPollText = String.format(Locale.US, "in %.1fs", nextDelayMs / 1000.0);
        }

        FailureRecord failure = lastFailure;
        dump.field("Last Snapshot", snapshotTs <= 0L ? "none" : TimeUtil.formatTimestampWithAge(snapshotTs))
                .field("Next Poll", nextPollText)
                .field("Consecutive Failures", getConsecutiveFailures() + " / " + failureErrorThreshold);
        if (failure != null) {
            dump.field("Last Failure", failure.reason() + " — " + TimeUtil.formatTimestampWithAge(failure.atMs()));
        }
        dump.field("Identical Snapshots", getConsecutiveIdenticalSnapshots() + " / " + staleWarningThreshold)
                .field("Settings", "base=%dms, postOffset=%dms, staleBackoff=%dms, failureRetry=%dms, failureErrorThreshold=%d, staleWarningThreshold=%d"
                        .formatted(baseIntervalMs, postOffsetMs, staleBackoffMs, failureRetryMs, failureErrorThreshold, staleWarningThreshold))
                .field("Loaded Products", BazaarDataRegistry.productIds().size());
    });

    // ── Fetch Pipeline ────────────────────────────────────────────────────────

    private static void scheduleFetch(long delayMs) {
        if (stopping.get()) {
            return;
        }

        long boundedDelayMs = Math.max(0L, delayMs);

        synchronized (SCHED_LOCK) {
            if (stopping.get()) {
                return;
            }

            if (scheduledTask != null && !scheduledTask.isDone()) {
                scheduledTask.cancel(false);
            }

            nextPollAtMs = System.currentTimeMillis() + boundedDelayMs;
            scheduledTask = BazaarUtilsWorkerExecutor.shared().schedule(
                    BazaarApiFetcher::fetchOnceSafely,
                    boundedDelayMs,
                    TimeUnit.MILLISECONDS
            );
        }
    }

    private static void fetchOnceSafely() {
        if (stopping.get()) {
            return;
        }

        try {
            fetchOnce();
        } catch (Throwable throwable) {
            if (stopping.get()) {
                return;
            }

            PlayerChat.error(
                    LOG,
                    ERRORS.of("fetch_unexpected"),
                    "Unexpected error in Bazaar API fetch loop — retrying",
                    throwable,
                    ErrorReport.create());

            scheduleFailureRetry();
        }
    }

    private static void fetchOnce() {
        if (stopping.get()) {
            return;
        }

        if (BazaarApiFetcherSettings.isPollingPaused()) {
            long baseIntervalMs = BazaarApiFetcherSettings.getBaseIntervalMs();

            LOG.debug("API polling paused via dev override — rescheduling in {}ms", baseIntervalMs);
            scheduleFetch(baseIntervalMs);
            return;
        }

        APIUtil.API.getSkyBlockBazaar()
                .orTimeout(BazaarApiFetcherSettings.getRequestTimeoutMs(), TimeUnit.MILLISECONDS)
                .whenComplete((reply, throwable) -> {
                    if (stopping.get()) {
                        return;
                    }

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
                    } catch (Throwable completionError) {
                        handleFetchFailure("Unexpected error in fetch completion", completionError, true);
                    }
                });
    }

    private static void handleFetchFailure(@NotNull String reason, @NotNull Throwable cause, boolean countFailures) {
        if (stopping.get()) {
            return;
        }

        int failureCount = countFailures ? consecutiveFailures.incrementAndGet() : consecutiveFailures.get();
        lastFailure = new FailureRecord(reason, System.currentTimeMillis());
        long threshold = BazaarApiFetcherSettings.getFailureErrorThreshold();
        boolean pastThreshold = countFailures && failureCount >= threshold;

        if (pastThreshold && failureBannerEmitted.compareAndSet(false, true)) {
            PlayerChat.error(
                    LOG,
                    ERRORS.of("fetch"),
                    "API fetch has failed " + failureCount + " times in a row — price data is stale",
                    cause,
                    ErrorReport.create());
        } else {
            LOG.warnThrottled(
                    pastThreshold ? "fetch-failure-ongoing" : "fetch-failure",
                    THROTTLE_INTERVAL,
                    "Fetch failure: {} — retry in {}ms (consecutive={})",
                    reason, BazaarApiFetcherSettings.getFailureRetryMs(), failureCount, cause);
        }

        scheduleFailureRetry();
    }

    private static void scheduleFailureRetry() {
        scheduleFetch(BazaarApiFetcherSettings.getFailureRetryMs());
    }

    private static void handleSnapshotResult(@NotNull ApiSnapshotEvent event, long snapshotTs) {
        if (snapshotTs > lastSnapshotTs) {
            handleNewSnapshot(event, snapshotTs);
            return;
        }

        if (snapshotTs == lastSnapshotTs) {
            handleUnchangedSnapshot(snapshotTs);
            return;
        }

        LOG.warnThrottled("out-of-order", THROTTLE_INTERVAL,
                "Ignoring out-of-order API snapshot — ts={} < last={}",
                TimeUtil.localTime(snapshotTs), TimeUtil.localTime(lastSnapshotTs));
    }

    private static void handleNewSnapshot(@NotNull ApiSnapshotEvent event, long snapshotTs) {
        long previousSnapshotTs = lastSnapshotTs;

        lastSnapshotTs = snapshotTs;
        consecutiveIdenticalSnapshots.set(0);
        lastFailure = null;

        // Marshall to game thread before posting — the event bus has no thread
        // safety guarantees and all subscribers expect to run on the game thread.
        long generation = deliveryGeneration.incrementAndGet();
        Minecraft.getInstance().execute(() -> {
            if (deliveryGeneration.get() != generation) return;
            event.post(EVENT_BUS);
        });

        if (previousSnapshotTs == -1) {
            LOG.info("First API snapshot received — ts={}", TimeUtil.localTime(snapshotTs));
            return;
        }

        LOG.debug("API snapshot received — ts={} (Δ{}ms)", TimeUtil.localTime(snapshotTs), snapshotTs - previousSnapshotTs);
    }

    private static void handleUnchangedSnapshot(long snapshotTs) {
        int count = consecutiveIdenticalSnapshots.incrementAndGet();

        LOG.debug("Snapshot unchanged — ts={} x{}", TimeUtil.localTime(snapshotTs), count);

        if (count >= BazaarApiFetcherSettings.getStaleWarningThreshold()) {
            LOG.warnThrottled("stale-snapshot", THROTTLE_INTERVAL,
                    "API stale snapshot x{} — ts={} — server may be lagging or baseIntervalMs too short",
                    count, TimeUtil.localTime(snapshotTs));
        }
    }

    private static void scheduleNextFromSnapshot(long snapshotTs) {
        long baseIntervalMs = BazaarApiFetcherSettings.getBaseIntervalMs();
        long postOffsetMs = BazaarApiFetcherSettings.getPostOffsetMs();
        long staleBackoffMs = BazaarApiFetcherSettings.getStaleBackoffMs();
        long maxDelayMs = Math.max(staleBackoffMs, baseIntervalMs + postOffsetMs);
        long nowMs = System.currentTimeMillis();
        long expectedNextFetchAtMs = snapshotTs + baseIntervalMs + postOffsetMs;

        long nextDelayMs;
        if (nowMs >= expectedNextFetchAtMs) {
            int staleStreak = Math.min(consecutiveIdenticalSnapshots.get(), 5);
            nextDelayMs = Math.min(staleBackoffMs << staleStreak, baseIntervalMs);
        } else {
            long idealDelayMs = expectedNextFetchAtMs - nowMs;
            nextDelayMs = Math.clamp(idealDelayMs, staleBackoffMs, maxDelayMs);
        }

        LOG.trace("Next fetch in {}ms — expected={} now={}",
                nextDelayMs, TimeUtil.localTime(expectedNextFetchAtMs), TimeUtil.localTime(nowMs));

        scheduleFetch(nextDelayMs);
    }

    // ── Internal Types ────────────────────────────────────────────────────────

    private record FailureRecord(@NotNull String reason, long atMs) {}
}
