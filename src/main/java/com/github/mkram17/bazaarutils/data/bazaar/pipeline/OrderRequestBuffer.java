package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import org.jetbrains.annotations.NotNull;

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
        static <R extends OrderRequest<?>> @NotNull Lookup<R> none() {
            return (Lookup<R>) None.INSTANCE;
        }
    }

    public record Tombstone(
            @NotNull OrderRequest<?> request,
            @NotNull BazaarDataOrigin.UserPositionEvent by,
            @NotNull Class<?> source,
            long reconciledAtMs
    ) {}

    private record PendingEntry(@NotNull OrderRequest<?> request, long submittedAt) {}

    private final LongSupplier clock;
    private final Map<ProfileKey, Deque<PendingEntry>> pending = new HashMap<>();
    private final Map<ProfileKey, Deque<Tombstone>> reconciled = new HashMap<>();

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

    /** Returns an immutable snapshot of live reconciled tombstones for {@code key} in FIFO order. */
    public synchronized @NotNull List<Tombstone> tombstones(@NotNull ProfileKey key) {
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
    public synchronized <R extends OrderRequest<?>> @NotNull Lookup<R> resolve(
            @NotNull ProfileKey key,
            @NotNull Class<R> type,
            @NotNull Predicate<R> match,
            @NotNull BazaarDataOrigin.UserPositionEvent caller,
            @NotNull Class<?> callerSource) {
        prune(clock.getAsLong());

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
        Deque<Tombstone> recDeque = null;

        var it = pendDeque.iterator();
        while (it.hasNext()) {
            var candidate = it.next();
            if (!targets.contains(candidate.request().id())) continue;

            it.remove();
            if (recDeque == null) {
                recDeque = reconciled.computeIfAbsent(key, ignored -> new ArrayDeque<>());
            }
            recDeque.addLast(new Tombstone(candidate.request(), by, source, now));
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
            @NotNull ProfileKey key,
            @NotNull Collection<? extends OrderRequest<?>> requests,
            @NotNull BazaarDataOrigin.UserPositionEvent by,
            @NotNull Class<?> source) {
        if (requests.isEmpty()) return;

        long now = clock.getAsLong();
        prune(now);

        var recDeque = reconciled.computeIfAbsent(key, ignored -> new ArrayDeque<>());

        for (var request : requests) {
            recDeque.addLast(new Tombstone(request, by, source, now));
        }

        while (recDeque.size() > MAX_ENTRIES) {
            recDeque.pollFirst();
        }
    }

    /**
     * Removes a specific pending request by {@code requestId} without recording a reconciled
     * tombstone — used when an orphaned pending request's target and fallback are both absent.
     */
    public synchronized @NotNull Optional<OrderRequest<?>> discard(
            @NotNull ProfileKey key,
            @NotNull UUID requestId) {
        prune(clock.getAsLong());

        var pendDeque = pending.get(key);
        if (pendDeque == null) return Optional.empty();

        var it = pendDeque.iterator();
        while (it.hasNext()) {
            var candidate = it.next();
            if (candidate.request().id().equals(requestId)) {
                it.remove();
                if (pendDeque.isEmpty()) pending.remove(key);
                return Optional.of(candidate.request());
            }
        }

        return Optional.empty();
    }

    /** Removes and returns the newest live pending request for {@code key}, if any. */
    public synchronized @NotNull Optional<OrderRequest<?>> abort(@NotNull ProfileKey key) {
        return abortFirst(key, ignored -> true);
    }

    /** Removes and returns the newest live pending request of {@code type} for {@code key}, if any. */
    public synchronized <R extends OrderRequest<?>> @NotNull Optional<R> abort(
            @NotNull ProfileKey key,
            @NotNull Class<R> type) {
        return abortFirst(key, type::isInstance).map(type::cast);
    }

    /** Removes and returns the newest live pending request matching {@code match} for {@code key}, if any. */
    public synchronized @NotNull Optional<OrderRequest<?>> abort(
            @NotNull ProfileKey key,
            @NotNull Predicate<OrderRequest<?>> match) {
        return abortFirst(key, match);
    }

    private @NotNull Optional<OrderRequest<?>> abortFirst(
            @NotNull ProfileKey key,
            @NotNull Predicate<OrderRequest<?>> match) {
        prune(clock.getAsLong());

        var pendDeque = pending.get(key);
        if (pendDeque == null || pendDeque.isEmpty()) return Optional.empty();

        // Prefer entries that already expect rejection so an in-flight chat error consumes
        // a doomed click rather than a valid retry submitted right after it.
        Optional<OrderRequest<?>> rejected = removeNewestMatching(key, pendDeque, req -> req.expectsRejection() && match.test(req));
        if (rejected.isPresent()) return rejected;

        return removeNewestMatching(key, pendDeque, match);
    }

    private @NotNull Optional<OrderRequest<?>> removeNewestMatching(
            @NotNull ProfileKey key,
            @NotNull Deque<PendingEntry> pendDeque,
            @NotNull Predicate<OrderRequest<?>> match) {
        var it = pendDeque.descendingIterator();
        while (it.hasNext()) {
            var entry = it.next();
            if (match.test(entry.request())) {
                it.remove();
                if (pendDeque.isEmpty()) pending.remove(key);
                return Optional.of(entry.request());
            }
        }

        return Optional.empty();
    }

    /** Clears all pending and reconciled entries across all profiles. */
    public synchronized void clear() {
        pending.clear();
        reconciled.clear();
    }

    private void prune(long now) {
        var pendIt = pending.entrySet().iterator();
        while (pendIt.hasNext()) {
            var deque = pendIt.next().getValue();
            deque.removeIf(entry -> now - entry.submittedAt() > PENDING_TTL_MS);
            if (deque.isEmpty()) pendIt.remove();
        }

        var recIt = reconciled.entrySet().iterator();
        while (recIt.hasNext()) {
            var deque = recIt.next().getValue();
            deque.removeIf(entry -> now - entry.reconciledAtMs() > RECONCILED_TTL_MS);
            if (deque.isEmpty()) recIt.remove();
        }
    }
}
