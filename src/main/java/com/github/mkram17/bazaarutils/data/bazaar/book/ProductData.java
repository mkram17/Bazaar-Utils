package com.github.mkram17.bazaarutils.data.bazaar.book;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.query.ProductBook;
import com.github.mkram17.bazaarutils.utils.ImmutableDoubleSortedMap;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;

import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ImmutableSortedMap;
import it.unimi.dsi.fastutil.doubles.Double2ObjectRBTreeMap;
import it.unimi.dsi.fastutil.doubles.DoubleComparator;
import it.unimi.dsi.fastutil.doubles.DoubleComparators;
import it.unimi.dsi.fastutil.doubles.DoubleOpenHashSet;
import it.unimi.dsi.fastutil.doubles.DoubleSet;
import it.unimi.dsi.fastutil.doubles.DoubleSets;
import lombok.Getter;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A product's order book: ask and bid price levels, each held as two
 * independently written layers reconciled together into a precomputed
 * {@code tradable} view on every atomic snapshot publication.
 *
 * <p>{@code base} is fed exclusively by market-wide reads —
 * {@link BazaarDataOrigin.Snapshot} polls — and replaced wholesale, price by
 * price, as fresher ones arrive. {@code overlay} is fed exclusively by the
 * player's own confirmed activity — placing, filling, cancelling, and the
 * floors screen reconciliation asserts — and is never overwritten by a
 * market read directly. Every read merges the two through
 * {@link LevelReconciliation#prevailing}, which in turn defers to
 * {@link BazaarDataOrigin.Snapshot#outranks} to decide, for a given price,
 * whose account currently holds.
 *
 * <p>{@link #book} and {@link #entryAt} are the structural reads: the full
 * {@link LevelReconciliation} at a price, including entries overlay is
 * holding purely to confirm a price is empty. {@link #tradableLevels}
 * reduces that down to what almost every caller actually wants — plain
 * {@link PriceLevel}s, kept only where real volume remains.
 *
 * <p>All state lives in a single immutable {@link Snapshot} published via
 * {@link AtomicReference} CAS, giving wait-free tear-free reads across both
 * sides. Orientation: asks ascending, so {@code firstDoubleKey()} is the lowest
 * ask; bids descending, so {@code firstDoubleKey()} is the highest bid.
 */
@NullMarked
public final class ProductData implements ProductInfo {
    /**
     * Per-side aggregate statistics from Hypixel's {@code quick_status} payload.
     *
     * <p>Unlike {@link PriceLevel} summaries (capped at 30 levels), {@code totalVolume}
     * and {@code totalOrders} span the entire server-side book, while {@code weightedPrice}
     * is Hypixel's top-2% volume-weighted price and {@code movingWeek} is the 7-day rolling
     * traded volume on this side.
     */
    public record Summary(
            double weightedPrice,
            long totalVolume,
            long movingWeek,
            long totalOrders,
            BazaarDataOrigin.ApiSnapshot origin
    ) {
        public double dailyVolume() {
            return movingWeek / 7.0;
        }

        public double hourlyVolume() {
            return movingWeek / 168.0;
        }

        public OptionalDouble dailyNotional() {
            return weightedPrice > 0.0
                    ? OptionalDouble.of(dailyVolume() * weightedPrice)
                    : OptionalDouble.empty();
        }

        public OptionalDouble weeklyNotional() {
            return weightedPrice > 0.0
                    ? OptionalDouble.of(movingWeek * weightedPrice)
                    : OptionalDouble.empty();
        }

        /** Full-book resting depth measured in days of normal flow on this side. */
        public OptionalDouble daysOfDepth() {
            return movingWeek > 0L
                    ? OptionalDouble.of(totalVolume / dailyVolume())
                    : OptionalDouble.empty();
        }

        /** Trade size expressed as a fraction of one day's normal flow on this side. */
        public OptionalDouble shareOfDailyFlow(long volume) {
            return movingWeek > 0L
                    ? OptionalDouble.of(volume / dailyVolume())
                    : OptionalDouble.empty();
        }

        boolean sameMetrics(Summary other) {
            return Double.compare(weightedPrice, other.weightedPrice) == 0
                    && totalVolume == other.totalVolume
                    && movingWeek == other.movingWeek
                    && totalOrders == other.totalOrders;
        }
    }

    @Getter
    private final String productId;

    private final AtomicReference<Snapshot> snapshotRef = new AtomicReference<>(Snapshot.EMPTY);

    /** Cached live {@link ProductBook} handle over this product's order book. */
    @Getter
    private final ProductBook bookView = new ProductBook(this);

    public ProductData(String productId) {
        this.productId = productId;
    }

    /** Monotonic version counter that advances whenever the reconciled tradable book changes. */
    public long bookVersion() {
        return snapshotRef.get().bookVersion();
    }

    /** Tear-free two-sided snapshot from a single volatile load. */
    public Snapshot snapshot() {
        return snapshotRef.get();
    }

    /** Tear-free single-side snapshot from a single volatile load. */
    public Side snapshot(PriceType type) {
        return snapshotRef.get().side(type);
    }

    public ImmutableSortedMap<Double, LevelReconciliation> book(PriceType type) {
        return snapshot(type).book();
    }

    /** The single-price form of {@link #book} — the reconciliation at exactly {@code price}, if either layer has one. */
    public Optional<LevelReconciliation> entryAt(PriceType type, double price) {
        return snapshot(type).entryAt(price);
    }

    /** Returns {@link #book}'s prevailing level at every price, kept only where it still carries real volume. */
    public ImmutableSortedMap<Double, PriceLevel<?>> tradableLevels(PriceType type) {
        return snapshot(type).tradable().toImmutableSortedMap();
    }

    /** Wait-free read of the latest {@code quick_status} aggregate for {@code type}, or {@code null} if unseen. */
    public @Nullable Summary summary(PriceType type) {
        return snapshotRef.get().side(type).summary();
    }

    /** Wait-free epoch-ms timestamp of the most recent observation or write on {@code type}, or {@code -1} if never touched. */
    public long lastUpdatedAt(PriceType type) {
        return snapshot(type).lastUpdatedAt();
    }

    /** Wait-free epoch-ms timestamp of the most recent accepted market snapshot read on {@code type}, or {@code -1} if never read. */
    public long lastSnapshotAt(PriceType type) {
        return snapshot(type).lastSnapshotAt();
    }

    /** Splices a market read into base without updating {@link Summary}. */
    public <O extends BazaarDataOrigin.Snapshot> SpliceResult apply(
            PriceType type,
            List<PriceLevel<O>> incoming,
            O origin,
            BookCoverage coverage) {
        return apply(type, incoming, origin, coverage, null);
    }

    /**
     * Splices a market read into base (and atomically refreshes {@link Summary} when provided),
     * retires superseded overlays, and evicts whatever unmentioned prices this read's coverage
     * proves absent.
     */
    public <O extends BazaarDataOrigin.Snapshot> SpliceResult apply(
            PriceType type,
            List<PriceLevel<O>> incoming,
            O origin,
            BookCoverage coverage,
            @Nullable Summary incomingSummary) {
        while (true) {
            Snapshot current = snapshotRef.get();

            var spliced = current.side(type).apply(type, incoming, origin, coverage, incomingSummary);
            var result = spliced.result();
            if (snapshotRef.compareAndSet(current, current.with(type, spliced.side(), result.bookChanged()))) {
                return result;
            }
        }
    }

    /**
     * Atomically splices a two-sided {@link ProductSnapshot} (asks, bids, both summaries, and
     * overlay retirement on both sides) in a single CAS.
     */
    public <O extends BazaarDataOrigin.Snapshot> SpliceResult apply(
            ProductSnapshot<O> snapshot,
            O origin,
            BookCoverage askCoverage,
            BookCoverage bidCoverage) {
        while (true) {
            Snapshot current = snapshotRef.get();

            var asks = current.asks().apply(PriceType.INSTABUY, snapshot.askLevels(), origin, askCoverage, snapshot.askSummary());
            var bids = current.bids().apply(PriceType.INSTASELL, snapshot.bidLevels(), origin, bidCoverage, snapshot.bidSummary());

            boolean bookChanged = asks.result().bookChanged() || bids.result().bookChanged();
            boolean summaryChanged = asks.result().summaryChanged() || bids.result().summaryChanged();

            if (snapshotRef.compareAndSet(current, current.withBoth(asks.side(), bids.side(), bookChanged))) {
                return new SpliceResult(
                        bookChanged,
                        summaryChanged,
                        asks.result().snapshotAccepted() || bids.result().snapshotAccepted(),
                        asks.result().effectiveAskCoverage(),
                        bids.result().effectiveBidCoverage());
            }
        }
    }

    /**
     * Atomically evaluates {@code op} against the prevailing level at {@code price} on {@code type}'s
     * side and, when {@code op} returns a non-null occupancy that differs from the seed, writes it
     * into overlay under {@code origin}. Never touches base.
     */
    public OverlayOutcome updateOverlay(
            PriceType type,
            double price,
            OverlayOp op,
            BazaarDataOrigin.UserPositionEvent origin) {
        while (true) {
            Snapshot current = snapshotRef.get();
            Side side = current.side(type);

            var nextOverlay = side.overlay().toMutable();

            var outcome = side.applyOverlay(nextOverlay, price, op, origin);
            if (outcome != OverlayOutcome.CHANGED) return outcome;

            if (snapshotRef.compareAndSet(current, current.withOverlay(type, nextOverlay, origin.timestamp()))) {
                return OverlayOutcome.CHANGED;
            }
        }
    }

    /**
     * Atomically evaluates each {@code (price, op)} entry in {@code ops} against overlay in a
     * single CAS. Never touches base.
     *
     * @return {@code true} if at least one price level changed.
     */
    public boolean updateOverlay(
            PriceType type,
            Map<Double, ? extends OverlayOp> ops,
            BazaarDataOrigin.UserPositionEvent origin) {
        if (ops.isEmpty()) return false;

        while (true) {
            Snapshot current = snapshotRef.get();
            Side side = current.side(type);

            var nextOverlay = side.overlay().toMutable();

            boolean changed = false;
            for (var entry : ops.entrySet()) {
                if (side.applyOverlay(nextOverlay, entry.getKey(), entry.getValue(), origin) == OverlayOutcome.CHANGED) {
                    changed = true;
                }
            }

            if (!changed) return false;

            if (snapshotRef.compareAndSet(current, current.withOverlay(type, nextOverlay, origin.timestamp()))) {
                return true;
            }
        }
    }

    /**
     * Walks this side's tradable book in price order, decrementing each level {@code op} admits.
     *
     * @return the exact set of prices whose overlay changed, or empty if no level was mutated.
     */
    public ImmutableSet<Double> walk(PriceType type, WalkOp op, BazaarDataOrigin.UserPositionEvent origin) {
        if (op.budget() <= 0L) return ImmutableSet.of();

        while (true) {
            Snapshot current = snapshotRef.get();
            Side side = current.side(type);
            if (side.tradable().isEmpty()) return ImmutableSet.of();

            var nextOverlay = side.overlay().toMutable();

            long remaining = op.budget();
            ImmutableSet.Builder<Double> mutated = null;
            for (var level : side.tradable().valuesList()) {
                if (remaining <= 0L) break;

                double price = level.pricePerUnit();
                if (!op.scope().covers(type, price)) break;

                long taking = Math.min(remaining, level.totalVolume());
                if (side.applyOverlay(nextOverlay, price, OverlayOp.decrement(taking, false), origin) == OverlayOutcome.CHANGED) {
                    if (mutated == null) {
                        mutated = ImmutableSet.builder();
                    }

                    mutated.add(price);
                }

                remaining -= taking;
            }

            if (mutated == null) return ImmutableSet.of();

            if (snapshotRef.compareAndSet(current, current.withOverlay(type, nextOverlay, origin.timestamp()))) {
                return mutated.build();
            }
        }
    }

    /**
     * Immutable state of one side of the book — asks or bids — holding its raw layers
     * ({@code base}, {@code overlay}), its pre-reconciled {@code tradable} view, and its
     * latest {@link Summary}.
     */
    public record Side(
            ImmutableDoubleSortedMap<PriceLevel<? extends BazaarDataOrigin.Snapshot>> base,
            ImmutableDoubleSortedMap<PriceLevel<? extends BazaarDataOrigin.UserPositionEvent>> overlay,
            ImmutableDoubleSortedMap<PriceLevel<?>> tradable,
            @Nullable Summary summary,
            long lastUpdatedAt,
            long lastSnapshotAt
    ) {
        private record Spliced(Side side, SpliceResult result) {}

        @SuppressWarnings("unchecked")
        static Side empty(PriceType type) {
            DoubleComparator order = type == PriceType.INSTABUY
                    ? DoubleComparators.NATURAL_COMPARATOR
                    : DoubleComparators.OPPOSITE_COMPARATOR;

            ImmutableDoubleSortedMap<PriceLevel<? extends BazaarDataOrigin.Snapshot>> emptyBase =
                    ImmutableDoubleSortedMap.empty(order);

            ImmutableDoubleSortedMap<PriceLevel<? extends BazaarDataOrigin.UserPositionEvent>> emptyOverlay =
                    ImmutableDoubleSortedMap.empty(order);

            ImmutableDoubleSortedMap<PriceLevel<?>> emptyTradable =
                    (ImmutableDoubleSortedMap<PriceLevel<?>>) (ImmutableDoubleSortedMap<?>) emptyBase;

            return new Side(emptyBase, emptyOverlay, emptyTradable, null, -1L, -1L);
        }

        public @Nullable PriceLevel<?> best() {
            return tradable.firstValue();
        }

        Optional<LevelReconciliation> entryAt(double price) {
            var base = this.base.get(price);
            var overlay = this.overlay.get(price);

            return (base == null && overlay == null) ? Optional.empty() : Optional.of(new LevelReconciliation(price, base, overlay));
        }

        ImmutableSortedMap<Double, LevelReconciliation> book() {
            Comparator<Double> boxedOrder = base.comparator() == DoubleComparators.OPPOSITE_COMPARATOR
                    ? Comparator.reverseOrder()
                    : Comparator.naturalOrder();

            if (base.isEmpty() && overlay.isEmpty()) {
                return ImmutableSortedMap.<Double, LevelReconciliation>orderedBy(boxedOrder).build();
            }

            var builder = new ImmutableSortedMap.Builder<Double, LevelReconciliation>(boxedOrder);
            for (var baseLevel : base.valuesList()) {
                double price = baseLevel.pricePerUnit();

                builder.put(price, new LevelReconciliation(price, baseLevel, overlay.get(price)));
            }

            for (var overlayLevel : overlay.valuesList()) {
                double price = overlayLevel.pricePerUnit();
                if (!base.containsKey(price)) {
                    builder.put(price, new LevelReconciliation(price, null, overlayLevel));
                }
            }

            return builder.buildOrThrow();
        }

        /**
         * Splices a market read into base (and refreshes {@link #summary} when provided),
         * retires any overlay entries the fresh base value now permanently outranks, and removes
         * whatever unmentioned prices this read's coverage proves no longer exist.
         */
        <O extends BazaarDataOrigin.Snapshot> Spliced apply(
                PriceType type,
                List<PriceLevel<O>> incoming,
                O origin,
                BookCoverage coverage,
                @Nullable Summary incomingSummary) {
            Summary nextSummary = summary;

            boolean summaryAccepted = false;
            boolean summaryChanged = false;
            if (incomingSummary != null && (nextSummary == null || incomingSummary.origin().outranks(nextSummary.origin()))) {
                summaryChanged = nextSummary == null || !nextSummary.sameMetrics(incomingSummary);
                nextSummary = incomingSummary;
                summaryAccepted = true;
            }

            var nextBaseMap = base.toMutable();
            Double2ObjectRBTreeMap<PriceLevel<? extends BazaarDataOrigin.UserPositionEvent>> nextOverlayMap = null;
            boolean baseChanged = false;
            boolean overlayChanged = false;
            boolean anyLevelAccepted = false;
            boolean anyBaseRejected = false;

            // 1. Supersession & inline housekeeping — advance base whenever provenance
            //    improves (even when substance agrees, so stale overlays can eventually retire).
            for (PriceLevel<O> next : incoming) {
                double price = next.pricePerUnit();
                var prevBase = nextBaseMap.get(price);
                if (prevBase == null || next.origin().canAdvance(prevBase.origin())) {
                    nextBaseMap.put(price, next);
                    anyLevelAccepted = true;
                    baseChanged = true;

                    var prevOverlay = nextOverlayMap != null ? nextOverlayMap.get(price) : overlay.get(price);
                    if (prevOverlay != null && LevelReconciliation.prevailing(next, prevOverlay) == next) {
                        if (nextOverlayMap == null) {
                            nextOverlayMap = overlay.toMutable();
                        }

                        nextOverlayMap.remove(price);
                        overlayChanged = true;
                    }
                } else if (!next.origin().outranks(prevBase.origin())) {
                    anyBaseRejected = true;
                }
            }

            // 2. Absence — evict unmentioned prices wherever this read's authority reaches.
            DoubleSet incomingPrices = DoubleSets.EMPTY_SET;
            if (!(coverage instanceof BookCoverage.None) && (!base.isEmpty() || !overlay.isEmpty())) {
                if (!incoming.isEmpty()) {
                    var set = new DoubleOpenHashSet(incoming.size());

                    for (PriceLevel<O> next : incoming) {
                        set.add(next.pricePerUnit());
                    }

                    incomingPrices = set;
                }

                if (!base.isEmpty()) {
                    var it = nextBaseMap.double2ObjectEntrySet().iterator();
                    while (it.hasNext()) {
                        var entry = it.next();
                        double price = entry.getDoubleKey();
                        if (!coverage.covers(type, price)) break;
                        if (incomingPrices.contains(price)) continue;

                        if (origin.outranks(entry.getValue().origin())) {
                            it.remove();
                            anyLevelAccepted = true;
                            baseChanged = true;
                        } else {
                            anyBaseRejected = true;
                        }
                    }
                }
            }

            boolean snapshotAccepted = anyLevelAccepted || !anyBaseRejected;
            BookCoverage effectiveCoverage = !anyBaseRejected ? coverage : BookCoverage.NONE;
            if (!(effectiveCoverage instanceof BookCoverage.None) && !overlay.isEmpty()) {
                for (var ovLevel : overlay.valuesList()) {
                    double price = ovLevel.pricePerUnit();
                    if (!effectiveCoverage.covers(type, price)) break;
                    if (incomingPrices.contains(price) || nextBaseMap.containsKey(price)) continue;

                    if (origin.outranks(ovLevel.origin())) {
                        if (nextOverlayMap == null) {
                            nextOverlayMap = overlay.toMutable();
                        }

                        if (nextOverlayMap.remove(price) != null) {
                            overlayChanged = true;
                        }
                    }
                }
            }

            var nextBase = baseChanged
                    ? ImmutableDoubleSortedMap.copyOfSorted(nextBaseMap)
                    : base;
            var nextOverlay = overlayChanged && nextOverlayMap != null
                    ? ImmutableDoubleSortedMap.copyOfSorted(nextOverlayMap)
                    : overlay;
            var nextTradable = (baseChanged || overlayChanged) ? reconcile(nextBase, nextOverlay) : tradable;
            boolean bookChanged = (baseChanged || overlayChanged) && !sameTradable(tradable, nextTradable);

            long nextUpdatedAt = lastUpdatedAt;
            if (baseChanged || overlayChanged || summaryAccepted
                    || (base.isEmpty() && overlay.isEmpty() && snapshotAccepted)) {
                nextUpdatedAt = Math.max(nextUpdatedAt, origin.timestamp());
            }

            long nextSnapshotAt = snapshotAccepted
                    ? Math.max(lastSnapshotAt, origin.timestamp())
                    : lastSnapshotAt;

            Side nextSide = new Side(nextBase, nextOverlay, nextTradable, nextSummary, nextUpdatedAt, nextSnapshotAt);
            SpliceResult result = new SpliceResult(
                    bookChanged,
                    summaryChanged,
                    snapshotAccepted,
                    type == PriceType.INSTABUY ? effectiveCoverage : BookCoverage.NONE,
                    type == PriceType.INSTASELL ? effectiveCoverage : BookCoverage.NONE);

            return new Spliced(nextSide, result);
        }

        /**
         * Single overlay write primitive shared by {@link ProductData#updateOverlay} and
         * {@link ProductData#walk}: enforces overlay-to-overlay and base-to-overlay provenance
         * ordering, seeds from {@link LevelReconciliation#prevailing}, normalizes zero-volume
         * results into vacated tombstones, and elides no-op writes.
         */
        OverlayOutcome applyOverlay(
                Double2ObjectRBTreeMap<PriceLevel<? extends BazaarDataOrigin.UserPositionEvent>> nextOverlay,
                double price,
                OverlayOp op,
                BazaarDataOrigin.UserPositionEvent origin) {
            var priorOverlay = nextOverlay.get(price);
            if (priorOverlay != null && !origin.outranks(priorOverlay.origin())) {
                return OverlayOutcome.UNCHANGED;
            }

            var baseLevel = base.get(price);
            if (baseLevel != null && baseLevel.origin().outranks(origin)) {
                return OverlayOutcome.UNCHANGED;
            }

            var seed = LevelReconciliation.prevailing(baseLevel, priorOverlay);
            PriceLevel.Occupancy next = op.resolve(seed);
            if (next == null) {
                return OverlayOutcome.DECLINED;
            }

            PriceLevel.Occupancy target = next.hasVolume()
                    ? PriceLevel.Occupancy.of(next.totalVolume(), next.orderCount())
                    : PriceLevel.Occupancy.EMPTY;

            if (seed == null
                    ? !target.hasVolume()
                    : (seed.totalVolume() == target.totalVolume() && seed.orderCount() == target.orderCount())) {
                return OverlayOutcome.UNCHANGED;
            }

            nextOverlay.put(price, PriceLevel.of(price, target, origin));

            return OverlayOutcome.CHANGED;
        }

        /** Reconciles base and overlay into the tradable view, aliasing base zero-copy when overlay is empty and all liquid. */
        @SuppressWarnings("unchecked")
        static ImmutableDoubleSortedMap<PriceLevel<?>> reconcile(
                ImmutableDoubleSortedMap<PriceLevel<? extends BazaarDataOrigin.Snapshot>> base,
                ImmutableDoubleSortedMap<PriceLevel<? extends BazaarDataOrigin.UserPositionEvent>> overlay) {
            DoubleComparator order = base.comparator();
            if (overlay.isEmpty()) {
                boolean allLiquid = true;
                for (var level : base.valuesList()) {
                    if (!level.hasLiquidity()) {
                        allLiquid = false;
                        break;
                    }
                }

                if (allLiquid) {
                    return (ImmutableDoubleSortedMap<PriceLevel<?>>) (ImmutableDoubleSortedMap<?>) base;
                }

                var filtered = new Double2ObjectRBTreeMap<PriceLevel<?>>(order);
                for (var level : base.valuesList()) {
                    if (level.hasLiquidity()) {
                        filtered.put(level.pricePerUnit(), level);
                    }
                }

                return ImmutableDoubleSortedMap.copyOfSorted(filtered);
            }

            var merged = new Double2ObjectRBTreeMap<PriceLevel<?>>(order);
            for (var baseLevel : base.valuesList()) {
                double price = baseLevel.pricePerUnit();
                var prevailing = PriceLevel.tradableOrNull(LevelReconciliation.prevailing(baseLevel, overlay.get(price)));
                if (prevailing != null) {
                    merged.put(price, prevailing);
                }
            }

            for (var ovLevel : overlay.valuesList()) {
                double price = ovLevel.pricePerUnit();
                if (base.containsKey(price)) continue;
                var prevailing = PriceLevel.tradableOrNull(ovLevel);
                if (prevailing != null) {
                    merged.put(price, prevailing);
                }
            }

            return ImmutableDoubleSortedMap.copyOfSorted(merged);
        }

        static boolean sameTradable(
                ImmutableDoubleSortedMap<PriceLevel<?>> left,
                ImmutableDoubleSortedMap<PriceLevel<?>> right) {
            if (left == right) return true;
            if (left.size() != right.size()) return false;

            var leftValues = left.valuesList();
            var rightValues = right.valuesList();
            for (int i = 0; i < leftValues.size(); i++) {
                var a = leftValues.get(i);
                var b = rightValues.get(i);
                if (Double.compare(a.pricePerUnit(), b.pricePerUnit()) != 0
                        || !PriceLevel.sameTradableState(a, b)) {
                    return false;
                }
            }

            return true;
        }
    }

    /** Immutable two-sided order book snapshot published atomically via {@link AtomicReference}. */
    public record Snapshot(
            Side asks,
            Side bids,
            long bookVersion
    ) {
        static final Snapshot EMPTY = new Snapshot(
                Side.empty(PriceType.INSTABUY),
                Side.empty(PriceType.INSTASELL),
                0L);

        public Side side(PriceType type) {
            return type == PriceType.INSTABUY ? asks : bids;
        }

        public long lastUpdatedAt() {
            return Math.max(asks.lastUpdatedAt(), bids.lastUpdatedAt());
        }

        public long lastSnapshotAt() {
            return Math.max(asks.lastSnapshotAt(), bids.lastSnapshotAt());
        }

        Snapshot with(PriceType type, Side nextSide, boolean bookChanged) {
            long nextVersion = bookChanged ? bookVersion + 1L : bookVersion;
            return type == PriceType.INSTABUY
                    ? new Snapshot(nextSide, bids, nextVersion)
                    : new Snapshot(asks, nextSide, nextVersion);
        }

        Snapshot withBoth(Side nextAsks, Side nextBids, boolean bookChanged) {
            long nextVersion = bookChanged ? bookVersion + 1L : bookVersion;
            return new Snapshot(nextAsks, nextBids, nextVersion);
        }

        Snapshot withOverlay(
                PriceType type,
                Double2ObjectRBTreeMap<PriceLevel<? extends BazaarDataOrigin.UserPositionEvent>> nextOverlayMap,
                long timestamp) {
            Side current = side(type);
            var nextOverlay = ImmutableDoubleSortedMap.<PriceLevel<? extends BazaarDataOrigin.UserPositionEvent>>copyOfSorted(nextOverlayMap);
            var nextTradable = Side.reconcile(current.base(), nextOverlay);
            boolean bookChanged = !Side.sameTradable(current.tradable(), nextTradable);
            Side nextSide = new Side(
                    current.base(),
                    nextOverlay,
                    nextTradable,
                    current.summary(),
                    Math.max(current.lastUpdatedAt(), timestamp),
                    current.lastSnapshotAt());

            return with(type, nextSide, bookChanged);
        }
    }

    /** Typed outcome of a lock-free snapshot splice against {@link ProductData}. */
    public record SpliceResult(
            boolean bookChanged,
            boolean summaryChanged,
            boolean snapshotAccepted,
            BookCoverage effectiveAskCoverage,
            BookCoverage effectiveBidCoverage
    ) {
        public BookCoverage effectiveCoverage(PriceType type) {
            return type == PriceType.INSTABUY ? effectiveAskCoverage : effectiveBidCoverage;
        }
    }

    /** Outcome of an atomic single-price {@link OverlayOp} against overlay. */
    public enum OverlayOutcome {
        /** Policy accepted and wrote a new overlay level (or vacated tombstone). */
        CHANGED,
        /** Policy accepted (or was outranked by a fresher overlay) with no state change needed. */
        UNCHANGED,
        /** Policy declined the current seed level — no write occurred and caller may fall back. */
        DECLINED
    }

    /**
     * Single-price overlay transformation policy — the point-level counterpart to {@link WalkOp}.
     * Given the prevailing {@link PriceLevel} at a price (or {@code null} when absent), returns
     * the target {@link PriceLevel.Occupancy} to stamp into overlay, or {@code null} to decline
     * without mutating.
     */
    @FunctionalInterface
    public interface OverlayOp {
        PriceLevel.@Nullable Occupancy resolve(@Nullable PriceLevel<?> seed);

        /**
         * Optimistically increments — or creates — a level when an order is placed. Treats a
         * vacated tombstone ({@code totalVolume == 0}) as empty so placing into a vacated price
         * produces a fresh single-order level.
         */
        static OverlayOp place(long amount) {
            if (amount <= 0L) return seed -> null;
            var added = PriceLevel.Occupancy.of(amount, 1);

            return seed -> (seed != null && seed.hasLiquidity())
                    ? seed.occupancy().plus(added)
                    : added;
        }

        /**
         * Decrements volume from a live level, optionally removing one order on a terminal
         * transition (completing fill, cancel, expiry). Declines when the level is absent or
         * already vacated.
         */
        static OverlayOp decrement(long amount, boolean terminal) {
            if (amount <= 0L) return seed -> null;
            var removed = PriceLevel.Occupancy.of(amount, terminal ? 1 : 0);

            return seed -> (seed == null || !seed.hasLiquidity())
                    ? null
                    : seed.occupancy().monus(removed);
        }

        /**
         * Raises a level's occupancy to at least {@code floor} without ever lowering it.
         * Declines when {@code floor} carries no volume.
         */
        static OverlayOp floor(PriceLevel.Occupancy floor) {
            if (!floor.hasVolume()) return seed -> null;
            return seed -> (seed == null ? PriceLevel.Occupancy.EMPTY : seed.occupancy()).join(floor);
        }
    }

    /**
     * One walk's policy: the {@link BookCoverage} region of prices it may consume from and the
     * total volume {@code budget} it may take ({@link Long#MAX_VALUE} for an unbounded drain).
     */
    public record WalkOp(BookCoverage scope, long budget) {
        /**
         * Eviction coverage authorized by this walk: {@link #scope} for unbounded drains, or
         * {@link BookCoverage#NONE} for volume-capped walks so bounded consumption never claims
         * absence past its budget.
         */
        public BookCoverage evictionCoverage() {
            return budget == Long.MAX_VALUE ? scope : BookCoverage.NONE;
        }

        /** Unbounded-price consumption up to {@code volume} total — the instant-deal case. */
        public static WalkOp upTo(long volume) {
            return new WalkOp(BookCoverage.FULL, volume);
        }

        /** Consumption up to {@code volume}, never past {@code priceLimit} — the order-placement crossing case. */
        public static WalkOp upTo(long volume, double priceLimit) {
            return new WalkOp(new BookCoverage.Through(priceLimit), volume);
        }

        /**
         * Full, unbounded drain of every level strictly better-priced than {@code price} — see
         * {@link com.github.mkram17.bazaarutils.data.bazaar.pipeline.BookMutation#evictAhead}
         * for why a chat-confirmed fill has standing to make that claim even though it arrives as
         * a {@link BazaarDataOrigin.UserPositionEvent}.
         */
        public static WalkOp ahead(double price) {
            return new WalkOp(new BookCoverage.AheadOf(price), Long.MAX_VALUE);
        }
    }
}
