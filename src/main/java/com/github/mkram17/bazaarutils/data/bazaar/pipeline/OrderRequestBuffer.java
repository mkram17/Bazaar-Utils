package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.utils.BoundedHistory;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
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
public final class OrderRequestBuffer {
    public static final long PENDING_TTL_MS = 6_000L;
    public static final long RECONCILED_TTL_MS = 3_000L;
    public static final int MAX_ENTRIES = 64;
    public static final int OUTCOME_HISTORY_CAPACITY = 20;

    /** Result of resolving an observed event against pending and reconciled requests. */
    public sealed interface Lookup<R extends OrderRequest<?>>
            permits Lookup.Pending, Lookup.Reconciled, Lookup.None {
        record Pending<R extends OrderRequest<?>>(@NotNull R request) implements Lookup<R> {}

        record Reconciled<R extends OrderRequest<?>>(
                @NotNull R request,
                @NotNull BazaarDataOrigin.UserPositionEvent by,
                @NotNull Class<?> source
        ) implements Lookup<R> {}

        record None<R extends OrderRequest<?>>() implements Lookup<R> {
            @SuppressWarnings("rawtypes")
            public static final None INSTANCE = new None<>();
        }

        @SuppressWarnings("unchecked")
        static <R extends OrderRequest<?>> Lookup<R> none() {
            return (Lookup<R>) None.INSTANCE;
        }
    }

    public record RequestOutcome(
            @NotNull OrderRequest<?> request,
            long submittedAtMs,
            long finishedAtMs,
            @NotNull OutcomeKind kind
    ) {}

    public sealed interface OutcomeKind
            permits OutcomeKind.Reconciled, OutcomeKind.Aborted, OutcomeKind.Discarded, OutcomeKind.Expired {

        record Reconciled(
                @NotNull String winnerSource,
                long elapsedMs,
                @Nullable String siblingSource,
                @Nullable Long siblingDeltaMs
        ) implements OutcomeKind {}

        record Aborted(@Nullable String reason, long elapsedMs) implements OutcomeKind {}

        record Discarded(long elapsedMs) implements OutcomeKind {}

        record Expired(long ttlMs) implements OutcomeKind {}
    }

    private record PendingEntry(OrderRequest<?> request, long submittedAt) {}

    private record ReconciledEntry(
            OrderRequest<?> request,
            BazaarDataOrigin.UserPositionEvent by,
            Class<?> source,
            long reconciledAt
    ) {}

    private final LongSupplier clock;
    private final Map<ProfileKey, Deque<PendingEntry>> pending = new HashMap<>();
    private final Map<ProfileKey, Deque<ReconciledEntry>> reconciled = new HashMap<>();
    private final BoundedHistory<RequestOutcome> outcomes = new BoundedHistory<>(OUTCOME_HISTORY_CAPACITY);

    public OrderRequestBuffer(@NotNull LongSupplier clock) {
        this.clock = clock;
    }

    public OrderRequestBuffer() {
        this(System::currentTimeMillis);
    }

    /**
     * Records a newly initiated request for {@code key} if no live pending entry already covers
     * the same ID or subject, evicting the oldest entry if full.
     *
     * @return {@code true} if the request was recorded, {@code false} if ignored as a duplicate
     */
    public synchronized boolean submit(@NotNull ProfileKey key, @NotNull OrderRequest<?> request) {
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
                outcomes.record(new RequestOutcome(
                        evicted.request(),
                        evicted.submittedAt(),
                        now,
                        new OutcomeKind.Discarded(Math.max(0L, now - evicted.submittedAt()))));
            }
        }

        return true;
    }

    /** Returns an immutable snapshot of live pending requests for {@code key} in FIFO order. */
    public synchronized @NotNull List<OrderRequest<?>> pending(@NotNull ProfileKey key) {
        prune(clock.getAsLong());

        var deque = pending.get(key);
        if (deque == null || deque.isEmpty()) return List.of();

        return deque.stream().<OrderRequest<?>>map(PendingEntry::request).toList();
    }

    /**
     * Resolves an observation from {@code callerSource} against {@code key}'s buffer.
     *
     * <p>Checks reconciled tombstones produced by any other source first and consumes a
     * matching tombstone. Otherwise returns the oldest matching live pending request (FIFO),
     * or {@link Lookup.None} when none matches.
     */
    public synchronized <R extends OrderRequest<?>> @NotNull Lookup<R> resolve(
            @NotNull ProfileKey key,
            @NotNull Class<R> type,
            @NotNull Predicate<R> match,
            @NotNull BazaarDataOrigin.UserPositionEvent caller,
            @NotNull Class<?> callerSource) {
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

                    long siblingDeltaMs = Math.max(0L, now - rec.reconciledAt());
                    String siblingSource = caller.sourceLabel(callerSource);
                    outcomes.updateFirst(
                            outcome -> outcome.request().id().equals(typed.id())
                                    && outcome.kind() instanceof OutcomeKind.Reconciled reconciledOutcome
                                    && reconciledOutcome.siblingSource() == null,
                            outcome -> {
                                OutcomeKind.Reconciled current = (OutcomeKind.Reconciled) outcome.kind();
                                return new RequestOutcome(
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
            @NotNull ProfileKey key,
            @NotNull UUID requestId,
            @NotNull BazaarDataOrigin.UserPositionEvent by,
            @NotNull Class<?> source) {
        reconcileAll(key, List.of(requestId), by, source);
    }

    /**
     * Moves every pending request whose ID is in {@code requestIds} for {@code key} into
     * reconciled tombstones under a single lock and prune pass.
     */
    public synchronized void reconcileAll(
            @NotNull ProfileKey key,
            @NotNull Collection<UUID> requestIds,
            @NotNull BazaarDataOrigin.UserPositionEvent by,
            @NotNull Class<?> source) {
        if (requestIds.isEmpty()) return;

        long now = clock.getAsLong();
        prune(now);

        var pendDeque = pending.get(key);
        if (pendDeque == null) return;

        Set<UUID> targets = requestIds instanceof Set<UUID> set ? set : Set.copyOf(requestIds);
        Deque<ReconciledEntry> recDeque = null;
        String winnerSource = by.sourceLabel(source);

        var it = pendDeque.iterator();
        while (it.hasNext()) {
            var candidate = it.next();
            if (!targets.contains(candidate.request().id())) continue;

            it.remove();
            if (recDeque == null) {
                recDeque = reconciled.computeIfAbsent(key, ignored -> new ArrayDeque<>());
            }
            recDeque.addLast(new ReconciledEntry(candidate.request(), by, source, now));
            outcomes.record(new RequestOutcome(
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
     * Removes a specific pending request by {@code requestId} without recording a reconciled
     * tombstone — used when an orphaned pending request's target and fallback are both absent.
     */
    public synchronized @NotNull Optional<OrderRequest<?>> discard(
            @NotNull ProfileKey key,
            @NotNull UUID requestId) {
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
                outcomes.record(new RequestOutcome(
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
    public synchronized @NotNull Optional<OrderRequest<?>> abort(@NotNull ProfileKey key) {
        return abort(key, (String) null);
    }

    /** Removes and returns the newest live pending request for {@code key}, recording {@code reason}. */
    public synchronized @NotNull Optional<OrderRequest<?>> abort(@NotNull ProfileKey key, @Nullable String reason) {
        return abortFirst(key, ignored -> true, reason);
    }

    /** Removes and returns the newest live pending request of {@code type} for {@code key}, if any. */
    public synchronized <R extends OrderRequest<?>> @NotNull Optional<R> abort(
            @NotNull ProfileKey key,
            @NotNull Class<R> type) {
        return abort(key, type, null);
    }

    /** Removes and returns the newest live pending request of {@code type} for {@code key}, recording {@code reason}. */
    public synchronized <R extends OrderRequest<?>> @NotNull Optional<R> abort(
            @NotNull ProfileKey key,
            @NotNull Class<R> type,
            @Nullable String reason) {
        return abortFirst(key, type::isInstance, reason).map(type::cast);
    }

    /** Removes and returns the newest live pending request matching {@code match} for {@code key}, recording {@code reason}. */
    public synchronized @NotNull Optional<OrderRequest<?>> abort(
            @NotNull ProfileKey key,
            @NotNull Predicate<OrderRequest<?>> match,
            @Nullable String reason) {
        return abortFirst(key, match, reason);
    }

    private Optional<OrderRequest<?>> abortFirst(
            @NotNull ProfileKey key,
            @NotNull Predicate<OrderRequest<?>> match,
            @Nullable String reason) {
        long now = clock.getAsLong();
        prune(now);

        var pendDeque = pending.get(key);
        if (pendDeque == null || pendDeque.isEmpty()) return Optional.empty();

        // Prefer entries that already expect rejection so an in-flight chat error consumes
        // a doomed click rather than a valid retry submitted right after it.
        Optional<OrderRequest<?>> rejected = removeNewestMatching(key, pendDeque, req -> req.expectsRejection() && match.test(req), reason, now);
        if (rejected.isPresent()) return rejected;

        return removeNewestMatching(key, pendDeque, match, reason, now);
    }

    private Optional<OrderRequest<?>> removeNewestMatching(
            @NotNull ProfileKey key,
            @NotNull Deque<PendingEntry> pendDeque,
            @NotNull Predicate<OrderRequest<?>> match,
            @Nullable String reason,
            long now) {
        var it = pendDeque.descendingIterator();
        while (it.hasNext()) {
            var entry = it.next();
            if (match.test(entry.request())) {
                it.remove();
                if (pendDeque.isEmpty()) pending.remove(key);
                outcomes.record(new RequestOutcome(
                        entry.request(),
                        entry.submittedAt(),
                        now,
                        new OutcomeKind.Aborted(reason, Math.max(0L, now - entry.submittedAt()))));
                return Optional.of(entry.request());
            }
        }

        return Optional.empty();
    }

    public record PendingRequestSnapshot(
            @NotNull ProfileKey profile,
            @NotNull OrderRequest<?> request,
            long submittedAtMs,
            long ageMs,
            long remainingTtlMs
    ) {}

    public record ReconciledTombstoneSnapshot(
            @NotNull ProfileKey profile,
            @NotNull OrderRequest<?> request,
            @NotNull String winnerSource,
            long reconciledAtMs,
            long ageMs,
            long remainingTtlMs
    ) {}

    public record DebugSnapshot(
            @NotNull List<PendingRequestSnapshot> livePending,
            @NotNull List<ReconciledTombstoneSnapshot> liveTombstones,
            @NotNull List<RequestOutcome> recentOutcomes
    ) {}

    public record ClearCounts(int pending, int tombstones) {}

    /** Atomically prunes and captures live pending, live tombstones, and recent outcomes. */
    public synchronized @NotNull DebugSnapshot captureDebugSnapshot() {
        long now = clock.getAsLong();
        prune(now);

        List<PendingRequestSnapshot> livePending = pending.entrySet().stream()
                .flatMap(profileEntry -> profileEntry.getValue().stream().map(pendingEntry -> {
                    long ageMs = Math.max(0L, now - pendingEntry.submittedAt());
                    long remainingTtlMs = Math.max(0L, PENDING_TTL_MS - ageMs);
                    return new PendingRequestSnapshot(
                            profileEntry.getKey(),
                            pendingEntry.request(),
                            pendingEntry.submittedAt(),
                            ageMs,
                            remainingTtlMs
                    );
                }))
                .toList();

        List<ReconciledTombstoneSnapshot> liveTombstones = reconciled.entrySet().stream()
                .flatMap(profileEntry -> profileEntry.getValue().stream().map(tombstoneEntry -> {
                    long ageMs = Math.max(0L, now - tombstoneEntry.reconciledAt());
                    long remainingTtlMs = Math.max(0L, RECONCILED_TTL_MS - ageMs);
                    return new ReconciledTombstoneSnapshot(
                            profileEntry.getKey(),
                            tombstoneEntry.request(),
                            tombstoneEntry.by().sourceLabel(tombstoneEntry.source()),
                            tombstoneEntry.reconciledAt(),
                            ageMs,
                            remainingTtlMs
                    );
                }))
                .toList();

        return new DebugSnapshot(livePending, liveTombstones, outcomes.snapshot());
    }

    /** Prunes, counts, and clears all pending, reconciled, and outcome history entries across all profiles. */
    public synchronized @NotNull ClearCounts clear() {
        prune(clock.getAsLong());
        int pendingCount = pending.values().stream().mapToInt(Deque::size).sum();
        int tombstoneCount = reconciled.values().stream().mapToInt(Deque::size).sum();

        pending.clear();
        reconciled.clear();
        outcomes.clear();

        return new ClearCounts(pendingCount, tombstoneCount);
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
                    outcomes.record(new RequestOutcome(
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
            deque.removeIf(entry -> now - entry.reconciledAt() > RECONCILED_TTL_MS);
            if (deque.isEmpty()) recIt.remove();
        }
    }
}