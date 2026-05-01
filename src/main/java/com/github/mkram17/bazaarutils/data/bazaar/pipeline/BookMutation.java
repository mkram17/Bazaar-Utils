package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataRegistry;
import com.github.mkram17.bazaarutils.data.bazaar.book.*;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.google.common.collect.ImmutableList;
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
        BookMutation.At,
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
    record Place<O extends BazaarDataOrigin.UserPositionEvent>(@NotNull PriceType type, double price, int amount) implements BookMutation<O> {
        @Override
        public @NotNull MutationOutcome apply(@NotNull String productId, @NotNull O origin) {
            var data = BazaarDataRegistry.getOrCreate(productId);

            return MutationOutcome.of(data).changed(data.place(type, price, amount, origin));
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
            @NotNull PriceType type, double price, int amount, boolean terminal, @NotNull Cause cause) implements BookMutation<O> {
        /** Why volume left a level, and so whether its fill is already attributed to an order. */
        public sealed interface Cause {
            /** The volume traded, and the fill is attributed directly to {@code order}, the one this decrement was built from. */
            record Fill(@NotNull UUID order) implements Cause {}

            /** The volume was pulled without trading — a cancel, an expiry, a price correction. */
            record Withdrawal() implements Cause {
                public static final Withdrawal INSTANCE = new Withdrawal();
            }
        }

        @Override
        public @NotNull MutationOutcome apply(@NotNull String productId, @NotNull O origin) {
            var data = BazaarDataRegistry.get(productId);
            if (data == null) return MutationOutcome.unregistered();

            var outcome = MutationOutcome.of(data).changed(data.decrement(type, price, amount, terminal, origin));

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
    record Walk<O extends BazaarDataOrigin.UserPositionEvent>(@NotNull PriceType type, @NotNull ProductData.WalkOp op) implements BookMutation<O> {
        @Override
        public @NotNull MutationOutcome apply(@NotNull String productId, @NotNull O origin) {
            var data = BazaarDataRegistry.get(productId);
            if (data == null) return MutationOutcome.unregistered();

            var outcome = MutationOutcome.of(data).changed(data.walk(type, op, origin));

            return op.coverage() != null ? outcome.covering(type, op.coverage()) : outcome;
        }
    }

    /**
     * Floor-only affirmation: ensures confirmed active-order levels exist at or above
     * their known volume and order count, without ever evicting. Uses
     * {@link BazaarDataRegistry#getOrCreate} so opening the Orders screen before the first
     * API snapshot still seeds the player's own active-order floors.
     */
    record Floor<O extends BazaarDataOrigin.UserPositionEvent>(
            @NotNull PriceType type,
            @NotNull List<? extends PriceLevel<? extends BazaarDataOrigin.UserPositionEvent>> levels
    ) implements BookMutation<O> {
        public Floor {
            levels = List.copyOf(levels);
        }

        @Override
        public @NotNull MutationOutcome apply(@NotNull String productId, @NotNull O origin) {
            var data = BazaarDataRegistry.getOrCreate(productId);

            return MutationOutcome.of(data).changed(data.apply(type, levels, origin));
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
            @NotNull PriceType type,
            @NotNull List<PriceLevel<O>> levels,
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
     * Applies {@code inner} as of {@code origin} rather than whichever origin the
     * surrounding chain is applied with.
     */
    record At<O extends BazaarDataOrigin>(@NotNull O origin, @NotNull BookMutation<O> inner) implements BookMutation<O> {
        @Override
        public @NotNull MutationOutcome apply(@NotNull String productId, @NotNull O ignored) {
            return inner.apply(productId, origin);
        }
    }

    /**
     * An ordered sequence of same-{@code O} mutations, each applied in turn regardless
     * of whether an earlier one succeeded. Produced by {@link #then} — prefer that
     * over direct construction.
     */
    record Compound<O extends BazaarDataOrigin>(@NotNull List<BookMutation<O>> mutations) implements BookMutation<O> {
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
    default @NotNull BookMutation<O> then(@NotNull BookMutation<O> next) {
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
    static <O extends BazaarDataOrigin> @NotNull BookMutation<O> none() {
        return (BookMutation<O>) None.INSTANCE;
    }

    /** Returns an {@link At}, or {@code inner} unchanged when there is nothing to rebase. */
    static <O extends BazaarDataOrigin> @NotNull BookMutation<O> at(@NotNull O origin, @NotNull BookMutation<O> inner) {
        return inner instanceof None ? inner : new At<>(origin, inner);
    }

    /** Returns a {@link Place}, or {@link #none()} when {@code amount} is not positive. */
    static <O extends BazaarDataOrigin.UserPositionEvent> @NotNull BookMutation<O> place(@NotNull PriceType type, double price, int amount) {
        if (amount <= 0) return none();

        return new Place<>(type, price, amount);
    }

    /** @see #place(PriceType, double, int) */
    static <O extends BazaarDataOrigin.UserPositionEvent> @NotNull BookMutation<O> place(@NotNull TransactionType transaction, double price, int amount) {
        return place(transaction.getPriceType(), price, amount);
    }

    /**
     * Returns a {@link Decrement} for volume that traded, attributed directly to {@code order},
     * or {@link #none()} when {@code amount <= 0}. Pass {@code terminal = true} when the fill
     * completes the order, removing it from the level.
     */
    static <O extends BazaarDataOrigin.UserPositionEvent> @NotNull BookMutation<O> filled(
            @NotNull UUID order, @NotNull PriceType type, double price, int amount, boolean terminal) {
        if (amount <= 0) return none();

        return new Decrement<>(type, price, amount, terminal, new Decrement.Cause.Fill(order));
    }

    /** @see #filled(UUID, PriceType, double, int, boolean) */
    static <O extends BazaarDataOrigin.UserPositionEvent> @NotNull BookMutation<O> filled(
            @NotNull UUID order, @NotNull TransactionType transaction, double price, int amount, boolean terminal) {
        return filled(order, transaction.getPriceType(), price, amount, terminal);
    }

    /**
     * Returns a {@link Decrement} for volume pulled without trading (always terminal, never attributed),
     * or {@link #none()} when {@code amount <= 0} so zero-volume withdrawals cannot strip {@code orderCount}.
     */
    static <O extends BazaarDataOrigin.UserPositionEvent> @NotNull BookMutation<O> withdrawn(
            @NotNull PriceType type, double price, int amount) {
        if (amount <= 0) return none();

        return new Decrement<>(type, price, amount, true, Decrement.Cause.Withdrawal.INSTANCE);
    }

    /** @see #withdrawn(PriceType, double, int) */
    static <O extends BazaarDataOrigin.UserPositionEvent> @NotNull BookMutation<O> withdrawn(
            @NotNull TransactionType transaction, double price, int amount) {
        return withdrawn(transaction.getPriceType(), price, amount);
    }

    /** Returns a {@link Walk} that consumes up to {@code volume} at any price, or {@link #none()} when not positive. */
    static <O extends BazaarDataOrigin.UserPositionEvent> @NotNull BookMutation<O> walk(@NotNull PriceType type, long volume) {
        if (volume <= 0) return none();

        return new Walk<>(type, ProductData.WalkOp.upTo(volume));
    }

    /** @see #walk(PriceType, long) */
    static <O extends BazaarDataOrigin.UserPositionEvent> @NotNull BookMutation<O> walk(@NotNull TransactionType transaction, long volume) {
        return walk(transaction.getPriceType(), volume);
    }

    /** Returns a {@link Walk} bounded at {@code priceLimit}, or {@link #none()} when {@code volume} is not positive. */
    static <O extends BazaarDataOrigin.UserPositionEvent> @NotNull BookMutation<O> walkUpTo(@NotNull PriceType type, long volume, double priceLimit) {
        if (volume <= 0) return none();

        return new Walk<>(type, ProductData.WalkOp.upTo(volume, priceLimit));
    }

    /** @see #walkUpTo(PriceType, long, double) */
    static <O extends BazaarDataOrigin.UserPositionEvent> @NotNull BookMutation<O> walkUpTo(@NotNull TransactionType transaction, long volume, double priceLimit) {
        return walkUpTo(transaction.getPriceType(), volume, priceLimit);
    }

    /**
     * Returns a {@link Walk} that drains every level strictly better-priced than
     * {@code price} — see {@link ProductData.WalkOp#ahead}. Always attempted.
     */
    static <O extends BazaarDataOrigin.UserPositionEvent> @NotNull BookMutation<O> evictAhead(@NotNull PriceType type, double price) {
        return new Walk<>(type, ProductData.WalkOp.ahead(price));
    }

    /** @see #evictAhead(PriceType, double) */
    static <O extends BazaarDataOrigin.UserPositionEvent> @NotNull BookMutation<O> evictAhead(@NotNull TransactionType transaction, double price) {
        return evictAhead(transaction.getPriceType(), price);
    }

    /** Returns a {@link Floor}, or {@link #none()} when {@code levels} is empty. */
    static <O extends BazaarDataOrigin.UserPositionEvent> @NotNull BookMutation<O> floor(
            @NotNull PriceType type,
            @NotNull List<? extends PriceLevel<? extends BazaarDataOrigin.UserPositionEvent>> levels) {
        if (levels.isEmpty()) return none();

        return new Floor<>(type, levels);
    }

    /** @see #floor(PriceType, List) */
    static <O extends BazaarDataOrigin.UserPositionEvent> @NotNull BookMutation<O> floor(
            @NotNull TransactionType transaction,
            @NotNull List<? extends PriceLevel<? extends BazaarDataOrigin.UserPositionEvent>> levels) {
        return floor(transaction.getPriceType(), levels);
    }

    /**
     * Returns a {@link Splice} for {@code levels} on {@code type}'s side. Always
     * constructs — never collapses an empty list to {@link #none()}; see
     * {@link Splice}'s doc.
     */
    static <O extends BazaarDataOrigin.Snapshot> @NotNull BookMutation<O> splice(@NotNull PriceType type, @NotNull List<PriceLevel<O>> levels) {
        return new Splice<>(type, levels, null);
    }

    static <O extends BazaarDataOrigin.Snapshot> @NotNull BookMutation<O> splice(
            @NotNull PriceType type,
            @NotNull List<PriceLevel<O>> levels,
            @Nullable ProductData.Summary summary) {
        return new Splice<>(type, levels, summary);
    }

    /** @see #splice(PriceType, List) */
    static <O extends BazaarDataOrigin.Snapshot> @NotNull BookMutation<O> splice(@NotNull TransactionType transaction, @NotNull List<PriceLevel<O>> levels) {
        return splice(transaction.getPriceType(), levels, null);
    }

    /**
     * The book state and eviction claims produced by applying one {@link BookMutation}
     * — or, via {@link Compound}, a whole chain of them — to one product.
     */
    record MutationOutcome(
            boolean changed,
            @Nullable ProductData book,
            @NotNull EvictionClaims evictions,
            @NotNull AttributedFills attributed
    ) {
        private static final MutationOutcome UNREGISTERED =
                new MutationOutcome(false, null, EvictionClaims.NONE, AttributedFills.NONE);

        record EvictionClaims(@NotNull BookCoverage instabuy, @NotNull BookCoverage instasell) {
            static final EvictionClaims NONE = new EvictionClaims(BookCoverage.NONE, BookCoverage.NONE);

            @NotNull EvictionClaims with(@NotNull PriceType type, @NotNull BookCoverage scope) {
                if (scope instanceof BookCoverage.None) return this;

                return type == PriceType.INSTABUY
                        ? new EvictionClaims(instabuy.union(PriceType.INSTABUY, scope), instasell)
                        : new EvictionClaims(instabuy, instasell.union(PriceType.INSTASELL, scope));
            }

            boolean covers(@NotNull PriceType type, double price) {
                return (type == PriceType.INSTABUY ? instabuy : instasell).covers(type, price);
            }

            @NotNull EvictionClaims merge(@NotNull EvictionClaims next) {
                if (next == NONE) return this;
                if (this == NONE) return next;

                return new EvictionClaims(
                        instabuy.union(PriceType.INSTABUY, next.instabuy),
                        instasell.union(PriceType.INSTASELL, next.instasell));
            }
        }

        public sealed interface LevelObservation permits LevelObservation.Present, LevelObservation.ProvenAbsent, LevelObservation.Unknown {
            record Present(@NotNull PriceLevel<?> level) implements LevelObservation {}
            record ProvenAbsent() implements LevelObservation {
                public static final ProvenAbsent INSTANCE = new ProvenAbsent();
            }
            record Unknown() implements LevelObservation {
                public static final Unknown INSTANCE = new Unknown();
            }

            /** Catamorphism mapping each observation case into a uniform result type. */
            default <R> @NotNull R fold(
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

        public @Nullable LevelObservation observe(@NotNull PriceType type, double price) {
            if (book == null) return LevelObservation.Unknown.INSTANCE;

            var level = book.entryAt(type, price).flatMap(LevelReconciliation::tradable).orElse(null);
            if (level != null) return new LevelObservation.Present(level);

            return covers(type, price) ? LevelObservation.ProvenAbsent.INSTANCE : LevelObservation.Unknown.INSTANCE;
        }

        /** @see #observe(PriceType, double) */
        public @NotNull LevelObservation observe(@NotNull PriceGroup group) {
            return observe(group.type(), group.price());
        }

        static @NotNull MutationOutcome of(@Nullable ProductData book) {
            return new MutationOutcome(false, book, EvictionClaims.NONE, AttributedFills.NONE);
        }

        @NotNull MutationOutcome changed(boolean changed) {
            return new MutationOutcome(changed, book, evictions, attributed);
        }

        @NotNull MutationOutcome covering(@NotNull PriceType type, @NotNull BookCoverage scope) {
            return new MutationOutcome(changed, book, evictions.with(type, scope), attributed);
        }

        @NotNull MutationOutcome attributing(@NotNull AttributedFills fills) {
            return new MutationOutcome(changed, book, evictions, attributed.merge(fills));
        }

        /** The product was never registered and this mutation had no standing to create it. */
        static @NotNull MutationOutcome unregistered() {
            return UNREGISTERED;
        }

        /** Whether any accumulated eviction claim proves {@code price} absent on {@code type}'s side. */
        public boolean covers(@NotNull PriceType type, double price) {
            return evictions.covers(type, price);
        }

        /** @see #covers(PriceType, double) */
        public boolean covers(@NotNull PriceGroup group) {
            return covers(group.type(), group.price());
        }

        public @NotNull MutationOutcome merge(@NotNull MutationOutcome next) {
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
    record AttributedFills(@NotNull Map<PriceGroup, Attribution> byLevel) {
        public static final AttributedFills NONE = new AttributedFills(Map.of());

        /** Direct fill attribution recorded at one level in this batch. */
        public record Attribution(long volume, @NotNull Set<UUID> orders) implements Predicate<UUID> {
            static final Attribution NONE = new Attribution(0, Set.of());

            @Override
            public boolean test(@Nullable UUID order) {
                return order != null && orders.contains(order);
            }

            /** Whether any of this level's attributed volume went to {@code order}. */
            public boolean includes(@NotNull UUID order) {
                return test(order);
            }

            @NotNull Attribution merge(@NotNull Attribution next) {
                return new Attribution(volume + next.volume, Sets.union(orders, next.orders).immutableCopy());
            }
        }

        static @NotNull AttributedFills of(@NotNull PriceType type, double price, @NotNull UUID order, long amount) {
            return amount <= 0
                    ? NONE
                    : new AttributedFills(Map.of(new PriceGroup(type, price), new Attribution(amount, Set.of(order))));
        }

        /** What this mutation attributed at {@code group}'s level; {@link Attribution#NONE} if nothing. */
        public @NotNull Attribution at(@NotNull PriceGroup group) {
            return byLevel.getOrDefault(group, Attribution.NONE);
        }

        @NotNull AttributedFills merge(@NotNull AttributedFills next) {
            if (next.byLevel().isEmpty()) return this;
            if (byLevel.isEmpty()) return next;

            var merged = new HashMap<>(byLevel);
            next.byLevel().forEach((group, attribution) -> merged.merge(group, attribution, Attribution::merge));

            return new AttributedFills(Map.copyOf(merged));
        }
    }
}
