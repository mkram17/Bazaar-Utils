package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.utils.BoundedHistory;
import com.github.mkram17.bazaarutils.utils.Describable;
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
 * {@link OrderRequest}s and channel-aware, single-consumption reconciled tombstones.
 *
 * <p>Bridges Hypixel's ID-less, unordered chat confirmations and Orders-screen snapshots:
 * when one channel reconciles a pending request, it transitions into a tombstone keyed by
 * the winning source ({@link BazaarDataOrigin.OrdersScreen} vs chat). When the complementary
 * channel arrives, {@link #resolve} consumes and retires the tombstone immediately so
 * {@link #RECONCILED_TTL_MS} acts strictly as a garbage-collection ceiling rather than a
 * blanket mute window that could swallow rapid repeat orders.
 */
public final class OrderRequestBuffer {
    public static final long PENDING_TTL_MS = 3_000L;
    public static final long RECONCILED_TTL_MS = 3_000L;
    public static final int MAX_ENTRIES = 64;
    private static final int OUTCOME_HISTORY_CAPACITY = 20;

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
    ) implements Describable {
        @Override
        public @NotNull String describe() {
            return "%s — %s".formatted(request.describe(), kind.describe());
        }
    }

    public sealed interface OutcomeKind extends Describable
            permits OutcomeKind.Reconciled, OutcomeKind.Aborted, OutcomeKind.Discarded, OutcomeKind.Expired {

        record Reconciled(
                @NotNull String winnerSource,
                long elapsedMs,
                @Nullable String siblingSource,
                @Nullable Long siblingDeltaMs
        ) implements OutcomeKind {
            @Override
            public @NotNull String describe() {
                if (siblingSource != null && siblingDeltaMs != null) {
                    return "reconciled by %s in %dms (sibling %s +%dms)".formatted(
                            winnerSource, elapsedMs, siblingSource, siblingDeltaMs);
                }
                return "reconciled by %s in %dms".formatted(winnerSource, elapsedMs);
            }
        }

        record Aborted(@Nullable String reason, long elapsedMs) implements OutcomeKind {
            @Override
            public @NotNull String describe() {
                return reason != null && !reason.isBlank()
                        ? "aborted in %dms (%s)".formatted(elapsedMs, reason)
                        : "aborted in %dms".formatted(elapsedMs);
            }
        }

        record Discarded(long elapsedMs) implements OutcomeKind {
            @Override
            public @NotNull String describe() {
                return "discarded in %dms".formatted(elapsedMs);
            }
        }

        record Expired(long ttlMs) implements OutcomeKind {
            @Override
            public @NotNull String describe() {
                return "expired after %dms".formatted(ttlMs);
            }
        }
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
            deque.pollFirst();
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
     * Resolves an observation from {@code caller} against {@code key}'s buffer.
     *
     * <p>Checks reconciled tombstones from the sibling source ({@link BazaarDataOrigin.OrdersScreen}
     * vs non-screen) first and consumes a matching tombstone. Otherwise returns the oldest
     * matching live pending request (FIFO), or {@link Lookup.None} when none matches.
     */
    public synchronized <R extends OrderRequest<?>> @NotNull Lookup<R> resolve(
            @NotNull ProfileKey key,
            @NotNull Class<R> type,
            @NotNull Predicate<R> match,
            @NotNull BazaarDataOrigin.UserPositionEvent caller,
            @NotNull Class<?> callerSource) {
        long now = clock.getAsLong();
        prune(now);

        boolean callerIsScreen = caller instanceof BazaarDataOrigin.OrdersScreen;
        var recDeque = reconciled.get(key);

        if (recDeque != null) {
            var it = recDeque.iterator();
            while (it.hasNext()) {
                var rec = it.next();
                boolean recIsScreen = rec.by() instanceof BazaarDataOrigin.OrdersScreen;
                if (recIsScreen == callerIsScreen) continue;
                if (!type.isInstance(rec.request())) continue;

                R typed = type.cast(rec.request());
                if (match.test(typed)) {
                    it.remove();
                    if (recDeque.isEmpty()) reconciled.remove(key);

                    long siblingDeltaMs = Math.max(0L, now - rec.reconciledAt());
                    String siblingSource = sourceLabel(callerSource, caller);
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
        String winnerSource = sourceLabel(source, by);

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
        long now = clock.getAsLong();
        prune(now);

        var pendDeque = pending.get(key);
        if (pendDeque == null || pendDeque.isEmpty()) return Optional.empty();

        var removed = pendDeque.pollLast();
        if (pendDeque.isEmpty()) pending.remove(key);

        outcomes.record(new RequestOutcome(
                removed.request(),
                removed.submittedAt(),
                now,
                new OutcomeKind.Aborted(reason, Math.max(0L, now - removed.submittedAt()))));

        return Optional.of(removed.request());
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
        long now = clock.getAsLong();
        prune(now);

        var pendDeque = pending.get(key);
        if (pendDeque == null || pendDeque.isEmpty()) return Optional.empty();

        var it = pendDeque.descendingIterator();
        while (it.hasNext()) {
            var entry = it.next();
            if (type.isInstance(entry.request())) {
                it.remove();
                if (pendDeque.isEmpty()) pending.remove(key);
                outcomes.record(new RequestOutcome(
                        entry.request(),
                        entry.submittedAt(),
                        now,
                        new OutcomeKind.Aborted(reason, Math.max(0L, now - entry.submittedAt()))));
                return Optional.of(type.cast(entry.request()));
            }
        }

        return Optional.empty();
    }

    public record DebugSnapshot(
            @NotNull List<String> livePending,
            @NotNull List<String> liveTombstones,
            @NotNull List<RequestOutcome> recentOutcomes
    ) {}

    public record ClearCounts(int pending, int tombstones) {}

    /** Returns an immutable newest-to-oldest snapshot of recent request outcomes after pruning. */
    public synchronized @NotNull List<RequestOutcome> recentOutcomes() {
        prune(clock.getAsLong());
        return outcomes.snapshot();
    }

    /** Atomically prunes and captures live pending, live tombstones, and recent outcomes. */
    public synchronized @NotNull DebugSnapshot captureDebugSnapshot() {
        long now = clock.getAsLong();
        prune(now);

        List<String> livePending = pending.values().stream()
                .flatMap(Deque::stream)
                .map(entry -> "[%s] %s (%dms)".formatted(
                        entry.request().id().toString().substring(0, 8),
                        entry.request().describe(),
                        Math.max(0L, now - entry.submittedAt())))
                .toList();
        List<String> liveTombstones = reconciled.values().stream()
                .flatMap(Deque::stream)
                .map(entry -> "[%s] %s — by %s (%dms)".formatted(
                        entry.request().id().toString().substring(0, 8),
                        entry.request().describe(),
                        sourceLabel(entry.source(), entry.by()),
                        Math.max(0L, now - entry.reconciledAt())))
                .toList();

        return new DebugSnapshot(livePending, liveTombstones, outcomes.snapshot());
    }

    /** Returns the total number of live pending requests across all profiles after pruning. */
    public synchronized int pendingCount() {
        prune(clock.getAsLong());
        return pending.values().stream().mapToInt(Deque::size).sum();
    }

    /** Returns the total number of live reconciled tombstones across all profiles after pruning. */
    public synchronized int tombstoneCount() {
        prune(clock.getAsLong());
        return reconciled.values().stream().mapToInt(Deque::size).sum();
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
                            now,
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

    private static String sourceLabel(@NotNull Class<?> source, @NotNull BazaarDataOrigin.UserPositionEvent event) {
        return event instanceof BazaarDataOrigin.OrdersScreen screen
                ? source.getSimpleName() + "(" + screen.screenId() + ")"
                : source.getSimpleName();
    }
}