package com.github.mkram17.bazaarutils.data.bazaar.query;

import com.github.mkram17.bazaarutils.data.bazaar.book.LevelReconciliation;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import com.github.mkram17.bazaarutils.data.bazaar.query.analytics.BookDepth;
import com.github.mkram17.bazaarutils.data.bazaar.query.analytics.ExecutionQuote;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSortedMap;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;

/** Stateless live handle over the tradable price levels and {@link ProductData.Summary} of one side of a product's book. */
public final class PriceLadder {
    /** Atomic snapshot of a price's standing on this tradable ladder. */
    public record Standing(int levelsAhead, @Nullable PriceLevel<?> atPrice) {
        public boolean isTop() {
            return levelsAhead == 0;
        }

        public @NotNull Optional<PriceLevel<?>> level() {
            return Optional.ofNullable(atPrice);
        }

        public @NotNull OptionalInt orderCount() {
            return atPrice != null ? OptionalInt.of(atPrice.orderCount()) : OptionalInt.empty();
        }

        public @NotNull OptionalLong totalVolume() {
            return atPrice != null ? OptionalLong.of(atPrice.totalVolume()) : OptionalLong.empty();
        }
    }

    /** Opt-in dual-layer view exposing raw base/overlay {@link LevelReconciliation} entries (vacated tombstones included). */
    public final class Reconciled {
        private Reconciled() {}

        public @NotNull PriceType type() {
            return type;
        }

        public @NotNull Optional<LevelReconciliation> entryAt(double price) {
            return data.entryAt(type, price);
        }

        public @NotNull ImmutableSortedMap<Double, LevelReconciliation> all() {
            return data.book(type);
        }

        /** 1-based inclusive slice over all reconciled levels (vacated tombstones included). */
        public @NotNull ImmutableList<LevelReconciliation> range(int from, int to) {
            Preconditions.checkArgument(from >= 1 && to >= from,
                    "Invalid level range: %s..%s (requires 1 <= from <= to)", from, to);

            var values = data.book(type).values().asList();
            int start = from - 1;
            if (start >= values.size()) return ImmutableList.of();

            return values.subList(start, Math.min(to, values.size()));
        }

        public @NotNull Optional<ProductData.Summary> summary() {
            return Optional.ofNullable(data.summary(type));
        }
    }

    private final @NotNull ProductData data;
    private final @NotNull PriceType type;

    PriceLadder(@NotNull ProductData data, @NotNull PriceType type) {
        this.data = data;
        this.type = type;
    }

    public @NotNull PriceType type() {
        return type;
    }

    /** Opt-in dual-layer reconciliation view for diagnostics and commands. */
    public @NotNull Reconciled reconciled() {
        return new Reconciled();
    }

    // ── Cold-safe lookups (never warm BookCache) ──────────────────────────────

    public @NotNull Optional<PriceLevel<?>> at(double price) {
        return data.entryAt(type, price).flatMap(LevelReconciliation::tradable);
    }

    public @NotNull Optional<ProductData.Summary> summary() {
        return Optional.ofNullable(data.summary(type));
    }

    public @NotNull OptionalLong lastUpdatedAt() {
        long ts = data.lastUpdatedAt(type);

        return ts >= 0L ? OptionalLong.of(ts) : OptionalLong.empty();
    }

    public @NotNull OptionalLong lastSnapshotAt() {
        long ts = data.lastSnapshotAt(type);

        return ts >= 0L ? OptionalLong.of(ts) : OptionalLong.empty();
    }

    public boolean isStale(long maxAgeMs, long nowMs) {
        long ts = data.lastSnapshotAt(type);

        return ts < 0L || (nowMs - ts) > maxAgeMs;
    }

    // ── Ordered & aggregate reads (tradable levels only) ──────────────────────

    public boolean isEmpty() {
        return data.tradableLevels(type).isEmpty();
    }

    public @NotNull Optional<PriceLevel<?>> best() {
        var entry = data.tradableLevels(type).firstEntry();

        return entry != null ? Optional.of(entry.getValue()) : Optional.empty();
    }

    public @NotNull OptionalDouble bestPrice() {
        var entry = data.tradableLevels(type).firstEntry();

        return entry != null ? OptionalDouble.of(entry.getKey()) : OptionalDouble.empty();
    }

    public @NotNull ImmutableList<PriceLevel<?>> levels() {
        return data.tradableLevels(type).values().asList();
    }

    public @NotNull ImmutableList<PriceLevel<?>> top(int count) {
        Preconditions.checkArgument(count >= 1, "count must be at least 1: %s", count);

        var values = data.tradableLevels(type).values().asList();

        return values.subList(0, Math.min(count, values.size()));
    }

    /** Atomic single-lock standing lookup replacing separate positionOf + orderCount calls. */
    public @NotNull Standing standingOf(double price) {
        var book = data.tradableLevels(type);

        return new Standing(book.headMap(price).size(), book.get(price));
    }

    /** Direct relative gap between level #1 and level #2 on this ladder, independent of any window. */
    public @NotNull OptionalDouble topGap() {
        var values = data.tradableLevels(type).values().asList();
        if (values.size() < 2) return OptionalDouble.empty();

        double first = values.get(0).pricePerUnit();
        if (first <= 0.0) return OptionalDouble.empty();

        return OptionalDouble.of(Math.abs(first - values.get(1).pricePerUnit()) / first);
    }

    /** Single-pass depth and concentration reading over {@code window}, or empty if no liquid levels match. */
    public @NotNull Optional<BookDepth> depth(@NotNull BookDepth.Window window) {
        var book = data.tradableLevels(type);
        if (book.isEmpty()) return Optional.empty();

        int levelCount = 0;
        long totalVolume = 0L;
        double totalCoins = 0.0;
        int totalOrders = 0;
        double bestPrice = 0.0;
        double worstPrice = 0.0;
        long topLevelVolume = 0L;
        int topLevelOrders = 0;
        Double secondLevelPrice = null;
        long freshestOriginTs = Long.MIN_VALUE;

        for (var level : book.values()) {
            double price = level.pricePerUnit();

            boolean admit = switch (window) {
                case BookDepth.Window.TopLevels(int max) -> levelCount < max;
                case BookDepth.Window.WithinPercent(double maxDev) -> levelCount == 0
                        || (bestPrice > 0.0
                        ? Math.abs(price - bestPrice) / bestPrice <= maxDev
                        : Double.compare(price, bestPrice) == 0);
                case BookDepth.Window.UpToPrice(double limit) -> type.atLeastAsGood(price, limit);
                case BookDepth.Window.Full ignored -> true;
            };
            if (!admit) break;

            if (levelCount == 0) {
                bestPrice = price;
                topLevelVolume = level.totalVolume();
                topLevelOrders = level.orderCount();
            } else if (levelCount == 1) {
                secondLevelPrice = price;
            }

            worstPrice = price;
            levelCount++;
            totalVolume += level.totalVolume();
            totalCoins += price * level.totalVolume();
            totalOrders += level.orderCount();
            freshestOriginTs = Math.max(freshestOriginTs, level.origin().timestamp());
        }

        if (levelCount == 0) return Optional.empty();

        return Optional.of(new BookDepth(
                levelCount, totalVolume, totalCoins, totalOrders,
                bestPrice, worstPrice, topLevelVolume, topLevelOrders,
                secondLevelPrice, freshestOriginTs));
    }

    public @NotNull ExecutionQuote simulate(long targetVolume) {
        return simulateInternal(targetVolume, null);
    }

    public @NotNull ExecutionQuote simulate(long targetVolume, double priceLimit) {
        Preconditions.checkArgument(Double.isFinite(priceLimit), "priceLimit must be finite: %s", priceLimit);

        return simulateInternal(targetVolume, priceLimit);
    }

    private @NotNull ExecutionQuote simulateInternal(long targetVolume, @Nullable Double priceLimit) {
        Preconditions.checkArgument(targetVolume >= 0L, "targetVolume must be non-negative: %s", targetVolume);
        if (targetVolume == 0L) {
            return ExecutionQuote.empty(0L, ExecutionQuote.FillCompleteness.COMPLETE);
        }

        var book = data.tradableLevels(type);

        long remaining = targetVolume;
        long filled = 0L;
        double totalCoins = 0.0;
        double bestPrice = 0.0;
        double worstPrice = 0.0;
        int levelsConsumed = 0;
        boolean hitLimit = false;

        for (var level : book.values()) {
            if (priceLimit != null && level.exceedsBoundary(type, priceLimit)) {
                hitLimit = true;
                break;
            }

            long take = Math.min(remaining, level.totalVolume());
            if (levelsConsumed == 0) {
                bestPrice = level.pricePerUnit();
            }
            worstPrice = level.pricePerUnit();
            filled += take;
            totalCoins += take * level.pricePerUnit();
            levelsConsumed++;
            remaining -= take;

            if (remaining <= 0L) break;
        }

        ExecutionQuote.FillCompleteness completeness;
        if (remaining == 0L) {
            completeness = ExecutionQuote.FillCompleteness.COMPLETE;
        } else if (hitLimit) {
            completeness = ExecutionQuote.FillCompleteness.LIMIT_REACHED;
        } else {
            completeness = ExecutionQuote.FillCompleteness.EXHAUSTED;
        }

        return new ExecutionQuote(targetVolume, filled, remaining, totalCoins, bestPrice, worstPrice, levelsConsumed, completeness);
    }

    /**
     * Signed, side-aware gap between live {@code bestPrice} and Hypixel's top-2% {@code weightedPrice}.
     * Positive values indicate a thin/spoofed level #1 sitting well ahead of the real top-2% book;
     * negative values indicate local overlay or page updates moved the live top worse than the last poll.
     */
    public @NotNull OptionalDouble topVsWeightedPremium() {
        var snapshot = data.snapshot(type);
        var summary = snapshot.summary();
        var bestEntry = snapshot.tradable().firstEntry();
        if (summary == null || bestEntry == null) return OptionalDouble.empty();

        double best = bestEntry.getKey();
        double weighted = summary.weightedPrice();
        if (best <= 0.0 || weighted <= 0.0) return OptionalDouble.empty();

        double premium = type.higherIsBetter()
                ? (best - weighted) / best
                : (weighted - best) / weighted;

        return OptionalDouble.of(premium);
    }

    /** Fraction of full-book volume visible in our top levels, clamped to {@code [0, 1]}. */
    public @NotNull OptionalDouble visibleBookShare() {
        var snapshot = data.snapshot(type);
        var summary = snapshot.summary();
        if (summary == null || summary.totalVolume() <= 0L) return OptionalDouble.empty();

        long visible = 0L;
        for (var level : snapshot.tradable().values()) {
            visible += level.totalVolume();
        }

        return OptionalDouble.of(Math.clamp((double) visible / summary.totalVolume(), 0.0, 1.0));
    }
}