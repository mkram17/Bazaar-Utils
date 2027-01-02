package com.github.mkram17.bazaarutils.data.bazaar.sources.remote;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.lifecycle.OnClientStopping;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataRegistry;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataSource;
import com.github.mkram17.bazaarutils.data.bazaar.book.BookCoverage;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.BookMutation;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.FillInference;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.events.bazaar.remote.ApiSnapshotEvent;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;

import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import lombok.Getter;
import net.minecraft.client.Minecraft;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Split-plane {@link BazaarDataSource} for Hypixel Bazaar API snapshots.
 *
 * <p>{@link #ingest} runs on the sequential {@code market()} lane to splice all per-product
 * {@link ProductData.Snapshot} updates lock-free (including overlay retirement), coalesces
 * pending deliveries losslessly across Render-thread stalls, and schedules Render-thread
 * settlement to run fill inference, advance the applied-snapshot watermark, and publish
 * downstream market events.
 *
 * <p>Owns the applied-snapshot watermark ({@link #hasAppliedSnapshot()}): a snapshot counts as
 * applied only once its Render-thread settlement has run, not merely when it was fetched.
 */
@NullMarked
@BazaarDataSource.Source
public final class ApiSnapshotDataSource implements BazaarDataSource, OnClientStopping {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(ApiSnapshotDataSource.class);

    private static final AtomicLong lastAppliedSnapshotTs = new AtomicLong(-1L);
    private static final AtomicLong coalescedDeliveries = new AtomicLong(0L);

    @Getter
    private static volatile long lastSpliceNanos = -1L;

    // ── Public Telemetry ──────────────────────────────────────────────────────

    /** Timestamp of the newest settled snapshot, or {@code -1} if none has been applied this session. */
    public static long getLastAppliedSnapshotTs() {
        return lastAppliedSnapshotTs.get();
    }

    public static boolean hasAppliedSnapshot() {
        return lastAppliedSnapshotTs.get() >= 0L;
    }

    /** Advances the applied-snapshot watermark monotonically; older timestamps are ignored. */
    static void recordSnapshotApplied(long snapshotTs) {
        lastAppliedSnapshotTs.getAndAccumulate(snapshotTs, Math::max);
    }

    public static long getCoalescedDeliveries() {
        return coalescedDeliveries.get();
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    private final AtomicBoolean stopping = new AtomicBoolean(false);
    private final AtomicReference<@Nullable ApiSettlement> pendingSettlement = new AtomicReference<>();

    @Override
    public void onClientStopping(Minecraft client) {
        stopping.set(true);
        pendingSettlement.set(null);
    }

    // ── Market lane ───────────────────────────────────────────────────────────

    /** Splices {@code event} lock-free on the {@code market()} lane and schedules coalesced Render-thread settlement. */
    public void ingest(ApiSnapshotEvent event) {
        if (stopping.get()) return;

        long spliceStart = System.nanoTime();
        ApiSettlement settlement = splice(event);
        lastSpliceNanos = System.nanoTime() - spliceStart;

        ApiSettlement previous = pendingSettlement.getAndUpdate(existing ->
                existing == null ? settlement : existing.merge(settlement));
        if (previous != null) {
            // A drain is already scheduled; it will pick up the merged settlement.
            coalescedDeliveries.incrementAndGet();
        } else if (stopping.get()) {
            pendingSettlement.set(null);
        } else {
            Minecraft.getInstance().execute(this::drainPendingSettlement);
        }
    }

    /** Applies every product in {@code event} to the registry and records what changed. */
    ApiSettlement splice(ApiSnapshotEvent event) {
        var origin = event.getOrigin();
        var snapshot = event.getSnapshot();

        var bookChanged = ImmutableSet.<String>builder();
        var summaryChanged = ImmutableSet.<String>builder();
        var coverages = ImmutableMap.<String, ProductCoverage>builderWithExpectedSize(snapshot.size());
        boolean registeredNewProducts = false;

        for (var entry : snapshot.entrySet()) {
            String productId = entry.getKey();
            var product = entry.getValue();

            var askCoverage = BookCoverage.of(origin, PriceType.INSTABUY, product.askLevels());
            var bidCoverage = BookCoverage.of(origin, PriceType.INSTASELL, product.bidLevels());

            if (BazaarDataRegistry.get(productId) == null) {
                registeredNewProducts = true;
            }

            var result = BazaarDataRegistry.getOrCreate(productId).apply(product, origin, askCoverage, bidCoverage);
            if (result.bookChanged()) {
                bookChanged.add(productId);
            }

            if (result.summaryChanged()) {
                summaryChanged.add(productId);
            }

            coverages.put(productId, new ProductCoverage(result.effectiveAskCoverage(), result.effectiveBidCoverage()));
        }

        var changedBooks = bookChanged.build();
        if (!changedBooks.isEmpty() || registeredNewProducts) {
            BazaarDataRegistry.bumpGeneration();
        }

        return new ApiSettlement(event, changedBooks, summaryChanged.build(), coverages.buildOrThrow());
    }

    // ── Render thread ─────────────────────────────────────────────────────────

    private void drainPendingSettlement() {
        ApiSettlement settlement = pendingSettlement.getAndSet(null);
        if (settlement == null || stopping.get()) return;

        settle(settlement);
        settlement.latestEvent().post(BazaarUtils.EVENT_BUS);
    }

    /** Advances the applied watermark, runs fill inference on open orders, and publishes the market update. */
    void settle(ApiSettlement settlement) {
        var origin = settlement.origin();
        long timestamp = settlement.latestEvent().getTimestamp();

        recordSnapshotApplied(timestamp);

        Set<String> summaryChanged = settlement.summaryChangedProducts();
        Set<String> bookChanged = union(settlement.bookChangedProducts(), inferFills(settlement));
        if (bookChanged.isEmpty() && summaryChanged.isEmpty()) return;

        BazaarDataUpdateEvent.of(bookChanged, summaryChanged, origin).post(BazaarUtils.EVENT_BUS);

        LOG.debug("API snapshot ts={}: {} book-changed, {} summary-changed product(s)", TimeUtil.localTime(timestamp), bookChanged.size(), summaryChanged.size());
    }

    /** Runs fill inference for products with open orders and returns any additional book-changed products. */
    private static Set<String> inferFills(ApiSettlement settlement) {
        List<BookMutation.MutationOutcome> outcomes = new ArrayList<>();
        for (String productId : openOrderProducts()) {
            ProductCoverage coverage = settlement.coverages().get(productId);

            var data = coverage == null ? null : BazaarDataRegistry.get(productId);
            if (data == null) continue;

            outcomes.add(BookMutation.MutationOutcome.of(data.getBookView())
                    .changed(settlement.bookChangedProducts().contains(productId))
                    .summaryChanged(settlement.summaryChangedProducts().contains(productId))
                    .covering(PriceType.INSTABUY, coverage.askCoverage())
                    .covering(PriceType.INSTASELL, coverage.bidCoverage()));
        }

        if (outcomes.isEmpty()) return Set.of();

        var settled = FillInference.settle(outcomes, settlement.origin(), FillInference.Eligibility.SESSION);
        settled.postEvents();

        return settled.changedProducts();
    }

    private static Set<String> openOrderProducts() {
        Set<String> products = new HashSet<>();

        for (var orders : UserOrdersStorage.allKnown().values()) {
            for (Order order : orders) {
                if (order.isOpen()) {
                    products.add(order.productId());
                }
            }
        }

        return products;
    }

    private static <T> ImmutableSet<T> union(Set<? extends T> first, Set<? extends T> second) {
        if (second.isEmpty()) return ImmutableSet.copyOf(first);
        if (first.isEmpty()) return ImmutableSet.copyOf(second);

        return ImmutableSet.<T>builderWithExpectedSize(first.size() + second.size())
                .addAll(first)
                .addAll(second)
                .build();
    }

    // ── Nested Types ──────────────────────────────────────────────────────────

    /** Effective ask/bid coverage established by a single product's snapshot splice. */
    public record ProductCoverage(BookCoverage askCoverage, BookCoverage bidCoverage) {}

    /**
     * Immutable off-thread splice outcome that also acts as a lossless Render-thread coalescer.
     *
     * <p>Merging a newer {@link ApiSettlement} retains the latest {@link ApiSnapshotEvent} while
     * unioning all changed product IDs across coalesced deliveries so Render-thread stalls never
     * drop change notifications.
     */
    public record ApiSettlement(
            ApiSnapshotEvent latestEvent,
            ImmutableSet<String> bookChangedProducts,
            ImmutableSet<String> summaryChangedProducts,
            ImmutableMap<String, ProductCoverage> coverages
    ) {
        public static ApiSettlement of(
                ApiSnapshotEvent event,
                Set<String> bookChangedProducts,
                Set<String> summaryChangedProducts,
                Map<String, ProductCoverage> coverages) {
            return new ApiSettlement(
                    event,
                    ImmutableSet.copyOf(bookChangedProducts),
                    ImmutableSet.copyOf(summaryChangedProducts),
                    ImmutableMap.copyOf(coverages));
        }

        /** Losslessly merges a newer {@link ApiSettlement} into this pending settlement. */
        public ApiSettlement merge(ApiSettlement newer) {
            var merged = ImmutableMap.<String, ProductCoverage>builderWithExpectedSize(
                            coverages.size() + newer.coverages.size())
                    .putAll(coverages)
                    .putAll(newer.coverages)
                    .buildKeepingLast();

            return new ApiSettlement(
                    newer.latestEvent,
                    union(bookChangedProducts, newer.bookChangedProducts),
                    union(summaryChangedProducts, newer.summaryChangedProducts),
                    merged);
        }

        public BazaarDataOrigin.ApiSnapshot origin() {
            return latestEvent.getOrigin();
        }
    }
}
