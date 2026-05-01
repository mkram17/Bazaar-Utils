package com.github.mkram17.bazaarutils.data.bazaar.book;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ImmutableSortedMap;
import com.google.common.collect.Sets;
import lombok.Getter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.DoubleFunction;

/**
 * A product's order book: ask and bid price levels, each held as two
 * independently written layers reconciled together only at read time.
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
 * <p>Every one of these operations acts on exactly one side at a time, so
 * this class holds two {@link BookSide}s — one per {@link PriceType} — and does
 * nothing itself beyond picking which one a call is about, in {@link #sideFor}.
 *
 * <p>Orientation: asks ascending, so {@code firstEntry()} is the lowest
 * ask; bids descending, so {@code firstEntry()} is the highest bid.
 */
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
            @NotNull BazaarDataOrigin.ApiSnapshot origin
    ) {
        public double dailyVolume() {
            return movingWeek / 7.0;
        }

        public double hourlyVolume() {
            return movingWeek / 168.0;
        }

        public @NotNull OptionalDouble dailyNotional() {
            return weightedPrice > 0.0
                    ? OptionalDouble.of(dailyVolume() * weightedPrice)
                    : OptionalDouble.empty();
        }

        public @NotNull OptionalDouble weeklyNotional() {
            return weightedPrice > 0.0
                    ? OptionalDouble.of(movingWeek * weightedPrice)
                    : OptionalDouble.empty();
        }

        /** Full-book resting depth measured in days of normal flow on this side. */
        public @NotNull OptionalDouble daysOfDepth() {
            return movingWeek > 0L
                    ? OptionalDouble.of(totalVolume / dailyVolume())
                    : OptionalDouble.empty();
        }

        /** Trade size expressed as a fraction of one day's normal flow on this side. */
        public @NotNull OptionalDouble shareOfDailyFlow(long volume) {
            return movingWeek > 0L
                    ? OptionalDouble.of(volume / dailyVolume())
                    : OptionalDouble.empty();
        }
    }

    @Getter
    @NotNull
    private final String productId;

    private final BookSide asks = new BookSide(PriceType.INSTABUY);
    private final BookSide bids = new BookSide(PriceType.INSTASELL);

    public ProductData(@NotNull String productId) {
        this.productId = productId;
    }

    /** The one and only place a {@link PriceType} gets turned into a side. */
    private @NotNull ProductData.BookSide sideFor(@NotNull PriceType type) {
        return type == PriceType.INSTABUY ? asks : bids;
    }

    /** Atomic read of one side's tradable levels paired with its latest {@link Summary}. */
    public record SideSnapshot(
            @NotNull ImmutableSortedMap<Double, PriceLevel<?>> tradable,
            @Nullable ProductData.Summary summary
    ) {}

    public @NotNull ImmutableSortedMap<Double, LevelReconciliation> book(@NotNull PriceType type) {
        return sideFor(type).book();
    }

    /** The single-price form of {@link #book} — the reconciliation at exactly {@code price}, if either layer has one. */
    public @NotNull Optional<LevelReconciliation> entryAt(@NotNull PriceType type, double price) {
        return sideFor(type).entryAt(price);
    }

    /** Returns {@link #book}'s prevailing level at every price, kept only where it still carries real volume. */
    public @NotNull ImmutableSortedMap<Double, PriceLevel<?>> tradableLevels(@NotNull PriceType type) {
        return sideFor(type).tradableLevels();
    }

    /** Cold-safe read of the latest {@code quick_status} aggregate for {@code type}, or {@code null} if unseen. */
    public @Nullable ProductData.Summary summary(@NotNull PriceType type) {
        return sideFor(type).summary();
    }

    /** Cold-safe epoch-ms timestamp of the most recent observation or write on {@code type}, or {@code -1} if never touched. */
    public long lastUpdatedAt(@NotNull PriceType type) {
        return sideFor(type).lastUpdatedAt();
    }

    /** Cold-safe epoch-ms timestamp of the most recent market snapshot read on {@code type}, or {@code -1} if never read. */
    public long lastSnapshotAt(@NotNull PriceType type) {
        return sideFor(type).lastSnapshotAt();
    }

    /** Atomic single-lock snapshot of {@code type}'s tradable levels and {@link Summary}. */
    public @NotNull SideSnapshot snapshot(@NotNull PriceType type) {
        return sideFor(type).snapshot();
    }

    /** Splices a market read into base without updating {@link Summary}. */
    public <O extends BazaarDataOrigin.Snapshot> boolean apply(
            @NotNull PriceType type,
            @NotNull List<PriceLevel<O>> incoming,
            @NotNull O origin,
            @NotNull BookCoverage coverage) {
        return sideFor(type).apply(incoming, origin, coverage, null);
    }

    /**
     * Splices a market read into base (and atomically refreshes {@link Summary} when provided),
     * then evicts whatever unmentioned prices this read's coverage proves absent.
     *
     * @return {@code true} if the visible tradable book state changed at any price.
     */
    public <O extends BazaarDataOrigin.Snapshot> boolean apply(
            @NotNull PriceType type,
            @NotNull List<PriceLevel<O>> incoming,
            @NotNull O origin,
            @NotNull BookCoverage coverage,
            @Nullable ProductData.Summary incomingSummary) {
        return sideFor(type).apply(incoming, origin, coverage, incomingSummary);
    }

    /**
     * Atomically evaluates {@code op} against the prevailing level at {@code price} on {@code type}'s
     * side and, when {@code op} returns a non-null occupancy that differs from the seed, writes it
     * into overlay under {@code origin}. Never touches base.
     */
    public @NotNull OverlayOutcome updateOverlay(
            @NotNull PriceType type,
            double price,
            @NotNull OverlayOp op,
            @NotNull BazaarDataOrigin.UserPositionEvent origin) {
        return sideFor(type).updateOverlay(price, op, origin);
    }

    /**
     * Atomically evaluates each {@code (price, op)} entry in {@code ops} against overlay under a
     * single side lock, invalidating the derived view at most once. Never touches base.
     *
     * @return {@code true} if at least one price level changed.
     */
    public boolean updateOverlay(
            @NotNull PriceType type,
            @NotNull Map<Double, ? extends OverlayOp> ops,
            @NotNull BazaarDataOrigin.UserPositionEvent origin) {
        return sideFor(type).updateOverlay(ops, origin);
    }

    /**
     * Walks this side's tradable book in price order, decrementing each level {@code op} admits.
     *
     * @return the exact set of prices whose overlay changed, or empty if no level was mutated.
     */
    public @NotNull ImmutableSet<Double> walk(@NotNull PriceType type, @NotNull WalkOp op, @NotNull BazaarDataOrigin.UserPositionEvent origin) {
        return sideFor(type).walk(op, origin);
    }

    /** Outcome of an atomic single-level truncation reconciliation attempt. */
    public enum ReconciliationResult {
        /** Reconciliation succeeded and wrote a new overlay level (or vacated tombstone). */
        APPLIED_CHANGED,
        /** Reconciliation succeeded and the prevailing level already matched — no write needed. */
        APPLIED_UNCHANGED,
        /** Level was absent, shared with external orders, or outside the trust band — caller should apply nominal mutations. */
        FALLBACK
    }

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
     * Atomically reconciles {@code price} on {@code type}'s side against post-transition own
     * {@code target} occupancy when the unclamped result of applying {@code (netVolumeDelta, netCountDelta)}
     * proves no external orders rest here and its residual against {@code target.totalVolume()} lies
     * within {@code residualBounds} widened by {@code target}'s own truncation slack.
     */
    public @NotNull ReconciliationResult reconcile(
            @NotNull PriceType type,
            double price,
            long netVolumeDelta,
            int netCountDelta,
            @NotNull PriceLevel.Occupancy target,
            @NotNull ResidualBounds residualBounds,
            @NotNull BazaarDataOrigin.UserPositionEvent origin) {
        return sideFor(type).reconcile(price, netVolumeDelta, netCountDelta, target, residualBounds, origin);
    }

    /**
     * Returns how much of {@code volume} would be immediately matched at
     * tradable levels no worse than {@code priceLimit}, without mutating
     * anything.
     */
    public long estimateCrossVolume(@NotNull PriceType type, double priceLimit, long volume) {
        var book = tradableLevels(type);
        long remaining = volume;

        for (var entry : book.entrySet()) {
            if (remaining <= 0) break;
            if (entry.getValue().exceedsBoundary(type, priceLimit)) break;
            remaining -= Math.min(remaining, entry.getValue().totalVolume());
        }

        return volume - remaining;
    }


    /**
     * One side of the book — asks or bids — holding its raw layers and its
     * derived-view cache together, since every read and mutation acts on
     * exactly one side as a unit.
     *
     * <p>Orientation is fixed once here, at construction, rather than
     * re-derived from {@code type} on every access: asks ascending, so
     * {@code firstEntry()} is the lowest ask; bids descending, so
     * {@code firstEntry()} is the highest bid.
     */
    private static final class BookSide {
        private final @NotNull PriceType type;

        // Fed only by market reads — every entry here carries a Snapshot origin,
        // since apply(Snapshot) is the only method that ever writes to these maps.
        private final @NotNull NavigableMap<Double, PriceLevel<? extends BazaarDataOrigin.Snapshot>> base;

        // Fed only by the player's own confirmed activity — every entry here
        // carries a UserPositionEvent origin, since updateOverlay and walk are
        // the only writers. An entry reduced to zero volume is kept rather than
        // removed: it is the player's own confirmed record that this price is
        // empty, and it has to remain comparable against a later, staler market
        // read — see LevelReconciliation#isVacated.
        private final @NotNull NavigableMap<Double, PriceLevel<? extends BazaarDataOrigin.UserPositionEvent>> overlay;

        /**
         * This side's current derived view: {@link Cold}, holding only
         * whatever single-price answers have been asked for since the last
         * mutation, or {@link Warm}, holding a complete {@link BookCache}.
         */
        private @NotNull DerivedView view;

        private @Nullable ProductData.Summary summary = null;
        private long lastUpdatedAt = -1L;
        private long lastSnapshotAt = -1L;

        private BookSide(@NotNull PriceType type) {
            this.type = type;

            Comparator<Double> order = (type == PriceType.INSTABUY) ? Comparator.naturalOrder() : Comparator.reverseOrder();
            this.base = new TreeMap<>(order);
            this.overlay = new TreeMap<>(order);
            this.view = new Cold();
        }

        /** One side's cached derived views, always recomputed together. */
        private record BookCache(
                @NotNull ImmutableSortedMap<Double, LevelReconciliation> reconciled,
                @NotNull ImmutableSortedMap<Double, PriceLevel<?>> tradable
        ) {}

        private sealed interface DerivedView permits Warm, Cold {}

        private record Warm(@NotNull BookCache cache) implements DerivedView {}

        /** Holds only what's been asked for since the last invalidation, one price at a time. */
        private static final class Cold implements DerivedView {
            private @Nullable Map<Double, LevelReconciliation> points;

            @Nullable LevelReconciliation getOrCompute(double price, DoubleFunction<@Nullable LevelReconciliation> loader) {
                if (points == null) {
                    points = new HashMap<>(4);
                }

                return points.computeIfAbsent(price, loader::apply);
            }
        }

        /** Marks this side dirty. Called only after raw layers have been mutated. */
        private void invalidate() {
            if (view instanceof Cold cold && cold.points == null) return;

            view = new Cold();
        }

        /** This side's current {@link BookCache}, building it first if {@link #view} is {@link Cold}. */
        private @NotNull BookCache cacheFor() {
            if (view instanceof Warm(BookCache cache)) return cache;

            BookCache fresh = recompute();
            view = new Warm(fresh);

            return fresh;
        }

        /** Builds both derived views in one pass over the unioned price set (with a fast path when overlay is empty). */
        private @NotNull BookCache recompute() {
            var reconciledBuilder = new ImmutableSortedMap.Builder<Double, LevelReconciliation>(base.comparator());
            var tradableBuilder = new ImmutableSortedMap.Builder<Double, PriceLevel<?>>(base.comparator());

            if (overlay.isEmpty()) {
                for (var entry : base.entrySet()) {
                    double price = entry.getKey();
                    var baseLevel = entry.getValue();
                    var level = new LevelReconciliation(price, baseLevel, null);
                    reconciledBuilder.put(price, level);

                    if (baseLevel.hasLiquidity()) tradableBuilder.put(price, baseLevel);
                }

                return new BookCache(reconciledBuilder.buildOrThrow(), tradableBuilder.buildOrThrow());
            }

            for (double price : Sets.union(base.keySet(), overlay.keySet())) {
                var level = new LevelReconciliation(price, base.get(price), overlay.get(price));
                reconciledBuilder.put(price, level);

                var tradable = level.tradableOrNull();
                if (tradable != null) tradableBuilder.put(price, tradable);
            }

            return new BookCache(reconciledBuilder.buildOrThrow(), tradableBuilder.buildOrThrow());
        }

        synchronized @NotNull ImmutableSortedMap<Double, LevelReconciliation> book() {
            return cacheFor().reconciled();
        }

        synchronized @NotNull ImmutableSortedMap<Double, PriceLevel<?>> tradableLevels() {
            return cacheFor().tradable();
        }

        synchronized @Nullable ProductData.Summary summary() {
            return summary;
        }

        synchronized long lastUpdatedAt() {
            return lastUpdatedAt;
        }

        synchronized long lastSnapshotAt() {
            return lastSnapshotAt;
        }

        synchronized @NotNull SideSnapshot snapshot() {
            return new SideSnapshot(cacheFor().tradable(), summary);
        }

        synchronized @NotNull Optional<LevelReconciliation> entryAt(double price) {
            return switch (view) {
                case Warm warm -> Optional.ofNullable(warm.cache().reconciled().get(price));
                case Cold cold -> Optional.ofNullable(cold.getOrCompute(price, this::reconcileAt));
            };
        }

        private @Nullable LevelReconciliation reconcileAt(double price) {
            var b = base.get(price);
            var o = overlay.get(price);

            return (b == null && o == null) ? null : new LevelReconciliation(price, b, o);
        }


        /**
         * Splices a market read into base (and atomically refreshes {@link #summary} when provided),
         * retires any overlay entries the fresh base value now permanently outranks, and removes
         * whatever unmentioned prices this read's coverage proves no longer exist.
         *
         * <p>Refreshing {@link #summary} does not invalidate {@link BookCache} and does not set
         * {@code marketChanged}, preventing downstream order-position churn when only rolling
         * {@code quick_status} counters tick.
         *
         * @return {@code true} if the visible tradable book state changed at any price.
         */
        synchronized <O extends BazaarDataOrigin.Snapshot> boolean apply(
                @NotNull List<PriceLevel<O>> incoming,
                @NotNull O origin,
                @NotNull BookCoverage coverage,
                @Nullable ProductData.Summary incomingSummary) {
            long prevLastUpdatedAt = lastUpdatedAt;
            boolean summaryUpdated = false;
            if (incomingSummary != null && (this.summary == null || incomingSummary.origin().outranks(this.summary.origin()))) {
                this.summary = incomingSummary;
                summaryUpdated = true;
            }

            boolean hadBase = !base.isEmpty();
            boolean hadOverlay = !overlay.isEmpty();
            // When overlay is empty and origin is strictly fresher than any pre-existing write,
            // every level written in Step 1 is uniquely tagged by (baseLevel.origin().equals(origin)),
            // letting Step 2 skip allocating an incomingPrices HashSet.
            boolean fastPath = !hadOverlay && !incoming.isEmpty() && origin.timestamp() > prevLastUpdatedAt;
            boolean viewDirty = false;
            boolean marketChanged = false;

            // 1. Supersession & inline housekeeping — advance base whenever provenance
            //    improves (even when substance agrees, so stale overlays can eventually retire).
            for (PriceLevel<O> next : incoming) {
                Double price = next.pricePerUnit();

                var prevBase = base.get(price);
                if (prevBase == null || next.origin().canAdvance(prevBase.origin())) {
                    var prevOverlay = hadOverlay ? overlay.get(price) : null;
                    var before = LevelReconciliation.prevailing(prevBase, prevOverlay);

                    base.put(price, next);
                    viewDirty = true;

                    if (fastPath && !next.origin().equals(origin)) {
                        fastPath = false;
                    }

                    var afterOverlay = prevOverlay;
                    if (prevOverlay != null && LevelReconciliation.prevailing(next, prevOverlay) == next) {
                        overlay.remove(price);
                        afterOverlay = null;
                    }

                    var after = LevelReconciliation.prevailing(next, afterOverlay);
                    if (!marketChanged && !PriceLevel.sameTradableState(before, after)) {
                        marketChanged = true;
                    }
                } else {
                    fastPath = false;
                }
            }

            // 2. Absence — evict unmentioned prices wherever this read's authority reaches.
            if (!(coverage instanceof BookCoverage.None) && (hadBase || !overlay.isEmpty())) {
                Set<Double> incomingPrices = null;
                if (!fastPath) {
                    if (incoming.isEmpty()) {
                        incomingPrices = Set.of();
                    } else {
                        incomingPrices = HashSet.newHashSet(incoming.size());
                        for (PriceLevel<O> next : incoming) {
                            incomingPrices.add(next.pricePerUnit());
                        }
                    }
                }

                if (hadBase) {
                    var it = covered(base, coverage).entrySet().iterator();

                    while (it.hasNext()) {
                        var entry = it.next();
                        var baseLevel = entry.getValue();
                        if (fastPath) {
                            if (baseLevel.origin().equals(origin)) continue;
                        } else if (incomingPrices.contains(entry.getKey())) {
                            continue;
                        }

                        if (origin.outranks(baseLevel.origin())) {
                            Double price = entry.getKey();
                            var prevOverlay = hadOverlay ? overlay.get(price) : null;
                            var before = LevelReconciliation.prevailing(baseLevel, prevOverlay);
                            it.remove();
                            viewDirty = true;

                            var afterOverlay = prevOverlay;
                            if (prevOverlay != null && origin.outranks(prevOverlay.origin())) {
                                overlay.remove(price);
                                afterOverlay = null;
                            }

                            if (!marketChanged && !PriceLevel.sameTradableState(before, afterOverlay)) {
                                marketChanged = true;
                            }
                        }
                    }
                }

                if (!overlay.isEmpty()) {
                    var it = covered(overlay, coverage).entrySet().iterator();
                    while (it.hasNext()) {
                        var entry = it.next();
                        Double price = entry.getKey();
                        if (incomingPrices.contains(price)) continue;

                        var overlayLevel = entry.getValue();
                        if (origin.outranks(overlayLevel.origin())) {
                            var remainingBase = base.get(price);
                            var before = LevelReconciliation.prevailing(remainingBase, overlayLevel);
                            it.remove();
                            viewDirty = true;

                            if (!marketChanged && !PriceLevel.sameTradableState(before, remainingBase)) {
                                marketChanged = true;
                            }
                        }
                    }
                }
            }

            if (viewDirty || summaryUpdated || (!hadBase && !hadOverlay)) {
                lastUpdatedAt = Math.max(lastUpdatedAt, origin.timestamp());
            }
            lastSnapshotAt = Math.max(lastSnapshotAt, origin.timestamp());
            if (viewDirty) invalidate();

            return marketChanged;
        }

        private <V> @NotNull NavigableMap<Double, V> covered(@NotNull NavigableMap<Double, V> map, @NotNull BookCoverage coverage) {
            return switch (coverage) {
                case BookCoverage.None ignored -> Collections.emptyNavigableMap();
                case BookCoverage.Full ignored -> map;
                case BookCoverage.Through(double boundary) -> map.headMap(boundary, true);
                case BookCoverage.AheadOf(double boundary) -> map.headMap(boundary, false);
            };
        }

        /**
         * Single overlay write primitive shared by {@link #updateOverlay} and {@link #walk}:
         * enforces overlay-to-overlay and base-to-overlay provenance ordering, seeds from
         * {@link LevelReconciliation#prevailing}, normalizes zero-volume results into vacated
         * tombstones, and elides no-op writes. Caller is responsible for advancing
         * {@link #lastUpdatedAt} and calling {@link #invalidate()}.
         */
        private @NotNull OverlayOutcome applyOverlayUnchecked(
                double price,
                @NotNull OverlayOp op,
                @NotNull BazaarDataOrigin.UserPositionEvent origin) {
            var priorOverlay = overlay.get(price);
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

            PriceLevel.Occupancy normalized = next.hasVolume()
                    ? PriceLevel.Occupancy.of(next.totalVolume(), next.orderCount())
                    : PriceLevel.Occupancy.EMPTY;

            if (seed == null
                    ? !normalized.hasVolume()
                    : (seed.totalVolume() == normalized.totalVolume()
                            && seed.orderCount() == normalized.orderCount())) {
                return OverlayOutcome.UNCHANGED;
            }

            overlay.put(price, PriceLevel.of(price, normalized, origin));
            return OverlayOutcome.CHANGED;
        }

        synchronized @NotNull OverlayOutcome updateOverlay(
                double price,
                @NotNull OverlayOp op,
                @NotNull BazaarDataOrigin.UserPositionEvent origin) {
            var outcome = applyOverlayUnchecked(price, op, origin);
            if (outcome == OverlayOutcome.CHANGED) {
                lastUpdatedAt = Math.max(lastUpdatedAt, origin.timestamp());
                invalidate();
            }
            return outcome;
        }

        synchronized boolean updateOverlay(
                @NotNull Map<Double, ? extends OverlayOp> ops,
                @NotNull BazaarDataOrigin.UserPositionEvent origin) {
            boolean changed = false;
            for (var entry : ops.entrySet()) {
                if (applyOverlayUnchecked(entry.getKey(), entry.getValue(), origin) == OverlayOutcome.CHANGED) {
                    changed = true;
                }
            }
            if (changed) {
                lastUpdatedAt = Math.max(lastUpdatedAt, origin.timestamp());
                invalidate();
            }
            return changed;
        }

        /**
         * Walks this side's tradable book in price order, decrementing each
         * level {@code op} admits by however much of its remaining budget it can
         * take.
         *
         * @return the exact set of prices whose overlay changed, or empty if none.
         */
        synchronized @NotNull ImmutableSet<Double> walk(@NotNull WalkOp op, @NotNull BazaarDataOrigin.UserPositionEvent origin) {
            var book = tradableLevels();
            long remaining = op.budget();
            ImmutableSet.Builder<Double> mutated = null;

            for (var entry : book.entrySet()) {
                if (remaining <= 0L) break;
                double price = entry.getKey();
                if (!op.scope().covers(type, price)) break;

                long taking = Math.min(remaining, entry.getValue().totalVolume());
                if (applyOverlayUnchecked(price, OverlayOp.decrement(taking, false), origin) == OverlayOutcome.CHANGED) {
                    if (mutated == null) mutated = ImmutableSet.builder();
                    mutated.add(price);
                }
                remaining -= taking;
            }

            if (mutated != null) {
                lastUpdatedAt = Math.max(lastUpdatedAt, origin.timestamp());
                invalidate();
                return mutated.build();
            }

            return ImmutableSet.of();
        }

        synchronized @NotNull ReconciliationResult reconcile(
                double price,
                long netVolumeDelta,
                int netCountDelta,
                @NotNull PriceLevel.Occupancy target,
                @NotNull ResidualBounds residualBounds,
                @NotNull BazaarDataOrigin.UserPositionEvent origin) {
            var priorOverlay = overlay.get(price);
            if (priorOverlay != null && !origin.outranks(priorOverlay.origin())) {
                return ReconciliationResult.APPLIED_UNCHANGED;
            }

            var seed = seedAt(price);
            if (seed == null || !seed.hasLiquidity()) {
                return ReconciliationResult.FALLBACK;
            }

            int unclampedCount = seed.orderCount() + netCountDelta;
            if (unclampedCount > target.orderCount()) {
                return ReconciliationResult.FALLBACK;
            }

            long unclampedVolume = seed.totalVolume() + netVolumeDelta;
            long residual = unclampedVolume - target.totalVolume();
            if (!residualBounds.contains(residual, target)) {
                return ReconciliationResult.FALLBACK;
            }

            long reconciledVolume = target.hasVolume()
                    ? Math.clamp(unclampedVolume, target.minVolume(), target.maxVolume())
                    : 0L;
            PriceLevel.Occupancy nextOccupancy = reconciledVolume > 0L
                    ? PriceLevel.Occupancy.of(reconciledVolume, target.orderCount())
                    : PriceLevel.Occupancy.EMPTY;

            if (seed.totalVolume() == nextOccupancy.totalVolume() && seed.orderCount() == nextOccupancy.orderCount()) {
                return ReconciliationResult.APPLIED_UNCHANGED;
            }

            overlay.put(price, PriceLevel.of(price, nextOccupancy, origin));
            lastUpdatedAt = Math.max(lastUpdatedAt, origin.timestamp());

            return ReconciliationResult.APPLIED_CHANGED;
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
        @Nullable PriceLevel.Occupancy resolve(@Nullable PriceLevel<?> seed);

        /**
         * Optimistically increments — or creates — a level when an order is placed. Treats a
         * vacated tombstone ({@code totalVolume == 0}) as empty so placing into a vacated price
         * produces a fresh single-order level.
         */
        static @NotNull OverlayOp place(long amount) {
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
        static @NotNull OverlayOp decrement(long amount, boolean terminal) {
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
        static @NotNull OverlayOp floor(@NotNull PriceLevel.Occupancy floor) {
            if (!floor.hasVolume()) return seed -> null;
            return seed -> (seed == null ? PriceLevel.Occupancy.EMPTY : seed.occupancy()).join(floor);
        }
    }

    /**
     * One walk's policy: the {@link BookCoverage} region of prices it may consume from and the
     * total volume {@code budget} it may take ({@link Long#MAX_VALUE} for an unbounded drain).
     */
    public record WalkOp(@NotNull BookCoverage scope, long budget) {
        /**
         * Eviction coverage authorized by this walk: {@link #scope} for unbounded drains, or
         * {@link BookCoverage#NONE} for volume-capped walks so bounded consumption never claims
         * absence past its budget.
         */
        public @NotNull BookCoverage evictionCoverage() {
            return budget == Long.MAX_VALUE ? scope : BookCoverage.NONE;
        }

        /** Unbounded-price consumption up to {@code volume} total — the instant-deal case. */
        public static @NotNull WalkOp upTo(long volume) {
            return new WalkOp(BookCoverage.FULL, volume);
        }

        /** Consumption up to {@code volume}, never past {@code priceLimit} — the order-placement crossing case. */
        public static @NotNull WalkOp upTo(long volume, double priceLimit) {
            return new WalkOp(new BookCoverage.Through(priceLimit), volume);
        }

        /**
         * Full, unbounded drain of every level strictly better-priced than {@code price} — see
         * {@link com.github.mkram17.bazaarutils.data.bazaar.pipeline.BookMutation#evictAhead}
         * for why a chat-confirmed fill has standing to make that claim even though it arrives as
         * a {@link BazaarDataOrigin.UserPositionEvent}.
         */
        public static @NotNull WalkOp ahead(double price) {
            return new WalkOp(new BookCoverage.AheadOf(price), Long.MAX_VALUE);
        }
    }
}
