package com.github.mkram17.bazaarutils.data.bazaar.book.remote;

import com.github.mkram17.bazaarutils.core.BazaarUtilsWorkerExecutor;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.lifecycle.OnClientStarted;
import com.github.mkram17.bazaarutils.core.lifecycle.OnClientStopping;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataRegistry;
import com.github.mkram17.bazaarutils.data.bazaar.sources.remote.ApiSnapshotDataSource;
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

import net.hypixel.api.reply.skyblock.SkyBlockBazaarReply;
import net.minecraft.client.Minecraft;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Polls the Hypixel Bazaar HTTP endpoint, converts snapshots off-thread on
 * {@link BazaarUtilsWorkerExecutor#market()}, and hands new ones to {@link ApiSnapshotDataSource}.
 *
 * <p>The next fetch is scheduled relative to the snapshot's own {@code lastUpdated} timestamp
 * rather than wall-clock time (see {@link PollCadence}), so fetches stay aligned with Hypixel's
 * actual update cadence instead of drifting.
 *
 * <p>At most one fetch task is outstanding at a time; {@code schedLock} serializes
 * schedule/cancel. Every reply is classified into a {@link FetchOutcome} and folded into the
 * immutable {@link PollState} on the sequential {@code market()} lane. Consecutive failures retry
 * after {@code failureRetryMs} and escalate to a player-visible error once
 * {@code failureErrorThreshold} is reached; identical snapshots warn at
 * {@code staleWarningThreshold}.
 */
@NullMarked
@BazaarUtilsModule(priority = Priority.LOW)
public final class BazaarApiFetcher implements OnClientStarted, OnClientStopping {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(BazaarApiFetcher.class);

    private static final Duration THROTTLE_INTERVAL = Duration.ofSeconds(30);

    public static final DebugDumpTopic TOPIC = DebugDumpTopic.of("data/api", "API & Market Poller");
    private static final ErrorSource.Scope ERRORS = ErrorSource.scope("data/book/remote/fetcher", TOPIC);

    // ── Session State (static for live debug dump & global queries) ───────────

    /** Only written from the sequential {@code market()} lane, so read-modify-write needs no CAS. */
    private static volatile PollState state = PollState.INITIAL;
    /** Wall-clock deadline of the scheduled fetch, or {@code -1} if none; written under {@code schedLock}. */
    private static volatile long nextPollAtMs = -1L;

    // ── Instance Runtime State ────────────────────────────────────────────────

    private final Object schedLock = new Object();
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean stopping = new AtomicBoolean(false);
    private final ApiSnapshotDataSource dataSource;
    private volatile @Nullable ScheduledFuture<?> scheduledTask;

    public BazaarApiFetcher(ApiSnapshotDataSource dataSource) {
        this.dataSource = dataSource;
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    @Override
    public void onClientStarted(Minecraft client) {
        init();
    }

    @Override
    public void onClientStopping(Minecraft client) {
        stopping.set(true);

        synchronized (schedLock) {
            cancelScheduledTask();
            nextPollAtMs = -1L;
        }

        if (started.compareAndSet(true, false)) {
            APIUtil.API.shutdown();
        }
    }

    public void init() {
        stopping.set(false);
        started.set(true);
        scheduleFetch(0L);

        BazaarApiFetcherSettings.Settings settings = BazaarApiFetcherSettings.current();
        LOG.info("Initialized — base interval {}ms, post-offset {}ms", settings.baseIntervalMs(), settings.postOffsetMs());
    }

    // ── Public Telemetry ──────────────────────────────────────────────────────

    /** Timestamp of the newest snapshot received this session, or {@code -1} if none. */
    public static long getLastSnapshotTs() {
        return state.lastSnapshotTs();
    }

    /** Milliseconds until the next scheduled fetch, {@code 0} if one is due or in flight, {@code -1} if unscheduled. */
    public static long getNextPollDelayMs() {
        long deadline = nextPollAtMs;
        return deadline <= 0L ? -1L : Math.max(0L, deadline - System.currentTimeMillis());
    }

    // ── Poll Loop ─────────────────────────────────────────────────────────────

    private void scheduleFetch(long delayMs) {
        if (stopping.get()) return;

        long boundedDelayMs = Math.max(0L, delayMs);

        synchronized (schedLock) {
            if (stopping.get()) return;

            cancelScheduledTask();
            nextPollAtMs = System.currentTimeMillis() + boundedDelayMs;
            scheduledTask = BazaarUtilsWorkerExecutor.shared().schedule(this::pollSafely, boundedDelayMs, TimeUnit.MILLISECONDS);
        }
    }

    private void cancelScheduledTask() {
        ScheduledFuture<?> task = scheduledTask;
        if (task != null && !task.isDone()) {
            task.cancel(false);
        }
    }

    private void pollSafely() {
        if (stopping.get()) return;

        try {
            poll();
        } catch (Throwable throwable) {
            if (stopping.get()) return;

            PlayerChat.error(
                    LOG,
                    ERRORS.of("fetch_unexpected"),
                    "Unexpected error in Bazaar API fetch loop — retrying",
                    throwable,
                    ErrorReport.create());
            scheduleFetch(BazaarApiFetcherSettings.current().failureRetryMs());
        }
    }

    private void poll() {
        BazaarApiFetcherSettings.Settings settings = BazaarApiFetcherSettings.current();
        if (settings.pollingPaused()) {
            LOG.debug("API polling paused via dev override — rescheduling in {}ms", settings.baseIntervalMs());
            scheduleFetch(settings.baseIntervalMs());

            return;
        }

        APIUtil.API.getSkyBlockBazaar()
                .orTimeout(settings.requestTimeoutMs(), TimeUnit.MILLISECONDS)
                .whenCompleteAsync(this::onReply, BazaarUtilsWorkerExecutor.market());
    }

    /** Runs on the {@code market()} lane. */
    private void onReply(@Nullable SkyBlockBazaarReply reply, @Nullable Throwable throwable) {
        if (stopping.get()) return;

        BazaarApiFetcherSettings.Settings settings = BazaarApiFetcherSettings.current();
        try {
            switch (FetchOutcome.of(reply, throwable)) {
                case FetchOutcome.Success success -> onSnapshot(success, settings);
                case FetchOutcome.Failure failure -> onFailure(failure, settings);
            }
        } catch (Throwable completionError) {
            onFailure(new FetchOutcome.Failure(FetchOutcome.Kind.TRANSIENT, "Unexpected error in fetch completion", completionError), settings);
        }
    }

    private void onSnapshot(FetchOutcome.Success success, BazaarApiFetcherSettings.Settings settings) {
        ApiSnapshotEvent event = success.event();
        long snapshotTs = event.getTimestamp();

        PollState previous = state;
        PollState next = previous.onSnapshot(snapshotTs, success.convertNanos());
        state = next;

        switch (previous.classify(snapshotTs)) {
            case NEW -> {
                dataSource.ingest(event);
                if (previous.hasSnapshot()) {
                    LOG.debug("API snapshot received — ts={} (Δ{}ms)", TimeUtil.localTime(snapshotTs), snapshotTs - previous.lastSnapshotTs());
                } else {
                    LOG.info("First API snapshot received — ts={}", TimeUtil.localTime(snapshotTs));
                }
            }
            case UNCHANGED -> {
                LOG.debug("Snapshot unchanged — ts={} x{}", TimeUtil.localTime(snapshotTs), next.identicalStreak());

                if (next.identicalStreak() >= settings.staleWarningThreshold()) {
                    LOG.warnThrottled("stale-snapshot", THROTTLE_INTERVAL,
                            "API stale snapshot x{} — ts={} — server may be lagging or baseIntervalMs too short",
                            next.identicalStreak(), TimeUtil.localTime(snapshotTs));
                }
            }
            case OUT_OF_ORDER -> LOG.warnThrottled("out-of-order", THROTTLE_INTERVAL,
                    "Ignoring out-of-order API snapshot — ts={} < last={}",
                    TimeUtil.localTime(snapshotTs), TimeUtil.localTime(previous.lastSnapshotTs()));
        }

        long nowMs = System.currentTimeMillis();
        long delayMs = PollCadence.delayAfterSnapshot(next.lastSnapshotTs(), nowMs, next.identicalStreak(), settings);

        LOG.trace("Next fetch in {}ms — expected={} now={}",
                delayMs, TimeUtil.localTime(next.lastSnapshotTs() + settings.refreshDelayMs()), TimeUtil.localTime(nowMs));

        scheduleFetch(delayMs);
    }

    private void onFailure(FetchOutcome.Failure failure, BazaarApiFetcherSettings.Settings settings) {
        if (stopping.get()) return;

        PollState previous = state;
        PollState next = previous.onFailure(failure, System.currentTimeMillis(), settings.failureErrorThreshold());
        state = next;

        if (next.failureEscalated() && !previous.failureEscalated()) {
            PlayerChat.error(
                    LOG,
                    ERRORS.of("fetch"),
                    "API fetch has failed " + next.consecutiveFailures() + " times in a row — price data is stale",
                    failure.cause(),
                    ErrorReport.create());
        } else {
            LOG.warnThrottled(
                    next.failureEscalated() ? "fetch-failure-ongoing" : "fetch-failure",
                    THROTTLE_INTERVAL,
                    "Fetch failure: {} — retry in {}ms (consecutive={})",
                    failure.reason(), settings.failureRetryMs(), next.consecutiveFailures(), failure.cause());
        }

        scheduleFetch(settings.failureRetryMs());
    }

    // ── Debug Dump ────────────────────────────────────────────────────────────

    @DebugDump
    public static final DebugDumpEntry DUMP = DebugDumpEntry.live(TOPIC, dump -> {
        BazaarApiFetcherSettings.Settings settings = BazaarApiFetcherSettings.current();
        PollState current = state;
        PollState.LastFailure failure = current.lastFailure();

        dump.field("Last Received Snapshot", formatTimestamp(current.lastSnapshotTs()))
                .field("Last Applied Snapshot", formatTimestamp(ApiSnapshotDataSource.getLastAppliedSnapshotTs()))
                .field("Last Convert / Splice", formatTiming(current.lastConvertNanos(), ApiSnapshotDataSource.getLastSpliceNanos()))
                .field("Coalesced Deliveries", ApiSnapshotDataSource.getCoalescedDeliveries())
                .field("Next Poll", formatNextPoll(settings.pollingPaused(), getNextPollDelayMs()))
                .field("Consecutive Failures", current.consecutiveFailures() + " / " + settings.failureErrorThreshold());
        if (failure != null) {
            dump.field("Last Failure", failure.reason() + " — " + TimeUtil.formatTimestampWithAge(failure.atMs()));
        }

        dump.field("Identical Snapshots", current.identicalStreak() + " / " + settings.staleWarningThreshold())
                .field("Settings", settings.describe())
                .field("Loaded Products", BazaarDataRegistry.productIds().size());
    });

    private static String formatTimestamp(long epochMs) {
        return epochMs <= 0L ? "none" : TimeUtil.formatTimestampWithAge(epochMs);
    }

    private static String formatTiming(long convertNanos, long spliceNanos) {
        if (convertNanos < 0L || spliceNanos < 0L) return "none";
        return String.format(Locale.US, "convert=%.2fms, splice=%.2fms", convertNanos / 1_000_000.0, spliceNanos / 1_000_000.0);
    }

    private static String formatNextPoll(boolean paused, long delayMs) {
        if (paused) {
            return delayMs > 0L ? String.format(Locale.US, "paused (next check in %.1fs)", delayMs / 1000.0) : "paused";
        }

        if (delayMs < 0L) return "unscheduled";
        if (delayMs == 0L) return "in-flight";

        return String.format(Locale.US, "in %.1fs", delayMs / 1000.0);
    }
}

// ── Poll State ────────────────────────────────────────────────────────────────

/**
 * Immutable per-session poller state. Each reply produces a new instance through
 * {@link #onSnapshot} or {@link #onFailure}, so readers always see a consistent set of counters.
 *
 * @param lastSnapshotTs    newest snapshot {@code lastUpdated} seen, or {@code -1}
 * @param lastConvertNanos  duration of the latest reply conversion, or {@code -1}
 * @param failureEscalated  whether the player-visible error was already shown for the current failure streak
 */
@NullMarked
record PollState(
        long lastSnapshotTs,
        long lastConvertNanos,
        int consecutiveFailures,
        int identicalStreak,
        PollState.@Nullable LastFailure lastFailure,
        boolean failureEscalated
) {
    static final PollState INITIAL = new PollState(-1L, -1L, 0, 0, null, false);

    record LastFailure(String reason, long atMs) {}

    enum SnapshotOrder { NEW, UNCHANGED, OUT_OF_ORDER }

    boolean hasSnapshot() {
        return lastSnapshotTs >= 0L;
    }

    SnapshotOrder classify(long snapshotTs) {
        if (snapshotTs > lastSnapshotTs) return SnapshotOrder.NEW;
        if (snapshotTs == lastSnapshotTs) return SnapshotOrder.UNCHANGED;

        return SnapshotOrder.OUT_OF_ORDER;
    }

    /** A valid reply ends any failure streak; only a newer snapshot advances the timestamp and clears the identical streak. */
    PollState onSnapshot(long snapshotTs, long convertNanos) {
        return switch (classify(snapshotTs)) {
            case NEW -> new PollState(snapshotTs, convertNanos, 0, 0, null, false);
            case UNCHANGED -> new PollState(lastSnapshotTs, convertNanos, 0, identicalStreak + 1, lastFailure, false);
            case OUT_OF_ORDER -> new PollState(lastSnapshotTs, convertNanos, 0, identicalStreak, lastFailure, false);
        };
    }

    /** Records {@code failure}; counted failures escalate once the streak reaches {@code escalationThreshold}. */
    PollState onFailure(FetchOutcome.Failure failure, long atMs, long escalationThreshold) {
        boolean counts = failure.kind().countsTowardEscalation();
        int failures = counts ? consecutiveFailures + 1 : consecutiveFailures;
        boolean escalated = failureEscalated || (counts && failures >= escalationThreshold);

        return new PollState(lastSnapshotTs, lastConvertNanos, failures, identicalStreak, new LastFailure(failure.reason(), atMs), escalated);
    }
}

// ── Fetch Outcome ─────────────────────────────────────────────────────────────

/** Classified result of one Bazaar API request. */
@NullMarked
sealed interface FetchOutcome {
    record Success(ApiSnapshotEvent event, long convertNanos) implements FetchOutcome {}

    record Failure(Kind kind, String reason, Throwable cause) implements FetchOutcome {}

    enum Kind {
        /** Request failed or returned an unsuccessful reply; counts toward the escalation threshold. */
        TRANSIENT,
        /** Reply arrived but has no usable {@code lastUpdated}; retried without counting toward escalation. */
        INVALID;

        boolean countsTowardEscalation() {
            return this == TRANSIENT;
        }
    }

    /** Validates and converts a completed request. Conversion errors propagate to the caller. */
    static FetchOutcome of(@Nullable SkyBlockBazaarReply reply, @Nullable Throwable throwable) {
        if (throwable != null) {
            Throwable cause = throwable instanceof CompletionException wrapper && wrapper.getCause() instanceof Throwable inner
                    ? inner
                    : throwable;
            return new Failure(Kind.TRANSIENT, cause.getClass().getSimpleName(), cause);
        }

        if (reply == null || !reply.isSuccess()) {
            return new Failure(Kind.TRANSIENT, "unsuccessful reply", new IllegalStateException("API reply was null or not successful"));
        }

        long convertStart = System.nanoTime();
        ApiSnapshotEvent event = BazaarApiConverter.convert(reply);
        long convertNanos = System.nanoTime() - convertStart;

        if (event.getTimestamp() <= 0L) {
            return new Failure(Kind.INVALID, "lastUpdated <= 0", new IllegalStateException("lastUpdated <= 0"));
        }

        return new Success(event, convertNanos);
    }
}

// ── Poll Cadence ──────────────────────────────────────────────────────────────

/** Pure scheduling policy deciding when to poll next. */
@NullMarked
final class PollCadence {
    /** Caps the stale backoff at {@code staleBackoffMs << 5} (32x) before the base-interval ceiling applies. */
    static final int MAX_STALE_BACKOFF_SHIFT = 5;

    private PollCadence() {}

    /**
     * Returns the delay before the next poll, given the newest known snapshot timestamp.
     *
     * <ul>
     *   <li><b>On schedule</b> ({@code now < snapshotTs + base + postOffset}): wait until Hypixel's
     *       expected refresh, clamped to {@code [staleBackoff, max(staleBackoff, base + postOffset)]}.</li>
     *   <li><b>Overdue</b>: the refresh is late, so back off exponentially from {@code staleBackoff}
     *       per identical reply, never exceeding {@code baseInterval}.</li>
     * </ul>
     */
    static long delayAfterSnapshot(long snapshotTs, long nowMs, int identicalStreak, BazaarApiFetcherSettings.Settings settings) {
        long expectedAtMs = snapshotTs + settings.refreshDelayMs();
        if (nowMs >= expectedAtMs) {
            int shift = Math.min(identicalStreak, MAX_STALE_BACKOFF_SHIFT);
            return Math.min(settings.staleBackoffMs() << shift, settings.baseIntervalMs());
        }

        long maxDelayMs = Math.max(settings.staleBackoffMs(), settings.refreshDelayMs());

        return Math.clamp(expectedAtMs - nowMs, settings.staleBackoffMs(), maxDelayMs);
    }
}
