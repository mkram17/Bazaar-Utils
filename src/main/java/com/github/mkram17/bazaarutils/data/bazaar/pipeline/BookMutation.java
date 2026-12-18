package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataRegistry;
import com.github.mkram17.bazaarutils.data.bazaar.book.*;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Maps;
import com.google.common.collect.Sets;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Algebraic type encoding the complete vocabulary of book mutations a data source can
 * produce.
 *
 * <p>Sources compose mutations using the static factory methods and chain them with
 * {@link #then}. Most factories collapse a no-op case to {@link #none()} —
 * {@link Splice} deliberately does not, since even an empty read can have real
 * eviction consequences; see its own doc. The composed mutation is applied once,
 * atomically, before any storage write.
 */
public sealed interface BookMutation<O extends BazaarDataOrigin> permits
        BookMutation.None,
        BookMutation.Place,
        BookMutation.Decrement,
        BookMutation.Walk,
        BookMutation.Floor,
        BookMutation.Splice,
        BookMutation.Reconcile,
        BookMutation.Compound {

    /**
     * Applies this mutation to the book for {@code productId}.
     *
     * <p>All {@link BazaarDataRegistry} lookups are owned here — sources never
     * access the registry directly, for either kind of write this interface covers.
     *
     * @return {@link MutationOutcome} summarizing the result of this operation
     */
    @NotNull MutationOutcome apply(@NotNull String productId, @NotNull O origin);

    /** True no-op, for either kind of origin. */
    record None<O extends BazaarDataOrigin>() implements BookMutation<O> {
        static final None<?> INSTANCE = new None<>();

        @Override
        public @NotNull MutationOutcome apply(@NotNull String productId, @NotNull O origin) {
            var data = BazaarDataRegistry.get(productId);

            return data == null ? MutationOutcome.unregistered() : MutationOutcome.of(data);
        }
    }

    /**
     * Optimistic increment when a user places a new order.
     * Calls {@link BazaarDataRegistry#getOrCreate} — creates the product entry if absent.
     */
    record Place<O extends BazaarDataOrigin.UserPositionEvent>(PriceType type, double price, int amount) implements BookMutation<O> {
        @Override
        public @NotNull MutationOutcome apply(@NotNull String productId, @NotNull O origin) {
            var data = BazaarDataRegistry.getOrCreate(productId);
            boolean changed = data.updateOverlay(type, price, ProductData.OverlayOp.place(amount), origin) == ProductData.OverlayOutcome.CHANGED;

            return MutationOutcome.of(data).changed(changed);
        }
    }

    /**
     * Decrement when volume leaves the book at a single level.
     * Calls {@link BazaarDataRegistry#get} — silently no-ops if product is unknown.
     *
     * <p>{@code cause} governs whether this contributes to the outcome's
     * {@link AttributedFills}; {@code terminal} governs whether the level's order count
     * drops. The two are independent: a completing fill is both, a partial fill neither,
     * a cancel terminal only.
     */
    record Decrement<O extends BazaarDataOrigin.UserPositionEvent>(
            PriceType type, double price, int amount, boolean terminal, Cause cause) implements BookMutation<O> {
        /** Why volume left a level, and so whether its fill is already attributed to an order. */
        public sealed interface Cause {
            /** The volume traded, and the fill is attributed directly to {@code order}, the one this decrement was built from. */
            record Fill(UUID order) implements Cause {}

            /** The volume was pulled without trading — a cancel, an expiry, a price correction. */
            record Withdrawal() implements Cause {
                public static final Withdrawal INSTANCE = new Withdrawal();
            }
        }

        @Override
        public @NotNull MutationOutcome apply(@NotNull String productId, @NotNull O origin) {
            var data = BazaarDataRegistry.get(productId);
            if (data == null) return MutationOutcome.unregistered();

            boolean changed = data.updateOverlay(type, price, ProductData.OverlayOp.decrement(amount, terminal), origin) == ProductData.OverlayOutcome.CHANGED;
            var outcome = MutationOutcome.of(data).changed(changed);

            return (cause instanceof Cause.Fill(var order) && amount > 0)
                    ? outcome.attributing(AttributedFills.of(type, price, order, amount))
                    : outcome;
        }
    }

    /**
     * Walks price levels in book order (best price first) under {@code op}'s policy —
     * see {@link ProductData.WalkOp}. Covers instant-deal consumption, order-placement crossing,
     * and evict-ahead.
     */
    record Walk<O extends BazaarDataOrigin.UserPositionEvent>(PriceType type, ProductData.WalkOp op) implements BookMutation<O> {
        @Override
        public @NotNull MutationOutcome apply(@NotNull String productId, @NotNull O origin) {
            var data = BazaarDataRegistry.get(productId);
            if (data == null) return MutationOutcome.unregistered();

            var outcome = MutationOutcome.of(data).changed(data.walk(type, op, origin));

            return outcome.covering(type, op.evictionCoverage());
        }
    }

    /**
     * Floor-only affirmation: ensures confirmed active-order levels exist at or above
     * their known volume and order count, without ever evicting. Uses
     * {@link BazaarDataRegistry#getOrCreate} so opening the Orders screen before the first
     * API snapshot still seeds the player's own active-order floors.
     */
    record Floor<O extends BazaarDataOrigin.UserPositionEvent>(
            PriceType type,
            Map<Double, PriceLevel.Occupancy> floors
    ) implements BookMutation<O> {
        public Floor {
            floors = ImmutableMap.copyOf(floors);
        }

        @Override
        public @NotNull MutationOutcome apply(@NotNull String productId, @NotNull O origin) {
            var data = BazaarDataRegistry.getOrCreate(productId);
            var ops = Maps.transformValues(floors, ProductData.OverlayOp::floor);

            return MutationOutcome.of(data).changed(data.updateOverlay(type, ops, origin));
        }
    }

    /**
     * Splices a {@link BazaarDataOrigin.Snapshot} read into one side of a product's
     * book — the one variant that asserts absence, since that's a market read's whole
     * purpose.
     *
     * <p>Its factory never collapses an empty {@code levels} list to {@link #none()}:
     * {@link BazaarDataOrigin.Snapshot#isExhaustive} can be {@code true} at
     * {@code reportedCount == 0}, and an empty, exhaustive read still has real
     * eviction consequences that collapsing to a no-op would silently suppress.
     */
    record Splice<O extends BazaarDataOrigin.Snapshot>(
            PriceType type,
            List<PriceLevel<O>> levels,
            @Nullable ProductData.Summary summary
    ) implements BookMutation<O> {
        public Splice {
            levels = ImmutableList.copyOf(levels);
        }

        @Override
        public @NotNull MutationOutcome apply(@NotNull String productId, @NotNull O origin) {
            var data = BazaarDataRegistry.getOrCreate(productId);

            var coverage = BookCoverage.of(origin, type, levels);

            return MutationOutcome.of(data)
                    .changed(data.apply(type, levels, origin, coverage, summary))
                    .covering(type, coverage);
        }
    }

    /**
     * Atomic single-level reconciliation for a price level touched by one or more settling
     * truncated-fill transitions. Evaluates {@link #resolve(PriceLevel)} atomically through
     * {@link ProductData#updateOverlay}; when the policy declines
     * ({@link ProductData.OverlayOutcome#DECLINED}), applies {@code fallback} (the original
     * nominal point mutations at this price) unchanged.
     */
    record Reconcile<O extends BazaarDataOrigin.UserPositionEvent>(
            @NotNull PriceType type,
            double price,
            long netVolumeDelta,
            int netCountDelta,
            @NotNull PriceLevel.Occupancy target,
            @NotNull ResidualBounds residualBounds,
            @NotNull BookMutation<O> fallback,
            @NotNull AttributedFills attributed
    ) implements BookMutation<O> {
        /** Closed signed interval {@code [min, max]} of acceptable post-nominal volume residuals for reconciliation. */
        public record ResidualBounds(long min, long max) {
            public ResidualBounds {
                if (min > max) {
                    throw new IllegalArgumentException(
                            "ResidualBounds min (%d) must be <= max (%d)".formatted(min, max));
                }
            }

            /** Returns {@code true} when {@code residual} sits inside {@code [min - target.lowerSlack(), max + target.upperSlack()]}. */
            public boolean contains(long residual, @NotNull PriceLevel.Occupancy target) {
                return residual >= min - target.lowerSlack() && residual <= max + target.upperSlack();
            }
        }


        /**
         * Pure {@link ProductData.OverlayOp} policy: given the live {@code seed} level at
         * {@link #price}, returns the reconciled {@link PriceLevel.Occupancy} to stamp into
         * overlay, or {@code null} when the level is absent, shares the price with external
         * orders, or falls outside {@link #residualBounds} widened by {@link #target}'s slack.
         */
        public @Nullable PriceLevel.Occupancy resolve(@Nullable PriceLevel<?> seed) {
            if (seed == null || !seed.hasLiquidity()) {
                return null;
            }

            int unclampedCount = seed.orderCount() + netCountDelta;
            if (unclampedCount > target.orderCount()) {
                return null;
            }

            long unclampedVolume = seed.totalVolume() + netVolumeDelta;
            long residual = unclampedVolume - target.totalVolume();
            if (!residualBounds.contains(residual, target)) {
                return null;
            }

            long reconciledVolume = target.hasVolume()
                    ? Math.clamp(unclampedVolume, target.minVolume(), target.maxVolume())
                    : 0L;
            return reconciledVolume > 0L
                    ? PriceLevel.Occupancy.of(reconciledVolume, target.orderCount())
                    : PriceLevel.Occupancy.EMPTY;
        }

        @Override
        public @NotNull MutationOutcome apply(@NotNull String productId, @NotNull O origin) {
            var data = BazaarDataRegistry.get(productId);
            if (data == null) return fallback.apply(productId, origin);

            return switch (data.updateOverlay(type, price, this::resolve, origin)) {
                case CHANGED -> MutationOutcome.of(data).changed(true).attributing(attributed);
                case UNCHANGED -> MutationOutcome.of(data).attributing(attributed);
                case DECLINED -> fallback.apply(productId, origin);
            };
        }
    }

    /**
     * An ordered sequence of same-{@code O} mutations, each applied in turn regardless
     * of whether an earlier one succeeded. Produced by {@link #then} — prefer that
     * over direct construction.
     */
    record Compound<O extends BazaarDataOrigin>(List<BookMutation<O>> mutations) implements BookMutation<O> {
        public Compound {
            mutations = ImmutableList.copyOf(mutations);
        }

        @Override
        public @NotNull MutationOutcome apply(@NotNull String productId, @NotNull O origin) {
            var outcome = MutationOutcome.unregistered();

            for (var mutation : mutations) outcome = outcome.merge(mutation.apply(productId, origin));

            return outcome;
        }
    }

    /**
     * Returns a mutation that applies {@code this} then {@code next}. A {@link None} operand on
     * either side is elided. Adjacent {@link Compound} lists are flattened to a single level.
     */
    default BookMutation<O> then(BookMutation<O> next) {
        if (next instanceof None) return this;
        if (this instanceof None) return next;

        List<BookMutation<O>> left = this instanceof Compound(var mutations) ? mutations : List.of(this);
        List<BookMutation<O>> right = next instanceof Compound(var mutations) ? mutations : List.of(next);

        var merged = ImmutableList.<BookMutation<O>>builderWithExpectedSize(left.size() + right.size())
                .addAll(left)
                .addAll(right)
                .build();

        return new Compound<>(merged);
    }

    /** The shared no-op, typed for whichever {@code O} the caller needs. */
    @SuppressWarnings("unchecked")
    static <O extends BazaarDataOrigin> BookMutation<O> none() {
        return (BookMutation<O>) None.INSTANCE;
    }

    /**
     * Single-pass fold of {@code mutations} into one {@link BookMutation}, eliding {@link None}
     * elements and flattening nested {@link Compound}s without quadratic copying.
     */
    static <O extends BazaarDataOrigin> BookMutation<O> all(@NotNull List<? extends BookMutation<O>> mutations) {
        if (mutations.isEmpty()) return none();

        BookMutation<O> single = null;
        ImmutableList.Builder<BookMutation<O>> builder = null;

        for (var mutation : mutations) {
            if (mutation instanceof None) continue;
            if (mutation instanceof Compound<O>(var nested)) {
                if (builder == null) {
                    builder = ImmutableList.builder();
                    if (single != null) builder.add(single);
                }
                builder.addAll(nested);
            } else if (builder != null) {
                builder.add(mutation);
            } else if (single == null) {
                single = mutation;
            } else {
                builder = ImmutableList.builder();
                builder.add(single, mutation);
            }
        }

        if (builder != null) return new Compound<>(builder.build());
        return single != null ? single : none();
    }

    /** Returns a {@link Place}, or {@link #none()} when {@code amount} is not positive. */
    static <O extends BazaarDataOrigin.UserPositionEvent> BookMutation<O> place(PriceType type, double price, int amount) {
        if (amount <= 0) return none();

        return new Place<>(type, price, amount);
    }

    /** @see #place(PriceType, double, int) */
    static <O extends BazaarDataOrigin.UserPositionEvent> BookMutation<O> place(TransactionType transaction, double price, int amount) {
        return place(transaction.getPriceType(), price, amount);
    }

    /**
     * Returns a {@link Decrement} for volume that traded, attributed directly to {@code order},
     * or {@link #none()} when {@code amount <= 0}. Pass {@code terminal = true} when the fill
     * completes the order, removing it from the level.
     */
    static <O extends BazaarDataOrigin.UserPositionEvent> BookMutation<O> filled(
            UUID order, PriceType type, double price, int amount, boolean terminal) {
        if (amount <= 0) return none();

        return new Decrement<>(type, price, amount, terminal, new Decrement.Cause.Fill(order));
    }

    /** @see #filled(UUID, PriceType, double, int, boolean) */
    static <O extends BazaarDataOrigin.UserPositionEvent> BookMutation<O> filled(
            UUID order, TransactionType transaction, double price, int amount, boolean terminal) {
        return filled(order, transaction.getPriceType(), price, amount, terminal);
    }

    /**
     * Returns a {@link Decrement} for volume pulled without trading (always terminal, never attributed),
     * or {@link #none()} when {@code amount <= 0} so zero-volume withdrawals cannot strip {@code orderCount}.
     */
    static <O extends BazaarDataOrigin.UserPositionEvent> BookMutation<O> withdrawn(
            PriceType type, double price, int amount) {
        if (amount <= 0) return none();

        return new Decrement<>(type, price, amount, true, Decrement.Cause.Withdrawal.INSTANCE);
    }

    /** @see #withdrawn(PriceType, double, int) */
    static <O extends BazaarDataOrigin.UserPositionEvent> BookMutation<O> withdrawn(
            TransactionType transaction, double price, int amount) {
        return withdrawn(transaction.getPriceType(), price, amount);
    }

    /** Returns a {@link Walk} that consumes up to {@code volume} at any price, or {@link #none()} when not positive. */
    static <O extends BazaarDataOrigin.UserPositionEvent> BookMutation<O> walk(PriceType type, long volume) {
        if (volume <= 0) return none();

        return new Walk<>(type, ProductData.WalkOp.upTo(volume));
    }

    /** @see #walk(PriceType, long) */
    static <O extends BazaarDataOrigin.UserPositionEvent> BookMutation<O> walk(TransactionType transaction, long volume) {
        return walk(transaction.getPriceType(), volume);
    }

    /** Returns a {@link Walk} bounded at {@code priceLimit}, or {@link #none()} when {@code volume} is not positive. */
    static <O extends BazaarDataOrigin.UserPositionEvent> BookMutation<O> walkUpTo(PriceType type, long volume, double priceLimit) {
        if (volume <= 0) return none();

        return new Walk<>(type, ProductData.WalkOp.upTo(volume, priceLimit));
    }

    /** @see #walkUpTo(PriceType, long, double) */
    static <O extends BazaarDataOrigin.UserPositionEvent> BookMutation<O> walkUpTo(TransactionType transaction, long volume, double priceLimit) {
        return walkUpTo(transaction.getPriceType(), volume, priceLimit);
    }

    /**
     * Returns a {@link Walk} that drains every level strictly better-priced than
     * {@code price} — see {@link ProductData.WalkOp#ahead}. Always attempted.
     */
    static <O extends BazaarDataOrigin.UserPositionEvent> BookMutation<O> evictAhead(PriceType type, double price) {
        return new Walk<>(type, ProductData.WalkOp.ahead(price));
    }

    /** @see #evictAhead(PriceType, double) */
    static <O extends BazaarDataOrigin.UserPositionEvent> BookMutation<O> evictAhead(TransactionType transaction, double price) {
        return evictAhead(transaction.getPriceType(), price);
    }

    /** Returns a {@link Floor}, or {@link #none()} when {@code floors} is empty. */
    static <O extends BazaarDataOrigin.UserPositionEvent> BookMutation<O> floor(
            PriceType type,
            Map<Double, PriceLevel.Occupancy> floors) {
        if (floors.isEmpty()) return none();

        return new Floor<>(type, floors);
    }

    /** @see #floor(PriceType, Map) */
    static <O extends BazaarDataOrigin.UserPositionEvent> BookMutation<O> floor(
            TransactionType transaction,
            Map<Double, PriceLevel.Occupancy> floors) {
        return floor(transaction.getPriceType(), floors);
    }

    /**
     * Returns a {@link Splice} for {@code levels} on {@code type}'s side. Always
     * constructs — never collapses an empty list to {@link #none()}; see
     * {@link Splice}'s doc.
     */
    static <O extends BazaarDataOrigin.Snapshot> BookMutation<O> splice(PriceType type, List<PriceLevel<O>> levels) {
        return new Splice<>(type, levels, null);
    }

    static <O extends BazaarDataOrigin.Snapshot> BookMutation<O> splice(
            PriceType type,
            List<PriceLevel<O>> levels,
            @Nullable ProductData.Summary summary) {
        return new Splice<>(type, levels, summary);
    }

    /** @see #splice(PriceType, List) */
    static <O extends BazaarDataOrigin.Snapshot> BookMutation<O> splice(TransactionType transaction, List<PriceLevel<O>> levels) {
        return splice(transaction.getPriceType(), levels, null);
    }

    static <O extends BazaarDataOrigin.UserPositionEvent> BookMutation<O> reconcile(
            @NotNull PriceType type,
            double price,
            long netVolumeDelta,
            int netCountDelta,
            @NotNull PriceLevel.Occupancy target,
            @NotNull Reconcile.ResidualBounds residualBounds,
            @NotNull BookMutation<O> fallback,
            @NotNull AttributedFills attributed) {
        return new Reconcile<>(type, price, netVolumeDelta, netCountDelta, target, residualBounds, fallback, attributed);
    }

    /**
     * The book state and eviction claims produced by applying one {@link BookMutation}
     * — or, via {@link Compound}, a whole chain of them — to one product.
     */
    record MutationOutcome(
            boolean changed,
            @Nullable ProductData book,
            EvictionClaims evictions,
            AttributedFills attributed
    ) {
        private static final MutationOutcome UNREGISTERED =
                new MutationOutcome(false, null, EvictionClaims.NONE, AttributedFills.NONE);

        record EvictionClaims(@NotNull BookCoverage instabuy, @NotNull BookCoverage instasell) {
            static final EvictionClaims NONE = new EvictionClaims(BookCoverage.NONE, BookCoverage.NONE);

            EvictionClaims with(PriceType type, BookCoverage scope) {
                if (scope instanceof BookCoverage.None) return this;

                return type == PriceType.INSTABUY
                        ? new EvictionClaims(instabuy.union(PriceType.INSTABUY, scope), instasell)
                        : new EvictionClaims(instabuy, instasell.union(PriceType.INSTASELL, scope));
            }

            boolean covers(PriceType type, double price) {
                return (type == PriceType.INSTABUY ? instabuy : instasell).covers(type, price);
            }

            boolean isEmpty() {
                return instabuy instanceof BookCoverage.None && instasell instanceof BookCoverage.None;
            }

            EvictionClaims merge(EvictionClaims next) {
                if (next == NONE) return this;
                if (this == NONE) return next;

                return new EvictionClaims(
                        instabuy.union(PriceType.INSTABUY, next.instabuy),
                        instasell.union(PriceType.INSTASELL, next.instasell));
            }
        }

        public sealed interface LevelObservation permits LevelObservation.Present, LevelObservation.ProvenAbsent, LevelObservation.Unknown {
            record Present(PriceLevel<?> level) implements LevelObservation {}
            record ProvenAbsent() implements LevelObservation {
                public static final ProvenAbsent INSTANCE = new ProvenAbsent();
            }
            record Unknown() implements LevelObservation {
                public static final Unknown INSTANCE = new Unknown();
            }

            /** Catamorphism mapping each observation case into a uniform result type. */
            default <R> R fold(
                    @NotNull Function<? super PriceLevel<?>, ? extends R> onPresent,
                    @NotNull Supplier<? extends R> onAbsent,
                    @NotNull Supplier<? extends R> onUnknown) {
                return switch (this) {
                    case Present(var level) -> onPresent.apply(level);
                    case ProvenAbsent ignored -> onAbsent.get();
                    case Unknown ignored -> onUnknown.get();
                };
            }
        }

        public LevelObservation observe(PriceType type, double price) {
            if (book == null) return LevelObservation.Unknown.INSTANCE;

            var level = book.entryAt(type, price).flatMap(LevelReconciliation::tradable).orElse(null);
            if (level != null) return new LevelObservation.Present(level);

            return covers(type, price) ? LevelObservation.ProvenAbsent.INSTANCE : LevelObservation.Unknown.INSTANCE;
        }

        /** @see #observe(PriceType, double) */
        public LevelObservation observe(@NotNull PriceGroup group) {
            return observe(group.type(), group.price());
        }

        static MutationOutcome of(@Nullable ProductData book) {
            return new MutationOutcome(false, book, EvictionClaims.NONE, AttributedFills.NONE);
        }

        MutationOutcome changed(boolean changed) {
            return new MutationOutcome(changed, book, evictions, attributed);
        }

        MutationOutcome covering(PriceType type, BookCoverage scope) {
            return new MutationOutcome(changed, book, evictions.with(type, scope), attributed);
        }

        MutationOutcome attributing(AttributedFills fills) {
            return new MutationOutcome(changed, book, evictions, attributed.merge(fills));
        }

        /** The product was never registered and this mutation had no standing to create it. */
        static MutationOutcome unregistered() {
            return UNREGISTERED;
        }

        /** Whether any accumulated eviction claim covers at least one side of the book. */
        public boolean hasEvictions() {
            return !evictions.isEmpty();
        }

        /** Whether any accumulated eviction claim proves {@code price} absent on {@code type}'s side. */
        public boolean covers(PriceType type, double price) {
            return evictions.covers(type, price);
        }

        /** @see #covers(PriceType, double) */
        public boolean covers(@NotNull PriceGroup group) {
            return covers(group.type(), group.price());
        }

        public MutationOutcome merge(MutationOutcome next) {
            return new MutationOutcome(
                    changed || next.changed(),
                    next.book() != null ? next.book() : book,
                    evictions.merge(next.evictions()),
                    attributed.merge(next.attributed()));
        }
    }

    /**
     * Tracks which orders already received a direct fill attribution at each price level
     * in this batch (along with the attributed volume for diagnostics).
     *
     * <p>Because the primary storage write commits before {@link FillInference} runs, the
     * attributed order's {@code unfilledAmount()} is already reduced alongside the book
     * level's volume — so any residual shortfall at that level is genuinely unattributed.
     * {@link FillInference} uses {@link Attribution#includes(UUID)} to steer that residual
     * shortfall onto unattributed sibling orders first before falling back to an order
     * already touched in the same batch.
     *
     * <p>Only a {@link Decrement} carrying {@link Decrement.Cause.Fill} contributes.
     */
    record AttributedFills(Map<PriceGroup, Attribution> byLevel) {
        public static final AttributedFills NONE = new AttributedFills(Map.of());

        /** Direct fill attribution recorded at one level in this batch. */
        public record Attribution(long volume, Set<UUID> orders) implements Predicate<UUID> {
            static final Attribution NONE = new Attribution(0, Set.of());

            @Override
            public boolean test(@Nullable UUID order) {
                return order != null && orders.contains(order);
            }

            /** Whether any of this level's attributed volume went to {@code order}. */
            public boolean includes(UUID order) {
                return test(order);
            }

            Attribution merge(Attribution next) {
                return new Attribution(volume + next.volume, Sets.union(orders, next.orders).immutableCopy());
            }
        }

        static AttributedFills of(PriceType type, double price, UUID order, long amount) {
            return amount <= 0
                    ? NONE
                    : new AttributedFills(Map.of(new PriceGroup(type, price), new Attribution(amount, Set.of(order))));
        }

        /** What this mutation attributed at {@code group}'s level; {@link Attribution#NONE} if nothing. */
        public Attribution at(PriceGroup group) {
            return byLevel.getOrDefault(group, Attribution.NONE);
        }

        AttributedFills merge(AttributedFills next) {
            if (next.byLevel().isEmpty()) return this;
            if (byLevel.isEmpty()) return next;

            var merged = new HashMap<>(byLevel);
            next.byLevel().forEach((group, attribution) -> merged.merge(group, attribution, Attribution::merge));

            return new AttributedFills(Map.copyOf(merged));
        }
    }
}
