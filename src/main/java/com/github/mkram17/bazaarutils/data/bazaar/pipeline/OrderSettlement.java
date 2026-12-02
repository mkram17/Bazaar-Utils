package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.UnitCount;
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.Multimaps;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/**
 * Unified commit and book-reconciliation boundary for every {@link BazaarDataOrigin.UserPositionEvent}
 * data source (single-order chat events, {@code OrderExpiryDataSource}, and {@code OrdersScreenDataSource}).
 *
 * <p>Keeps {@link OrderDelta} and {@link OrderRequest} pure by resolving truncated-fill book
 * reconciliation here — the single pipeline boundary that sees all incoming deltas, the live
 * {@link com.github.mkram17.bazaarutils.data.bazaar.book.ProductData}, and post-transition
 * multi-profile occupancy across {@link UserOrdersStorage#allKnown()}.
 */
public final class OrderSettlement {
    private OrderSettlement() {}

    /** Per-product unit of work for {@link #commitBatches(ProfileKey, List, BazaarDataOrigin.UserPositionEvent, UserOrdersStorage.StorageOp)}. */
    public record ProductBatch<O extends BazaarDataOrigin.UserPositionEvent>(
            @NotNull String productId,
            @NotNull List<? extends OrderDelta<O>> deltas,
            @NotNull BookMutation<O> floorMutation
    ) {
        public ProductBatch(@NotNull String productId, @NotNull List<? extends OrderDelta<O>> deltas) {
            this(productId, deltas, BookMutation.none());
        }
    }

    /** Outcome of committing one or more {@link OrderDelta}s for a profile. */
    public record Result(
            @NotNull List<Order> orders,
            @NotNull List<Order> primaryOrders,
            @NotNull Set<String> changedProducts,
            @NotNull Set<String> bookChangedProducts,
            @NotNull List<UserOrderEvent> inferredEvents,
            @NotNull OrderResolutionAudit.Batch inferredAudit
    ) {
        public boolean bookChanged(@NotNull String productId) {
            return bookChangedProducts.contains(productId);
        }

        public boolean anyChanged() {
            return !changedProducts.isEmpty();
        }

        /** Flushes deferred {@link FillInference} audit entries, then posts the inferred {@link UserOrderEvent}s. */
        public void postInferredEvents() {
            inferredAudit.flush();
            inferredEvents.forEach(event -> event.post(BazaarUtils.EVENT_BUS));
        }
    }

    /** Commits a single {@link OrderDelta} for {@code key} using {@link OrderDelta#toStorageOp()}. */
    public static <O extends BazaarDataOrigin.UserPositionEvent> @NotNull Result commit(
            @NotNull ProfileKey key,
            @NotNull OrderDelta<O> delta,
            @NotNull O origin) {
        return commit(key, delta, origin, delta.toStorageOp());
    }

    /** Commits a single {@link OrderDelta} for {@code key} with an explicit {@code storageOp}. */
    public static <O extends BazaarDataOrigin.UserPositionEvent> @NotNull Result commit(
            @NotNull ProfileKey key,
            @NotNull OrderDelta<O> delta,
            @NotNull O origin,
            @NotNull UserOrdersStorage.StorageOp storageOp) {
        return commitBatches(key, List.of(new ProductBatch<>(delta.productId(), List.of(delta))), origin, storageOp);
    }

    /** Commits a flat list of {@link OrderDelta}s (potentially spanning multiple products) for {@code key}. */
    public static <O extends BazaarDataOrigin.UserPositionEvent> @NotNull Result commit(
            @NotNull ProfileKey key,
            @NotNull List<? extends OrderDelta<O>> deltas,
            @NotNull O origin,
            @NotNull UserOrdersStorage.StorageOp storageOp) {
        if (deltas.isEmpty()) {
            List<Order> committed = UserOrdersStorage.apply(key, storageOp);
            return new Result(committed, committed, Set.of(), Set.of(), List.of(), OrderResolutionAudit.newBatch());
        }

        Map<String, List<OrderDelta<O>>> byProduct = new LinkedHashMap<>();
        for (OrderDelta<O> delta : deltas) {
            byProduct.computeIfAbsent(delta.productId(), ignored -> new ArrayList<>()).add(delta);
        }

        var batches = new ArrayList<ProductBatch<O>>(byProduct.size());
        byProduct.forEach((productId, productDeltas) ->
                batches.add(new ProductBatch<>(productId, List.copyOf(productDeltas))));

        return commitBatches(key, batches, origin, storageOp);
    }

    /**
     * Applies only book and floor mutations for {@code batches} without touching storage or
     * running {@link FillInference} (used by floor-only screen passes).
     *
     * @return the set of product IDs whose book state changed.
     */
    public static <O extends BazaarDataOrigin.UserPositionEvent> @NotNull Set<String> commitBookOnly(
            @NotNull List<ProductBatch<O>> batches,
            @NotNull O origin) {
        var bookChangedProducts = new LinkedHashSet<String>();
        for (var batch : batches) {
            BookMutation<O> mutation = foldNominal(batch.deltas());
            boolean mutatedBook = !(mutation instanceof BookMutation.None)
                    && mutation.apply(batch.productId(), origin).changed();
            boolean raisedFloor = !(batch.floorMutation() instanceof BookMutation.None)
                    && batch.floorMutation().apply(batch.productId(), origin).changed();
            if (mutatedBook || raisedFloor) {
                bookChangedProducts.add(batch.productId());
            }
        }
        return Set.copyOf(bookChangedProducts);
    }

    /**
     * Commits per-product batches (each carrying {@link OrderDelta}s and an optional post-delta
     * {@link BookMutation.Floor}) for {@code key}, persisting {@code storageOp} and settling
     * any resulting book changes through {@link FillInference}.
     */
    public static <O extends BazaarDataOrigin.UserPositionEvent> @NotNull Result commitBatches(
            @NotNull ProfileKey key,
            @NotNull List<ProductBatch<O>> batches,
            @NotNull O origin,
            @NotNull UserOrdersStorage.StorageOp storageOp) {
        boolean anySettling = hasAnySettlingTruncation(batches);
        ImmutableListMultimap<String, Order> openAfterByProduct = anySettling
                ? Multimaps.index(projectOpenAfter(UserOrdersStorage.allKnown(), key, batches), Order::productId)
                : ImmutableListMultimap.of();

        var inferenceOutcomes = new ArrayList<BookMutation.MutationOutcome>();
        var bookChangedProducts = new LinkedHashSet<String>();

        for (var batch : batches) {
            BookMutation<O> mutation = anySettling
                    ? reconcileMutation(batch.productId(), batch.deltas(), openAfterByProduct.get(batch.productId()))
                    : foldNominal(batch.deltas());

            boolean hasNonNoneMutation = !(mutation instanceof BookMutation.None);
            BookMutation.MutationOutcome outcome = hasNonNoneMutation
                    ? mutation.apply(batch.productId(), origin)
                    : null;

            BookMutation.MutationOutcome floorOutcome = !(batch.floorMutation() instanceof BookMutation.None)
                    ? batch.floorMutation().apply(batch.productId(), origin)
                    : null;

            boolean mutatedBook = outcome != null && outcome.changed();
            boolean raisedFloor = floorOutcome != null && floorOutcome.changed();

            if (outcome != null && outcome.hasInferenceScope()) {
                inferenceOutcomes.add(outcome);
            }
            if (mutatedBook || raisedFloor) {
                bookChangedProducts.add(batch.productId());
            }
        }

        if (inferenceOutcomes.isEmpty()) {
            List<Order> committed = UserOrdersStorage.apply(key, storageOp);
            Set<String> changed = Set.copyOf(bookChangedProducts);
            return new Result(committed, committed, changed, changed, List.of(), OrderResolutionAudit.newBatch());
        }

        var applied = FillInference.applyAndSettle(key, inferenceOutcomes, origin, storageOp);
        List<Order> committed = applied.finalOrders(key);

        var allChanged = new LinkedHashSet<String>(bookChangedProducts);
        allChanged.addAll(applied.settled().changedProducts());

        return new Result(
                committed,
                applied.primaryOrders(),
                Set.copyOf(allChanged),
                Set.copyOf(bookChangedProducts),
                applied.settled().events(),
                applied.settled().auditBatch());
    }

    // ── Pure testable core ───────────────────────────────────────────────────

    /**
     * Rewrites {@code deltas}' book mutations for {@code productId}, folding point ops at any
     * {@link PriceGroup} touched by a settling truncated transition into a single atomic
     * {@link BookMutation.Reconcile}, and ordering all leaves in 4 canonical phases:
     * non-settling point ops → settling {@link BookMutation.Reconcile} → {@link BookMutation.Walk}
     * → {@link BookMutation.Floor}. Ordering {@code Reconcile} ahead of {@code Walk} ensures
     * {@code Reconcile} reads pre-walk book state and vacates exited levels before any
     * same-batch crossing {@code Walk} traverses them.
     */
    static <O extends BazaarDataOrigin.UserPositionEvent> @NotNull BookMutation<O> reconcileMutation(
            @NotNull String productId,
            @NotNull List<? extends OrderDelta<O>> deltas,
            @NotNull Collection<Order> allOpenAfter) {
        Map<PriceGroup, LevelAccumulator<O>> settling = null;

        for (var delta : deltas) {
            Transition transition = transitionOf(delta);
            if (transition == null || !isSettlingTruncation(transition.before(), transition.after())) {
                continue;
            }

            if (settling == null) settling = new LinkedHashMap<>();
            PriceGroup group = PriceGroup.of(transition.before());
            long nominalDecrement = sumDecrementsAt(delta.mutation(), group);
            int afterUnfilled = staysOnSameLevel(transition.before(), transition.after())
                    ? Math.max(0, transition.after().unfilledAmount())
                    : 0;

            UnitCount beforeUnfilled = transition.before().unfilled();
            long minDelta = (long) beforeUnfilled.min() - (nominalDecrement + afterUnfilled);
            long maxDelta = (long) beforeUnfilled.max() - (nominalDecrement + afterUnfilled);

            settling.computeIfAbsent(group, ignored -> new LevelAccumulator<>()).addEnvelope(minDelta, maxDelta);
        }

        if (settling == null) {
            return foldNominal(deltas);
        }

        var pointOps = new ArrayList<BookMutation<O>>();
        var postPointOps = new ArrayList<BookMutation<O>>();
        var floorOps = new ArrayList<BookMutation<O>>();
        for (var delta : deltas) {
            collectLeaves(delta.mutation(), settling, pointOps, postPointOps, floorOps);
        }

        var ordered = new ArrayList<BookMutation<O>>(pointOps.size() + settling.size() + postPointOps.size() + floorOps.size());
        ordered.addAll(pointOps);

        for (var entry : settling.entrySet()) {
            PriceGroup group = entry.getKey();
            LevelAccumulator<O> acc = entry.getValue();
            PriceLevel.Occupancy target = occupancyAt(allOpenAfter, productId, group);

            ordered.add(BookMutation.reconcile(
                    group.type(),
                    group.price(),
                    acc.netVolumeDelta,
                    acc.netCountDelta,
                    target,
                    new BookMutation.Reconcile.ResidualBounds(acc.minResidual, acc.maxResidual),
                    acc.fallback,
                    acc.attributedOrders));
        }

        ordered.addAll(postPointOps);
        ordered.addAll(floorOps);

        return BookMutation.all(ordered);
    }

    /**
     * Projects every profile's post-transition open orders from {@code allKnown} and {@code batches}
     * without re-invoking {@link UserOrdersStorage.StorageOp}.
     */
    static <O extends BazaarDataOrigin.UserPositionEvent> @NotNull List<Order> projectOpenAfter(
            @NotNull Map<ProfileKey, List<Order>> allKnown,
            @NotNull ProfileKey activeKey,
            @NotNull List<ProductBatch<O>> batches) {
        var replacedById = new HashMap<UUID, Order>();
        var added = new ArrayList<Order>();

        for (var batch : batches) {
            for (var delta : batch.deltas()) {
                switch (delta) {
                    case OrderDelta.Place<?> place -> added.add(place.order());
                    case OrderDelta.Update<?> update -> replacedById.put(update.before().id(), update.after());
                    case OrderDelta.Evict<?> evict -> replacedById.put(evict.before().id(), evict.after());
                    case OrderDelta.Swap<?> swap -> {
                        replacedById.put(swap.buyBefore().id(), swap.buyAfter());
                        added.add(swap.newSell());
                    }
                }
            }
        }

        var open = new ArrayList<Order>();
        for (var entry : allKnown.entrySet()) {
            boolean isActive = entry.getKey().equals(activeKey);
            for (Order order : entry.getValue()) {
                Order resolved = isActive ? replacedById.getOrDefault(order.id(), order) : order;
                if (resolved.isOpen()) open.add(resolved);
            }
        }
        for (Order order : added) {
            if (order.isOpen()) open.add(order);
        }

        return open;
    }

    static boolean isSettlingTruncation(@NotNull Order before, @NotNull Order after) {
        if (!before.isOpen() || !before.hasKnownPrice() || before.unfilled().isExact()) {
            return false;
        }

        return !staysOnSameLevel(before, after) || after.unfilled().isExact();
    }

    static boolean staysOnSameLevel(@NotNull Order before, @NotNull Order after) {
        return after.isOpen()
                && before.hasKnownPrice()
                && after.hasKnownPrice()
                && Double.compare(before.pricePerItem(), after.pricePerItem()) == 0;
    }

    // ── Private helpers ──────────────────────────────────────────────────────

    private record Transition(@NotNull Order before, @NotNull Order after) {}

    private static @Nullable Transition transitionOf(@NotNull OrderDelta<?> delta) {
        return switch (delta) {
            case OrderDelta.Update<?> u -> new Transition(u.before(), u.after());
            case OrderDelta.Evict<?> e -> new Transition(e.before(), e.after());
            default -> null;
        };
    }

    private static <O extends BazaarDataOrigin.UserPositionEvent> boolean hasAnySettlingTruncation(
            @NotNull List<ProductBatch<O>> batches) {
        for (var batch : batches) {
            for (var delta : batch.deltas()) {
                Transition t = transitionOf(delta);
                if (t != null && isSettlingTruncation(t.before(), t.after())) return true;
            }
        }
        return false;
    }

    private static <O extends BazaarDataOrigin.UserPositionEvent> @NotNull BookMutation<O> foldNominal(
            @NotNull List<? extends OrderDelta<O>> deltas) {
        var mutations = new ArrayList<BookMutation<O>>(deltas.size());
        for (var delta : deltas) {
            mutations.add(delta.mutation());
        }
        return BookMutation.all(mutations);
    }

    private static long sumDecrementsAt(@NotNull BookMutation<?> mutation, @NotNull PriceGroup target) {
        return switch (mutation) {
            case BookMutation.Decrement<?> dec ->
                    new PriceGroup(dec.type(), dec.price()).equals(target) ? dec.amount() : 0L;
            case BookMutation.Compound<?> compound -> {
                long sum = 0L;
                for (var part : compound.mutations()) sum += sumDecrementsAt(part, target);
                yield sum;
            }
            default -> 0L;
        };
    }

    private static <O extends BazaarDataOrigin.UserPositionEvent> void collectLeaves(
            @NotNull BookMutation<O> mutation,
            @NotNull Map<PriceGroup, LevelAccumulator<O>> settling,
            @NotNull List<BookMutation<O>> pointOps,
            @NotNull List<BookMutation<O>> postPointOps,
            @NotNull List<BookMutation<O>> floorOps) {
        switch (mutation) {
            case BookMutation.None<O> ignored -> {}
            case BookMutation.Compound<O> compound -> {
                for (var part : compound.mutations()) {
                    collectLeaves(part, settling, pointOps, postPointOps, floorOps);
                }
            }
            case BookMutation.Place<O> place -> {
                var acc = settling.get(new PriceGroup(place.type(), place.price()));
                if (acc != null) {
                    acc.addPlace(place);
                } else {
                    pointOps.add(place);
                }
            }
            case BookMutation.Decrement<O> dec -> {
                var acc = settling.get(new PriceGroup(dec.type(), dec.price()));
                if (acc != null) {
                    acc.addDecrement(dec);
                } else {
                    pointOps.add(dec);
                }
            }
            case BookMutation.Floor<O> floor -> floorOps.add(floor);
            case BookMutation.Walk<O> walk -> postPointOps.add(walk);
            case BookMutation.Reconcile<O> reconcile -> postPointOps.add(reconcile);
            default -> postPointOps.add(mutation);
        }
    }

    private static @NotNull PriceLevel.Occupancy occupancyAt(
            @NotNull Collection<Order> openOrders,
            @NotNull String productId,
            @NotNull PriceGroup group) {
        return openOrders.stream()
                .filter(Order::isOpen)
                .filter(Order::hasKnownPrice)
                .filter(order -> order.productId().equals(productId))
                .filter(order -> PriceGroup.of(order).equals(group))
                .collect(PriceLevel.Occupancy.summing(Order::occupancy));
    }

    private static final class LevelAccumulator<O extends BazaarDataOrigin.UserPositionEvent> {
        long netVolumeDelta;
        int netCountDelta;
        long minResidual;
        long maxResidual;
        BookMutation<O> fallback = BookMutation.none();
        final Set<UUID> attributedOrders = new LinkedHashSet<>();

        void addEnvelope(long minDelta, long maxDelta) {
            minResidual += minDelta;
            maxResidual += maxDelta;
        }

        void addPlace(@NotNull BookMutation.Place<O> place) {
            netVolumeDelta += place.amount();
            netCountDelta += 1;
            fallback = fallback.then(place);
        }

        void addDecrement(@NotNull BookMutation.Decrement<O> dec) {
            netVolumeDelta -= dec.amount();
            if (dec.terminal()) netCountDelta -= 1;
            fallback = fallback.then(dec);
            if (dec.cause() instanceof BookMutation.Decrement.Cause.Fill(var orderId) && dec.amount() > 0) {
                attributedOrders.add(orderId);
            }
        }
    }
}
