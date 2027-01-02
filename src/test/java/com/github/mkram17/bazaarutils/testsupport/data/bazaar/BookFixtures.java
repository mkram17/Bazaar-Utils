package com.github.mkram17.bazaarutils.testsupport.data.bazaar;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataRegistry;
import com.github.mkram17.bazaarutils.data.bazaar.book.BookCoverage;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Fluent builders and compact helpers for {@link PriceLevel}, {@link PriceLevel.Occupancy}, and {@link ProductData}. */
public final class BookFixtures {
    private BookFixtures() {}

    // ── Public API ────────────────────────────────────────────────────────

    public static @NotNull ProductBookBuilder product(@NotNull String productId) {
        return new ProductBookBuilder(productId);
    }

    public static @NotNull SummaryBuilder summary(@NotNull BazaarDataOrigin.ApiSnapshot origin) {
        return new SummaryBuilder(origin);
    }

    public static @NotNull SummaryBuilder summary(long timestamp) {
        return new SummaryBuilder(new BazaarDataOrigin.ApiSnapshot(timestamp));
    }

    public static <O extends BazaarDataOrigin> @NotNull PriceLevel<O> level(
            double price,
            long vol,
            int count,
            @NotNull O origin
    ) {
        return new PriceLevel<>(price, vol, count, origin);
    }

    public static <O extends BazaarDataOrigin> @NotNull PriceLevel<O> level(
            double price,
            @NotNull PriceLevel.Occupancy occupancy,
            @NotNull O origin
    ) {
        return PriceLevel.of(price, occupancy, origin);
    }

    public static @NotNull PriceLevel.Occupancy occupancy(long totalVol, int count) {
        return PriceLevel.Occupancy.of(totalVol, count);
    }

    public static @NotNull PriceLevel.Occupancy occupancy(long minVol, long totalVol, long maxVol, int count) {
        return PriceLevel.Occupancy.of(minVol, totalVol, maxVol, count);
    }

    public static <O extends BazaarDataOrigin.Snapshot> @NotNull ProductData productWithSides(
            @NotNull String productId,
            @NotNull List<PriceLevel<O>> asks,
            @NotNull List<PriceLevel<O>> bids,
            @NotNull O origin
    ) {
        ProductData data = new ProductData(productId);
        data.apply(PriceType.INSTABUY, asks, origin, BookCoverage.of(origin, PriceType.INSTABUY, asks));
        data.apply(PriceType.INSTASELL, bids, origin, BookCoverage.of(origin, PriceType.INSTASELL, bids));

        return data;
    }

    public static @NotNull PriceLevel<BazaarDataOrigin.ApiSnapshot> apiLevel(
            double price,
            long vol,
            int count,
            long ts
    ) {
        return level(price, vol, count, new BazaarDataOrigin.ApiSnapshot(ts));
    }

    public static @NotNull PriceLevel<BazaarDataOrigin.PageSummary> pageLevel(
            double price,
            long vol,
            int count,
            long ts
    ) {
        return level(price, vol, count, new BazaarDataOrigin.PageSummary(ts));
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    /** Fluent builder for {@link ProductData.Summary}. */
    public static final class SummaryBuilder {
        private final @NotNull BazaarDataOrigin.ApiSnapshot origin;

        private double weightedPrice;
        private long totalVolume;
        private long movingWeek;
        private long totalOrders;

        private SummaryBuilder(@NotNull BazaarDataOrigin.ApiSnapshot origin) {
            this.origin = origin;
        }

        public @NotNull SummaryBuilder weightedPrice(double weightedPrice) {
            this.weightedPrice = weightedPrice;
            return this;
        }

        public @NotNull SummaryBuilder totalVolume(long totalVolume) {
            this.totalVolume = totalVolume;
            return this;
        }

        public @NotNull SummaryBuilder movingWeek(long movingWeek) {
            this.movingWeek = movingWeek;
            return this;
        }

        public @NotNull SummaryBuilder totalOrders(long totalOrders) {
            this.totalOrders = totalOrders;
            return this;
        }

        public @NotNull ProductData.Summary build() {
            return new ProductData.Summary(weightedPrice, totalVolume, movingWeek, totalOrders, origin);
        }
    }

    /** Fluent builder for constructing or seeding {@link ProductData} books. */
    public static final class ProductBookBuilder {
        private final @NotNull String productId;
        private final List<RawLevel> asks = new ArrayList<>();
        private final List<RawLevel> bids = new ArrayList<>();

        private @NotNull BazaarDataOrigin.Snapshot origin = new BazaarDataOrigin.ApiSnapshot(0L);
        private @Nullable BookCoverage explicitCoverage = BookCoverage.NONE;
        private @Nullable ProductData.Summary explicitSummary;
        private @Nullable Consumer<SummaryBuilder> summaryCustomizer;

        private ProductBookBuilder(@NotNull String productId) {
            this.productId = productId;
        }

        public @NotNull ProductBookBuilder apiAt(long ts) {
            this.origin = new BazaarDataOrigin.ApiSnapshot(ts);
            return this;
        }

        public @NotNull ProductBookBuilder origin(@NotNull BazaarDataOrigin.Snapshot origin) {
            this.origin = origin;
            return this;
        }

        public @NotNull ProductBookBuilder ask(double price, long vol, int count) {
            this.asks.add(new RawLevel(price, vol, count));
            return this;
        }

        public @NotNull ProductBookBuilder bid(double price, long vol, int count) {
            this.bids.add(new RawLevel(price, vol, count));
            return this;
        }

        public @NotNull ProductBookBuilder derivedCoverage() {
            this.explicitCoverage = null;
            return this;
        }

        public @NotNull ProductBookBuilder summary(@NotNull ProductData.Summary summary) {
            this.explicitSummary = summary;
            this.summaryCustomizer = null;

            return this;
        }

        public @NotNull ProductBookBuilder summary(@NotNull Consumer<SummaryBuilder> customizer) {
            this.summaryCustomizer = customizer;
            this.explicitSummary = null;

            return this;
        }

        public @NotNull ProductData seed() {
            boolean created = BazaarDataRegistry.get(productId) == null;
            return applyWithOrigin(BazaarDataRegistry.getOrCreate(productId), origin, true, created);
        }

        public @NotNull ProductData build() {
            return applyWithOrigin(new ProductData(productId), origin, false, false);
        }

        private <O extends BazaarDataOrigin.Snapshot> @NotNull ProductData applyWithOrigin(
                @NotNull ProductData data,
                @NotNull O resolvedOrigin,
                boolean registered,
                boolean created
        ) {
            List<PriceLevel<O>> askLevels = asks.stream()
                    .map(raw -> level(raw.price(), raw.vol(), raw.count(), resolvedOrigin))
                    .toList();
            List<PriceLevel<O>> bidLevels = bids.stream()
                    .map(raw -> level(raw.price(), raw.vol(), raw.count(), resolvedOrigin))
                    .toList();
            ProductData.Summary resolvedSummary = resolveSummary(resolvedOrigin);

            boolean applyAsks = !askLevels.isEmpty() || (bidLevels.isEmpty() && resolvedSummary != null);
            boolean applyBids = !bidLevels.isEmpty();
            boolean bookChanged = false;

            if (applyAsks) {
                BookCoverage askCoverage = explicitCoverage != null
                        ? explicitCoverage
                        : BookCoverage.of(resolvedOrigin, PriceType.INSTABUY, askLevels);
                var result = data.apply(PriceType.INSTABUY, askLevels, resolvedOrigin, askCoverage, resolvedSummary);
                bookChanged |= result.bookChanged();
            }

            if (applyBids) {
                BookCoverage bidCoverage = explicitCoverage != null
                        ? explicitCoverage
                        : BookCoverage.of(resolvedOrigin, PriceType.INSTASELL, bidLevels);
                ProductData.Summary bidSummary = applyAsks ? null : resolvedSummary;
                var result = data.apply(PriceType.INSTASELL, bidLevels, resolvedOrigin, bidCoverage, bidSummary);
                bookChanged |= result.bookChanged();
            }

            if (registered && (created || bookChanged)) {
                BazaarDataRegistry.bumpGeneration();
            }

            return data;
        }

        private @Nullable ProductData.Summary resolveSummary(@NotNull BazaarDataOrigin.Snapshot resolvedOrigin) {
            if (explicitSummary != null) {
                return explicitSummary;
            }

            if (summaryCustomizer == null) {
                return null;
            }

            BazaarDataOrigin.ApiSnapshot summaryOrigin = resolvedOrigin instanceof BazaarDataOrigin.ApiSnapshot api
                    ? api
                    : new BazaarDataOrigin.ApiSnapshot(resolvedOrigin.timestamp());
            SummaryBuilder builder = BookFixtures.summary(summaryOrigin);
            summaryCustomizer.accept(builder);

            return builder.build();
        }

        private record RawLevel(double price, long vol, int count) {}
    }
}
