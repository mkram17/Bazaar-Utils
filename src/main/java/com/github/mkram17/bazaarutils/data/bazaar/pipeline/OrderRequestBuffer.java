package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.utils.BoundedHistory;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.debug.DebugBuilder;
import com.github.mkram17.bazaarutils.utils.debug.Debuggable;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * Thread-safe, profile-scoped, bounded FIFO outbox tracking post-wire in-flight
 * {@link OrderRequest}s and source-keyed, single-consumption reconciled tombstones.
 *
 * <p>Bridges Hypixel's ID-less, unordered confirmation sources: when one data source
 * reconciles a pending request, it transitions into a tombstone tagged with that winning
 * source class. When another source observes the same action, {@link #resolve} consumes
 * and retires the tombstone immediately (while never suppressing the winning source's own
 * rapid repeat observations) so {@link #RECONCILED_TTL_MS} acts strictly as a
 * garbage-collection ceiling.
 */
@NullMarked
public final class OrderRequestBuffer implements Debuggable {
    public static final long PENDING_TTL_MS = 6_000L;
    public static final long RECONCILED_TTL_MS = 3_000L;
    public static final int MAX_ENTRIES = 64;
    public static final int OUTCOME_HISTORY_CAPACITY = 20;

    private final LongSupplier clock;
    private final Map<ProfileKey, Deque<PendingEntry>> pending = new HashMap<>();
    private final Map<ProfileKey, Deque<Tombstone>> reconciled = new HashMap<>();
    private final BoundedHistory<Outcome> outcomes = new BoundedHistory<>(OUTCOME_HISTORY_CAPACITY);

    public OrderRequestBuffer(LongSupplier clock) {
        this.clock = clock;
    }

    public OrderRequestBuffer() {
        this(System::currentTimeMillis);
    }

    // ── Public API ────────────────────────────────────────────────────────────

    /**
     * Records a newly initiated request for {@code key} if no live pending entry already covers
     * the same ID or subject, evicting the oldest entry if full.
     *
     * @return {@code true} if the request was recorded, {@code false} if ignored as a duplicate
     */
    public synchronized boolean submit(ProfileKey key, OrderRequest<?> request) {
        long now = clock.getAsLong();
        prune(now);

        var deque = pending.computeIfAbsent(key, ignored -> new ArrayDeque<>());
        for (var entry : deque) {
            if (entry.request().id().equals(request.id()) || request.sameSubject(entry.request())) {
                return false;
            }
        }

        deque.addLast(new PendingEntry(request, now));

        while (deque.size() > MAX_ENTRIES) {
            var evicted = deque.pollFirst();
            if (evicted != null) {
                outcomes.record(new Outcome(
                        evicted.request(),
                        evicted.submittedAt(),
                        now,
                        new OutcomeKind.Discarded(Math.max(0L, now - evicted.submittedAt()))));
            }
        }

        return true;
    }

    /** Returns an immutable snapshot of live pending requests for {@code key} in FIFO order. */
    public synchronized List<OrderRequest<?>> pending(ProfileKey key) {
        prune(clock.getAsLong());

        var deque = pending.get(key);
        if (deque == null || deque.isEmpty()) return List.of();

        return deque.stream().<OrderRequest<?>>map(PendingEntry::request).toList();
    }

    /** Returns an immutable snapshot of live reconciled tombstones for {@code key} in FIFO order. */
    public synchronized List<Tombstone> tombstones(ProfileKey key) {
        prune(clock.getAsLong());

        var deque = reconciled.get(key);
        if (deque == null || deque.isEmpty()) return List.of();

        return List.copyOf(deque);
    }

    /**
     * Resolves an observation from {@code callerSource} against {@code key}'s buffer.
     *
     * <p>Checks reconciled tombstones produced by any other source first and consumes a
     * matching tombstone. Otherwise returns the oldest matching live pending request (FIFO),
     * or {@link Lookup.None} when none matches.
     */
    public synchronized <R extends OrderRequest<?>> Lookup<R> resolve(
            ProfileKey key,
            Class<R> type,
            Predicate<R> match,
            BazaarDataOrigin.UserPositionEvent caller,
            Class<?> callerSource
    ) {
        long now = clock.getAsLong();
        prune(now);

        var recDeque = reconciled.get(key);
        if (recDeque != null) {
            var it = recDeque.iterator();
            while (it.hasNext()) {
                var rec = it.next();
                if (rec.source().equals(callerSource)) continue;
                if (rec.request().expectsRejection()) continue;
                if (!type.isInstance(rec.request())) continue;

                R typed = type.cast(rec.request());
                if (match.test(typed)) {
                    it.remove();
                    if (recDeque.isEmpty()) reconciled.remove(key);

                    long siblingDeltaMs = Math.max(0L, now - rec.reconciledAtMs());
                    String siblingSource = caller.sourceLabel(callerSource);
                    outcomes.updateFirst(
                            outcome -> outcome.request().id().equals(typed.id())
                                    && outcome.kind() instanceof OutcomeKind.Reconciled reconciledOutcome
                                    && reconciledOutcome.siblingSource() == null,
                            outcome -> {
                                OutcomeKind.Reconciled current = (OutcomeKind.Reconciled) outcome.kind();
                                return new Outcome(
                                        outcome.request(),
                                        outcome.submittedAtMs(),
                                        outcome.finishedAtMs(),
                                        new OutcomeKind.Reconciled(
                                                current.winnerSource(),
                                                current.elapsedMs(),
                                                siblingSource,
                                                siblingDeltaMs));
                            });

                    return new Lookup.Reconciled<>(typed, rec.by(), rec.source());
                }
            }
        }

        var pendDeque = pending.get(key);
        if (pendDeque != null) {
            for (var entry : pendDeque) {
                if (entry.request().expectsRejection()) continue;
                if (!type.isInstance(entry.request())) continue;

                R typed = type.cast(entry.request());
                if (match.test(typed)) {
                    return new Lookup.Pending<>(typed);
                }
            }
        }

        return Lookup.none();
    }

    /** Moves the pending request with {@code requestId} for {@code key} into a reconciled tombstone. */
    public synchronized void reconcile(
            ProfileKey key,
            UUID requestId,
            BazaarDataOrigin.UserPositionEvent by,
            Class<?> source
    ) {
        reconcileAll(key, List.of(requestId), by, source);
    }

    /**
     * Moves every pending request whose ID is in {@code requestIds} for {@code key} into
     * reconciled tombstones under a single lock and prune pass.
     */
    public synchronized void reconcileAll(
            ProfileKey key,
            Collection<UUID> requestIds,
            BazaarDataOrigin.UserPositionEvent by,
            Class<?> source
    ) {
        if (requestIds.isEmpty()) return;

        long now = clock.getAsLong();
        prune(now);

        var pendDeque = pending.get(key);
        if (pendDeque == null) return;

        Set<UUID> targets = requestIds instanceof Set<UUID> set ? set : Set.copyOf(requestIds);
        Deque<Tombstone> recDeque = null;
        String winnerSource = by.sourceLabel(source);

        var it = pendDeque.iterator();
        while (it.hasNext()) {
            var candidate = it.next();
            if (!targets.contains(candidate.request().id())) continue;

            it.remove();
            if (recDeque == null) {
                recDeque = reconciled.computeIfAbsent(key, ignored -> new ArrayDeque<>());
            }
            recDeque.addLast(new Tombstone(candidate.request(), by, source, now));
            outcomes.record(new Outcome(
                    candidate.request(),
                    candidate.submittedAt(),
                    now,
                    new OutcomeKind.Reconciled(
                            winnerSource,
                            Math.max(0L, now - candidate.submittedAt()),
                            null,
                            null)));
        }

        if (pendDeque.isEmpty()) pending.remove(key);
        if (recDeque != null) {
            while (recDeque.size() > MAX_ENTRIES) {
                recDeque.pollFirst();
            }
        }
    }

    /**
     * Records synthetic reconciled tombstones for actions observed directly (e.g. screen-absence)
     * without a prior pending request, so a delayed sibling confirmation from another source
     * consumes the tombstone instead of falling back to double-match a sibling order.
     */
    public synchronized void recordReconciledAll(
            ProfileKey key,
            Collection<? extends OrderRequest<?>> requests,
            BazaarDataOrigin.UserPositionEvent by,
            Class<?> source
    ) {
        if (requests.isEmpty()) return;

        long now = clock.getAsLong();
        prune(now);

        var recDeque = reconciled.computeIfAbsent(key, ignored -> new ArrayDeque<>());
        String winnerSource = by.sourceLabel(source);

        for (var request : requests) {
            recDeque.addLast(new Tombstone(request, by, source, now));
            outcomes.record(new Outcome(
                    request,
                    now,
                    now,
                    new OutcomeKind.Reconciled(winnerSource, 0L, null, null)));
        }

        while (recDeque.size() > MAX_ENTRIES) {
            recDeque.pollFirst();
        }
    }

    /**
     * Removes a specific pending request by {@code requestId} without recording a reconciled
     * tombstone — used when an orphaned pending request's target and fallback are both absent.
     */
    public synchronized Optional<OrderRequest<?>> discard(
            ProfileKey key,
            UUID requestId
    ) {
        long now = clock.getAsLong();
        prune(now);

        var pendDeque = pending.get(key);
        if (pendDeque == null) return Optional.empty();

        var it = pendDeque.iterator();
        while (it.hasNext()) {
            var candidate = it.next();
            if (candidate.request().id().equals(requestId)) {
                it.remove();
                if (pendDeque.isEmpty()) pending.remove(key);
                outcomes.record(new Outcome(
                        candidate.request(),
                        candidate.submittedAt(),
                        now,
                        new OutcomeKind.Discarded(Math.max(0L, now - candidate.submittedAt()))));
                return Optional.of(candidate.request());
            }
        }

        return Optional.empty();
    }

    /** Removes and returns the newest live pending request for {@code key}, if any. */
    public synchronized Optional<OrderRequest<?>> abort(ProfileKey key) {
        return abort(key, (String) null);
    }

    /** Removes and returns the newest live pending request for {@code key}, recording {@code reason}. */
    public synchronized Optional<OrderRequest<?>> abort(ProfileKey key, @Nullable String reason) {
        return abortFirst(key, ignored -> true, reason);
    }

    /** Removes and returns the newest live pending request of {@code type} for {@code key}, if any. */
    public synchronized <R extends OrderRequest<?>> Optional<R> abort(
            ProfileKey key,
            Class<R> type
    ) {
        return abort(key, type, null);
    }

    /** Removes and returns the newest live pending request of {@code type} for {@code key}, recording {@code reason}. */
    public synchronized <R extends OrderRequest<?>> Optional<R> abort(
            ProfileKey key,
            Class<R> type,
            @Nullable String reason
    ) {
        return abortFirst(key, type::isInstance, reason).map(type::cast);
    }

    /** Removes and returns the newest live pending request matching {@code match} for {@code key}, recording {@code reason}. */
    public synchronized Optional<OrderRequest<?>> abort(
            ProfileKey key,
            Predicate<OrderRequest<?>> match,
            @Nullable String reason
    ) {
        return abortFirst(key, match, reason);
    }

    /** Prunes, counts, and clears all pending, reconciled, and outcome history entries across all profiles. */
    public synchronized ClearCounts clear() {
        prune(clock.getAsLong());
        int pendingCount = pending.values().stream().mapToInt(Deque::size).sum();
        int tombstoneCount = reconciled.values().stream().mapToInt(Deque::size).sum();

        pending.clear();
        reconciled.clear();
        outcomes.clear();

        return new ClearCounts(pendingCount, tombstoneCount);
    }

    // ── Debug ─────────────────────────────────────────────────────────────────

    /** Prunes expired entries and returns an immutable newest-first snapshot of recent request outcomes. */
    public synchronized List<Outcome> outcomes() {
        prune(clock.getAsLong());
        return outcomes.snapshot();
    }

    /** Atomically prunes and writes live pending, live tombstones, and recent outcomes to {@code dump}. */
    @Override
    public synchronized void writeDebug(DebugBuilder dump) {
        long now = clock.getAsLong();
        prune(now);

        List<LivePendingItem> livePending = new ArrayList<>();
        pending.forEach((profile, deque) -> {
            for (PendingEntry entry : deque) {
                livePending.add(new LivePendingItem(profile, entry, now));
            }
        });

        List<LiveTombstoneItem> liveTombstones = new ArrayList<>();
        reconciled.forEach((profile, deque) -> {
            for (Tombstone tombstone : deque) {
                liveTombstones.add(new LiveTombstoneItem(profile, tombstone, now));
            }
        });

        dump.section("Live Now", section -> {
            section.field("pending", livePending.size());
            section.field("tombstones", liveTombstones.size());
        });

        dump.listIfNonEmpty("Live Pending", livePending);
        dump.listIfNonEmpty("Live Tombstones", liveTombstones);
        dump.list("Recent Outcomes (newest -> oldest)", outcomes.snapshot());
    }

    // ── Internal Helpers ──────────────────────────────────────────────────────

    private Optional<OrderRequest<?>> abortFirst(
            ProfileKey key,
            Predicate<OrderRequest<?>> match,
            @Nullable String reason
    ) {
        long now = clock.getAsLong();
        prune(now);

        var pendDeque = pending.get(key);
        if (pendDeque == null || pendDeque.isEmpty()) return Optional.empty();

        // Prefer entries that already expect rejection so an in-flight chat error consumes
        // a doomed click rather than a valid retry submitted right after it.
        Optional<OrderRequest<?>> rejected = removeNewestMatching(
                key, pendDeque, req -> req.expectsRejection() && match.test(req), reason, now);
        if (rejected.isPresent()) return rejected;

        return removeNewestMatching(key, pendDeque, match, reason, now);
    }

    private Optional<OrderRequest<?>> removeNewestMatching(
            ProfileKey key,
            Deque<PendingEntry> pendDeque,
            Predicate<OrderRequest<?>> match,
            @Nullable String reason,
            long now
    ) {
        var it = pendDeque.descendingIterator();
        while (it.hasNext()) {
            var entry = it.next();
            if (match.test(entry.request())) {
                it.remove();
                if (pendDeque.isEmpty()) pending.remove(key);
                outcomes.record(new Outcome(
                        entry.request(),
                        entry.submittedAt(),
                        now,
                        new OutcomeKind.Aborted(reason, Math.max(0L, now - entry.submittedAt()))));
                return Optional.of(entry.request());
            }
        }

        return Optional.empty();
    }

    private void prune(long now) {
        var pendIt = pending.entrySet().iterator();
        while (pendIt.hasNext()) {
            var deque = pendIt.next().getValue();
            var entryIt = deque.iterator();
            while (entryIt.hasNext()) {
                var entry = entryIt.next();
                if (now - entry.submittedAt() > PENDING_TTL_MS) {
                    entryIt.remove();
                    outcomes.record(new Outcome(
                            entry.request(),
                            entry.submittedAt(),
                            entry.submittedAt() + PENDING_TTL_MS,
                            new OutcomeKind.Expired(PENDING_TTL_MS)));
                }
            }
            if (deque.isEmpty()) pendIt.remove();
        }

        var recIt = reconciled.entrySet().iterator();
        while (recIt.hasNext()) {
            var deque = recIt.next().getValue();
            deque.removeIf(entry -> now - entry.reconciledAtMs() > RECONCILED_TTL_MS);
            if (deque.isEmpty()) recIt.remove();
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────────

    /** Result of resolving an observed event against pending and reconciled requests. */
    public sealed interface Lookup<R extends OrderRequest<?>>
            permits Lookup.Pending, Lookup.Reconciled, Lookup.None {
        record Pending<R extends OrderRequest<?>>(R request) implements Lookup<R> {}

        record Reconciled<R extends OrderRequest<?>>(
                R request,
                BazaarDataOrigin.UserPositionEvent by,
                Class<?> source
        ) implements Lookup<R> {}

        record None<R extends OrderRequest<?>>() implements Lookup<R> {
            public static final None<?> INSTANCE = new None<>();
        }

        @SuppressWarnings("unchecked")
        static <R extends OrderRequest<?>> Lookup<R> none() {
            return (Lookup<R>) None.INSTANCE;
        }
    }

    public record Tombstone(
            OrderRequest<?> request,
            BazaarDataOrigin.UserPositionEvent by,
            Class<?> source,
            long reconciledAtMs
    ) {}

    public record Outcome(
            OrderRequest<?> request,
            long submittedAtMs,
            long finishedAtMs,
            OutcomeKind kind
    ) implements Debuggable.Item {
        @Override
        public Object debugHeader() {
            return "[%s] [%s] %s".formatted(
                    TimeUtil.formatTimestampWithAge(finishedAtMs),
                    request.shortId(),
                    request.describe());
        }

        @Override
        public void writeDebug(DebugBuilder item) {
            item.field("outcome", kind.label())
                    .field("submitted", "%s (%s)".formatted(TimeUtil.formatLocalTime(submittedAtMs), kind.timingSummary()))
                    .embed(kind);
        }
    }

    public sealed interface OutcomeKind extends Debuggable
            permits OutcomeKind.Reconciled, OutcomeKind.Aborted, OutcomeKind.Discarded, OutcomeKind.Expired {
        String label();

        String timingSummary();

        @Override
        default void writeDebug(DebugBuilder out) {
            switch (this) {
                case Reconciled reconciled -> {
                    out.field("winner", reconciled.winnerSource());
                    if (reconciled.siblingSource() != null && reconciled.siblingDeltaMs() != null) {
                        out.field("sibling", "%s (+%dms)".formatted(reconciled.siblingSource(), reconciled.siblingDeltaMs()));
                    }
                }
                case Aborted aborted -> {
                    if (aborted.reason() != null && !aborted.reason().isBlank()) {
                        out.field("reason", aborted.reason());
                    }
                }
                case Discarded _, Expired _ -> {}
            }
        }

        record Reconciled(
                String winnerSource,
                long elapsedMs,
                @Nullable String siblingSource,
                @Nullable Long siblingDeltaMs
        ) implements OutcomeKind {
            @Override
            public String label() {
                return "reconciled";
            }

            @Override
            public String timingSummary() {
                return "latency=" + elapsedMs + "ms";
            }
        }

        record Aborted(@Nullable String reason, long elapsedMs) implements OutcomeKind {
            @Override
            public String label() {
                return "aborted";
            }

            @Override
            public String timingSummary() {
                return "latency=" + elapsedMs + "ms";
            }
        }

        record Discarded(long elapsedMs) implements OutcomeKind {
            @Override
            public String label() {
                return "discarded";
            }

            @Override
            public String timingSummary() {
                return "latency=" + elapsedMs + "ms";
            }
        }

        record Expired(long ttlMs) implements OutcomeKind {
            @Override
            public String label() {
                return "expired";
            }

            @Override
            public String timingSummary() {
                return "ttl=" + ttlMs + "ms";
            }
        }
    }

    public record ClearCounts(int pending, int tombstones) {}

    private record PendingEntry(OrderRequest<?> request, long submittedAt) {}

    private record LivePendingItem(
            ProfileKey profile,
            PendingEntry entry,
            long nowMs
    ) implements Debuggable.Item {
        @Override
        public Object debugHeader() {
            return "[%s] %s".formatted(entry.request().shortId(), entry.request().describe());
        }

        @Override
        public void writeDebug(DebugBuilder item) {
            long ageMs = Math.max(0L, nowMs - entry.submittedAt());
            long remainingTtlMs = Math.max(0L, PENDING_TTL_MS - ageMs);
            item.field("profile", profile.profileName())
                    .field("submitted", "%s (age=%dms, ttlLeft=%dms)".formatted(
                            TimeUtil.formatLocalTime(entry.submittedAt()),
                            ageMs,
                            remainingTtlMs));
        }
    }

    private record LiveTombstoneItem(
            ProfileKey profile,
            Tombstone tombstone,
            long nowMs
    ) implements Debuggable.Item {
        @Override
        public Object debugHeader() {
            return "[%s] %s".formatted(tombstone.request().shortId(), tombstone.request().describe());
        }

        @Override
        public void writeDebug(DebugBuilder item) {
            long ageMs = Math.max(0L, nowMs - tombstone.reconciledAtMs());
            long remainingTtlMs = Math.max(0L, RECONCILED_TTL_MS - ageMs);
            item.field("profile", profile.profileName())
                    .field("winner", tombstone.by().sourceLabel(tombstone.source()))
                    .field("reconciled", "%s (age=%dms, ttlLeft=%dms)".formatted(
                            TimeUtil.formatLocalTime(tombstone.reconciledAtMs()),
                            ageMs,
                            remainingTtlMs));
        }
    }
}
