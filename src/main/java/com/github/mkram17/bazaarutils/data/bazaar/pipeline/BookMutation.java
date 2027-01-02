package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataRegistry;
import com.github.mkram17.bazaarutils.data.bazaar.book.BookCoverage;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import com.github.mkram17.bazaarutils.data.bazaar.query.ProductBook;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ImmutableSetMultimap;
import com.google.common.collect.Maps;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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
@NullMarked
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
    MutationOutcome apply(String productId, O origin);

    /** True no-op, for either kind of origin. */
    record None<O extends BazaarDataOrigin>() implements BookMutation<O> {
        static final None<?> INSTANCE = new None<>();

        @Override
        public MutationOutcome apply(String productId, O origin) {
            var data = BazaarDataRegistry.get(productId);

            return data == null ? MutationOutcome.unregistered() : MutationOutcome.of(data.getBookView());
        }
    }

    /**
     * Optimistic increment when a user places a new order.
     * Calls {@link BazaarDataRegistry#getOrCreate} — creates the product entry if absent.
     */
    record Place<O extends BazaarDataOrigin.UserPositionEvent>(PriceType type, double price, int amount) implements BookMutation<O> {
        @Override
        public MutationOutcome apply(String productId, O origin) {
            boolean created = BazaarDataRegistry.get(productId) == null;
            var data = BazaarDataRegistry.getOrCreate(productId);
            boolean changed = data.updateOverlay(type, price, ProductData.OverlayOp.place(amount), origin) == ProductData.OverlayOutcome.CHANGED;
            if (created || changed) {
                BazaarDataRegistry.bumpGeneration();
            }

            return MutationOutcome.of(data.getBookView()).changed(changed);
        }
    }

    /**
     * Decrement when volume leaves the book at a single level.
     * Calls {@link BazaarDataRegistry#get} — silently no-ops if product is unknown.
     *
     * <p>{@code cause} governs whether this contributes to the outcome's attributed fills
     * and touched fill-inference scope; {@code terminal} governs whether the level's order
     * count drops. The two are independent: a completing fill is both, a partial fill
     * neither, a cancel terminal only. {@link Cause.Withdrawal} intentionally does not mark
     * the level as touched for fill inference since a cancel/expiry removes both the order
     * and its book volume equally.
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
        public MutationOutcome apply(String productId, O origin) {
            var data = BazaarDataRegistry.get(productId);
            if (data == null) return MutationOutcome.unregistered();

            boolean changed = data.updateOverlay(
                    type, price, ProductData.OverlayOp.decrement(amount, terminal), origin)
                    == ProductData.OverlayOutcome.CHANGED;
            if (changed) {
                BazaarDataRegistry.bumpGeneration();
            }

            var outcome = MutationOutcome.of(data.getBookView()).changed(changed);

            return (cause instanceof Cause.Fill(var order) && amount > 0)
                    ? outcome.touching(type, price).attributing(type, price, order)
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
        public MutationOutcome apply(String productId, O origin) {
            var data = BazaarDataRegistry.get(productId);
            if (data == null) return MutationOutcome.unregistered();

            var mutatedPrices = data.walk(type, op, origin);
            boolean changed = !mutatedPrices.isEmpty();
            if (changed) {
                BazaarDataRegistry.bumpGeneration();
            }

            return MutationOutcome.of(data.getBookView())
                    .changed(changed)
                    .covering(type, op.evictionCoverage())
                    .touching(type, mutatedPrices);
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
        public MutationOutcome apply(String productId, O origin) {
            boolean created = BazaarDataRegistry.get(productId) == null;
            var data = BazaarDataRegistry.getOrCreate(productId);
            var ops = Maps.transformValues(floors, ProductData.OverlayOp::floor);
            boolean changed = data.updateOverlay(type, ops, origin);
            if (created || changed) {
                BazaarDataRegistry.bumpGeneration();
            }

            return MutationOutcome.of(data.getBookView()).changed(changed);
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
            ProductData.@Nullable Summary summary
    ) implements BookMutation<O> {
        public Splice {
            levels = ImmutableList.copyOf(levels);
        }

        @Override
        public MutationOutcome apply(String productId, O origin) {
            boolean created = BazaarDataRegistry.get(productId) == null;
            var data = BazaarDataRegistry.getOrCreate(productId);
            var requestedCoverage = BookCoverage.of(origin, type, levels);
            var result = data.apply(type, levels, origin, requestedCoverage, summary);
            if (created || result.bookChanged()) {
                BazaarDataRegistry.bumpGeneration();
            }

            return MutationOutcome.of(data.getBookView())
                    .changed(result.bookChanged())
                    .summaryChanged(result.summaryChanged())
                    .covering(type, result.effectiveCoverage(type));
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
            PriceType type,
            double price,
            long netVolumeDelta,
            int netCountDelta,
            PriceLevel.Occupancy target,
            ResidualBounds residualBounds,
            BookMutation<O> fallback,
            ImmutableSet<UUID> attributedOrders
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
            public boolean contains(long residual, PriceLevel.Occupancy target) {
                return residual >= min - target.lowerSlack() && residual <= max + target.upperSlack();
            }
        }

        /**
         * Pure {@link ProductData.OverlayOp} policy: given the live {@code seed} level at
         * {@link #price}, returns the reconciled {@link PriceLevel.Occupancy} to stamp into
         * overlay, or {@code null} when the level is absent, shares the price with external
         * orders, or falls outside {@link #residualBounds} widened by {@link #target}'s slack.
         */
        public PriceLevel.@Nullable Occupancy resolve(@Nullable PriceLevel<?> seed) {
            if (seed == null || !seed.hasLiquidity()) return null;

            int unclampedCount = seed.orderCount() + netCountDelta;
            if (unclampedCount > target.orderCount()) return null;

            long unclampedVolume = seed.totalVolume() + netVolumeDelta;
            long residual = unclampedVolume - target.totalVolume();
            if (!residualBounds.contains(residual, target)) return null;

            long reconciledVolume = target.hasVolume()
                    ? Math.clamp(unclampedVolume, target.minVolume(), target.maxVolume())
                    : 0L;

            return reconciledVolume > 0L
                    ? PriceLevel.Occupancy.of(reconciledVolume, target.orderCount())
                    : PriceLevel.Occupancy.EMPTY;
        }

        @Override
        public MutationOutcome apply(String productId, O origin) {
            var data = BazaarDataRegistry.get(productId);
            if (data == null) return fallback.apply(productId, origin);

            return switch (data.updateOverlay(type, price, this::resolve, origin)) {
                case CHANGED -> {
                    BazaarDataRegistry.bumpGeneration();
                    yield MutationOutcome.of(data.getBookView()).changed(true).touching(type, price).attributing(type, price, attributedOrders);
                }
                case UNCHANGED -> {
                    var outcome = MutationOutcome.of(data.getBookView()).attributing(type, price, attributedOrders);
                    yield attributedOrders.isEmpty() ? outcome : outcome.touching(type, price);
                }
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
        public MutationOutcome apply(String productId, O origin) {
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
    static <O extends BazaarDataOrigin> BookMutation<O> all(List<? extends BookMutation<O>> mutations) {
        if (mutations.isEmpty()) return none();

        BookMutation<O> single = null;
        ImmutableList.Builder<BookMutation<O>> builder = null;

        for (var mutation : mutations) {
            if (mutation instanceof None) continue;
            if (mutation instanceof Compound<O>(var nested)) {
                if (builder == null) {
                    builder = ImmutableList.builder();
                    if (single != null) {
                        builder.add(single);
                    }
                }

                builder.addAll(nested);
            } else if (builder != null) {
                builder.add(mutation);
            } else if (single == null) {
                single = mutation;
            } else {
                builder = ImmutableList.builder();
                builder.add(single).add(mutation);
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

    /** @see #splice(PriceType, List) */
    static <O extends BazaarDataOrigin.Snapshot> BookMutation<O> splice(TransactionType transaction, List<PriceLevel<O>> levels) {
        return splice(transaction.getPriceType(), levels, null);
    }

    static <O extends BazaarDataOrigin.Snapshot> BookMutation<O> splice(
            PriceType type,
            List<PriceLevel<O>> levels,
            ProductData.@Nullable Summary summary) {
        return new Splice<>(type, levels, summary);
    }

    static <O extends BazaarDataOrigin.UserPositionEvent> BookMutation<O> reconcile(
            PriceType type,
            double price,
            long netVolumeDelta,
            int netCountDelta,
            PriceLevel.Occupancy target,
            Reconcile.ResidualBounds residualBounds,
            BookMutation<O> fallback,
            Collection<UUID> attributedOrders) {
        return new Reconcile<>(
                type, price, netVolumeDelta, netCountDelta, target,
                residualBounds, fallback, ImmutableSet.copyOf(attributedOrders));
    }

    /**
     * The book state, eviction coverage, touched fill-inference levels, and direct fill
     * attributions produced by applying one {@link BookMutation} — or, via {@link Compound},
     * a whole chain of them — to one product.
     */
    record MutationOutcome(
            boolean changed,
            boolean summaryChanged,
            @Nullable ProductBook book,
            BookCoverage instabuyCoverage,
            BookCoverage instasellCoverage,
            ImmutableSet<PriceGroup> touchedLevels,
            ImmutableSetMultimap<PriceGroup, UUID> attributedOrders
    ) {
        private static final MutationOutcome UNREGISTERED = new MutationOutcome(
                false, false, null, BookCoverage.NONE, BookCoverage.NONE, ImmutableSet.of(), ImmutableSetMultimap.of());

        public sealed interface LevelObservation permits LevelObservation.Present, LevelObservation.ProvenAbsent, LevelObservation.Unknown {
            record Present(PriceLevel<?> level) implements LevelObservation {}

            record ProvenAbsent() implements LevelObservation {
                public static final ProvenAbsent INSTANCE = new ProvenAbsent();
            }

            record Unknown() implements LevelObservation {
                public static final Unknown INSTANCE = new Unknown();
            }
        }

        /** @see #observe(PriceType, double) */
        public LevelObservation observe(PriceGroup group) {
            return observe(group.type(), group.price());
        }

        public LevelObservation observe(PriceType type, double price) {
            if (book == null) return LevelObservation.Unknown.INSTANCE;

            var level = book.side(type).at(price).orElse(null);
            if (level != null) return new LevelObservation.Present(level);

            return covers(type, price) ? LevelObservation.ProvenAbsent.INSTANCE : LevelObservation.Unknown.INSTANCE;
        }

        public static MutationOutcome of(@Nullable ProductBook book) {
            return new MutationOutcome(
                    false, false, book, BookCoverage.NONE, BookCoverage.NONE, ImmutableSet.of(), ImmutableSetMultimap.of());
        }

        public MutationOutcome changed(boolean changed) {
            return new MutationOutcome(changed, summaryChanged, book, instabuyCoverage, instasellCoverage, touchedLevels, attributedOrders);
        }

        public MutationOutcome summaryChanged(boolean summaryChanged) {
            return new MutationOutcome(changed, summaryChanged, book, instabuyCoverage, instasellCoverage, touchedLevels, attributedOrders);
        }

        public MutationOutcome covering(PriceType type, BookCoverage scope) {
            if (scope instanceof BookCoverage.None) return this;

            return type == PriceType.INSTABUY
                    ? new MutationOutcome(
                            changed, summaryChanged, book,
                            instabuyCoverage.union(PriceType.INSTABUY, scope), instasellCoverage,
                            touchedLevels, attributedOrders)
                    : new MutationOutcome(
                            changed, summaryChanged, book,
                            instabuyCoverage, instasellCoverage.union(PriceType.INSTASELL, scope),
                            touchedLevels, attributedOrders);
        }

        MutationOutcome touching(PriceType type, double price) {
            var group = new PriceGroup(type, price);
            if (touchedLevels.contains(group)) return this;

            var next = ImmutableSet.<PriceGroup>builder().addAll(touchedLevels).add(group).build();

            return new MutationOutcome(changed, summaryChanged, book, instabuyCoverage, instasellCoverage, next, attributedOrders);
        }

        MutationOutcome touching(PriceType type, Collection<Double> prices) {
            if (prices.isEmpty()) return this;

            var builder = ImmutableSet.<PriceGroup>builder().addAll(touchedLevels);
            for (double price : prices) builder.add(new PriceGroup(type, price));

            return new MutationOutcome(changed, summaryChanged, book, instabuyCoverage, instasellCoverage, builder.build(), attributedOrders);
        }

        MutationOutcome attributing(PriceType type, double price, UUID order) {
            var group = new PriceGroup(type, price);
            var next = ImmutableSetMultimap.<PriceGroup, UUID>builder()
                    .putAll(attributedOrders)
                    .put(group, order)
                    .build();

            return new MutationOutcome(changed, summaryChanged, book, instabuyCoverage, instasellCoverage, touchedLevels, next);
        }

        MutationOutcome attributing(PriceType type, double price, Collection<UUID> orders) {
            if (orders.isEmpty()) return this;

            var group = new PriceGroup(type, price);
            var next = ImmutableSetMultimap.<PriceGroup, UUID>builder()
                    .putAll(attributedOrders)
                    .putAll(group, orders)
                    .build();

            return new MutationOutcome(changed, summaryChanged, book, instabuyCoverage, instasellCoverage, touchedLevels, next);
        }

        /** The product was never registered and this mutation had no standing to create it. */
        static MutationOutcome unregistered() {
            return UNREGISTERED;
        }

        /** Whether any accumulated eviction claim covers at least one side of the book. */
        public boolean hasEvictions() {
            return !(instabuyCoverage instanceof BookCoverage.None && instasellCoverage instanceof BookCoverage.None);
        }

        /** Whether this outcome covers or directly touched any level that could justify fill inference. */
        public boolean hasInferenceScope() {
            return hasEvictions() || !touchedLevels.isEmpty();
        }

        /** @see #covers(PriceType, double) */
        public boolean covers(PriceGroup group) {
            return covers(group.type(), group.price());
        }

        /** Whether any accumulated eviction claim proves {@code price} absent on {@code type}'s side. */
        public boolean covers(PriceType type, double price) {
            return (type == PriceType.INSTABUY ? instabuyCoverage : instasellCoverage).covers(type, price);
        }

        /** Whether this outcome either covers {@code group} or directly mutated it for fill inference. */
        public boolean affects(PriceGroup group) {
            return covers(group) || touchedLevels.contains(group);
        }

        /** Order IDs that already received a direct fill attribution at {@code group} in this batch. */
        public ImmutableSet<UUID> attributedAt(PriceGroup group) {
            return attributedOrders.get(group);
        }

        public MutationOutcome merge(MutationOutcome next) {
            var mergedTouched = touchedLevels.isEmpty() ? next.touchedLevels()
                    : next.touchedLevels().isEmpty() ? touchedLevels
                    : ImmutableSet.<PriceGroup>builder().addAll(touchedLevels).addAll(next.touchedLevels()).build();
            var mergedAttributed = attributedOrders.isEmpty() ? next.attributedOrders()
                    : next.attributedOrders().isEmpty() ? attributedOrders
                    : ImmutableSetMultimap.<PriceGroup, UUID>builder().putAll(attributedOrders).putAll(next.attributedOrders()).build();

            return new MutationOutcome(
                    changed || next.changed(),
                    summaryChanged || next.summaryChanged(),
                    next.book() != null ? next.book() : book,
                    instabuyCoverage.union(PriceType.INSTABUY, next.instabuyCoverage()),
                    instasellCoverage.union(PriceType.INSTASELL, next.instasellCoverage()),
                    mergedTouched,
                    mergedAttributed);
        }
    }
}
