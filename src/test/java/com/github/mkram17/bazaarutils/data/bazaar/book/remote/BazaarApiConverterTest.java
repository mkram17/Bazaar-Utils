package com.github.mkram17.bazaarutils.data.bazaar.book.remote;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductSnapshot;
import com.github.mkram17.bazaarutils.events.bazaar.remote.ApiSnapshotEvent;
import com.github.mkram17.bazaarutils.mixins.accessors.SkyBlockBazaarReplyAccessor;

import net.hypixel.api.reply.skyblock.SkyBlockBazaarReply;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("BazaarApiConverter — Hypixel reply to ProductSnapshot conversion")
class BazaarApiConverterTest {
    private static final long SNAPSHOT_TS = 1_700_000_000_000L;

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Empty and null reply payloads")
    class EmptyAndNullPayloads {
        @Test
        @DisplayName("Null products map yields empty batch with preserved origin timestamp")
        void nullProductsYieldsEmptyBatch() {
            ApiSnapshotEvent event = BazaarApiConverter.convert(replyWith(SNAPSHOT_TS, null));

            assertTrue(event.getSnapshot().isEmpty());
            assertEquals(new BazaarDataOrigin.ApiSnapshot(SNAPSHOT_TS), event.getOrigin());
        }

        @Test
        @DisplayName("Empty products map yields empty batch")
        void emptyProductsYieldsEmptyBatch() {
            ApiSnapshotEvent event = BazaarApiConverter.convert(replyWith(SNAPSHOT_TS, Map.of()));

            assertTrue(event.getSnapshot().isEmpty());
            assertEquals(SNAPSHOT_TS, event.getOrigin().timestamp());
        }

        @Test
        @DisplayName("Null keys and null product entries are skipped without failing batch")
        void nullEntriesAreSkipped() {
            Map<String, SkyBlockBazaarReply.Product> products = new LinkedHashMap<>();
            products.put(null, mock(SkyBlockBazaarReply.Product.class));
            products.put("NULL_PRODUCT", null);
            products.put("MITHRIL", product(List.of(), List.of(), null));

            ApiSnapshotEvent event = BazaarApiConverter.convert(replyWith(SNAPSHOT_TS, products));

            assertEquals(1, event.getSnapshot().size());
            assertTrue(event.getSnapshot().containsKey("MITHRIL"));
            assertFalse(event.getSnapshot().containsKey("NULL_PRODUCT"));
        }
    }

    @Nested
    @DisplayName("Price level conversion and taker-side mapping")
    class PriceLevelConversion {
        @Test
        @DisplayName("Maps buySummary to askLevels and sellSummary to bidLevels with origin")
        void mapsBuyToAsksAndSellToBids() {
            SkyBlockBazaarReply.Product product = product(
                    List.of(summary(12.5, 250L, 4L), summary(13.0, 100L, 2L)),
                    List.of(summary(11.0, 500L, 7L)),
                    null);

            ProductSnapshot<BazaarDataOrigin.ApiSnapshot> snapshot = convertSingle("MITHRIL", product);
            var expectedOrigin = new BazaarDataOrigin.ApiSnapshot(SNAPSHOT_TS);

            assertEquals(2, snapshot.askLevels().size());
            assertEquals(new PriceLevel<>(12.5, 250L, 4, expectedOrigin), snapshot.askLevels().get(0));
            assertEquals(new PriceLevel<>(13.0, 100L, 2, expectedOrigin), snapshot.askLevels().get(1));

            assertEquals(1, snapshot.bidLevels().size());
            assertEquals(new PriceLevel<>(11.0, 500L, 7, expectedOrigin), snapshot.bidLevels().getFirst());
        }

        @Test
        @DisplayName("Null summary lists convert to empty immutable level lists")
        void nullSummariesConvertToEmptyLists() {
            ProductSnapshot<BazaarDataOrigin.ApiSnapshot> snapshot =
                    convertSingle("ENCHANTED_SUGAR", product(null, null, null));

            assertTrue(snapshot.askLevels().isEmpty());
            assertTrue(snapshot.bidLevels().isEmpty());
        }

        @Test
        @DisplayName("Drops null, non-finite, non-positive, and negative summary entries while clamping overflowing order counts")
        void dropsMalformedEntriesAndClampsOverflowingOrderCounts() {
            var badList = new ArrayList<SkyBlockBazaarReply.Product.Summary>();
            badList.add(null);
            badList.add(summary(Double.NaN, 10L, 1L));
            badList.add(summary(Double.POSITIVE_INFINITY, 10L, 1L));
            badList.add(summary(Double.NEGATIVE_INFINITY, 10L, 1L));
            badList.add(summary(0.0, 10L, 1L));
            badList.add(summary(-5.0, 10L, 1L));
            badList.add(summary(10.0, -1L, 1L));
            badList.add(summary(10.0, 64L, -5L));
            badList.add(summary(11.0, 128L, Long.MAX_VALUE));

            SkyBlockBazaarReply.Product product = product(badList, List.of(), null);

            List<PriceLevel<BazaarDataOrigin.ApiSnapshot>> asks = convertSingle("BOOSTER_COOKIE", product).askLevels();
            assertEquals(1, asks.size());
            assertEquals(11.0, asks.getFirst().pricePerUnit());
            assertEquals(Integer.MAX_VALUE, asks.getFirst().orderCount());
        }

        @Test
        @DisplayName("Pre-sorts asks ascending and bids descending off-thread")
        void presortsAsksAscendingAndBidsDescending() {
            SkyBlockBazaarReply.Product product = product(
                    List.of(summary(15.0, 100L, 1L), summary(10.0, 200L, 2L), summary(12.5, 50L, 1L)),
                    List.of(summary(7.0, 100L, 1L), summary(9.5, 300L, 3L), summary(8.0, 150L, 2L)),
                    null);

            ProductSnapshot<BazaarDataOrigin.ApiSnapshot> snapshot = convertSingle("MITHRIL", product);
            assertEquals(List.of(10.0, 12.5, 15.0),
                    snapshot.askLevels().stream().map(PriceLevel::pricePerUnit).toList());
            assertEquals(List.of(9.5, 8.0, 7.0),
                    snapshot.bidLevels().stream().map(PriceLevel::pricePerUnit).toList());
        }

        @Test
        @DisplayName("Preserves already-sorted order and handles duplicate prices stably")
        void handlesAlreadySortedAndDuplicatePrices() {
            SkyBlockBazaarReply.Product alreadySorted = product(
                    List.of(summary(10.0, 10L, 1L), summary(10.0, 20L, 2L), summary(12.0, 30L, 3L)),
                    List.of(summary(9.0, 10L, 1L), summary(9.0, 20L, 2L), summary(7.0, 30L, 3L)),
                    null);

            ProductSnapshot<BazaarDataOrigin.ApiSnapshot> snapshot = convertSingle("COAL", alreadySorted);
            assertEquals(List.of(10.0, 10.0, 12.0),
                    snapshot.askLevels().stream().map(PriceLevel::pricePerUnit).toList());
            assertEquals(List.of(9.0, 9.0, 7.0),
                    snapshot.bidLevels().stream().map(PriceLevel::pricePerUnit).toList());
        }
    }

    @Nested
    @DisplayName("QuickStatus summary conversion and clamping")
    class QuickStatusSummaries {
        @Test
        @DisplayName("Maps quickStatus buy fields to askSummary and sell fields to bidSummary")
        void mapsQuickStatusToAskAndBidSummaries() {
            SkyBlockBazaarReply.Product.Status status = status(
                    15.5, 1_200L, 50_000L, 12L,
                    14.0, 900L, 40_000L, 9L);

            ProductSnapshot<BazaarDataOrigin.ApiSnapshot> snapshot =
                    convertSingle("MITHRIL", product(List.of(), List.of(), status));
            var expectedOrigin = new BazaarDataOrigin.ApiSnapshot(SNAPSHOT_TS);

            ProductData.Summary askSummary = snapshot.askSummary();
            assertNotNull(askSummary);
            assertEquals(15.5, askSummary.weightedPrice());
            assertEquals(1_200L, askSummary.totalVolume());
            assertEquals(50_000L, askSummary.movingWeek());
            assertEquals(12L, askSummary.totalOrders());
            assertEquals(expectedOrigin, askSummary.origin());

            ProductData.Summary bidSummary = snapshot.bidSummary();
            assertNotNull(bidSummary);
            assertEquals(14.0, bidSummary.weightedPrice());
            assertEquals(900L, bidSummary.totalVolume());
            assertEquals(40_000L, bidSummary.movingWeek());
            assertEquals(9L, bidSummary.totalOrders());
            assertEquals(expectedOrigin, bidSummary.origin());
        }

        @Test
        @DisplayName("Null quickStatus leaves both askSummary and bidSummary null")
        void nullQuickStatusLeavesSummariesNull() {
            ProductSnapshot<BazaarDataOrigin.ApiSnapshot> snapshot =
                    convertSingle("MITHRIL", product(List.of(), List.of(), null));

            assertNull(snapshot.askSummary());
            assertNull(snapshot.bidSummary());
        }

        @Test
        @DisplayName("Clamps negative quickStatus volumes, movingWeek, and order counts to 0")
        void clampsNegativeQuickStatusCountsToZero() {
            SkyBlockBazaarReply.Product.Status negative = status(
                    15.5, -10L, -20L, -3L,
                    14.0, -5L, -15L, -1L);

            ProductSnapshot<BazaarDataOrigin.ApiSnapshot> snapshot =
                    convertSingle("MITHRIL", product(List.of(), List.of(), negative));

            assertEquals(0L, snapshot.askSummary().totalVolume());
            assertEquals(0L, snapshot.askSummary().movingWeek());
            assertEquals(0L, snapshot.askSummary().totalOrders());
            assertEquals(0L, snapshot.bidSummary().totalVolume());
            assertEquals(0L, snapshot.bidSummary().movingWeek());
            assertEquals(0L, snapshot.bidSummary().totalOrders());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static ProductSnapshot<BazaarDataOrigin.ApiSnapshot> convertSingle(
            String productId,
            SkyBlockBazaarReply.Product product
    ) {
        ApiSnapshotEvent event = BazaarApiConverter.convert(replyWith(SNAPSHOT_TS, Map.of(productId, product)));
        ProductSnapshot<BazaarDataOrigin.ApiSnapshot> snapshot = event.getSnapshot().get(productId);
        assertNotNull(snapshot);

        return snapshot;
    }

    private static SkyBlockBazaarReply replyWith(long lastUpdated, @Nullable Map<String, SkyBlockBazaarReply.Product> products) {
        SkyBlockBazaarReply reply = mock(
                SkyBlockBazaarReply.class,
                Mockito.withSettings().extraInterfaces(SkyBlockBazaarReplyAccessor.class));
        when(((SkyBlockBazaarReplyAccessor) reply).bazaarutils$getLastUpdated()).thenReturn(lastUpdated);
        when(reply.getProducts()).thenReturn(products);

        return reply;
    }

    private static SkyBlockBazaarReply.Product product(
            @Nullable List<SkyBlockBazaarReply.Product.Summary> buySummary,
            @Nullable List<SkyBlockBazaarReply.Product.Summary> sellSummary,
            @Nullable SkyBlockBazaarReply.Product.Status quickStatus
    ) {
        SkyBlockBazaarReply.Product product = mock(SkyBlockBazaarReply.Product.class);
        when(product.getBuySummary()).thenReturn(buySummary);
        when(product.getSellSummary()).thenReturn(sellSummary);
        when(product.getQuickStatus()).thenReturn(quickStatus);

        return product;
    }

    private static SkyBlockBazaarReply.Product.Summary summary(double price, long amount, long orders) {
        SkyBlockBazaarReply.Product.Summary entry = mock(SkyBlockBazaarReply.Product.Summary.class);
        when(entry.getPricePerUnit()).thenReturn(price);
        when(entry.getAmount()).thenReturn(amount);
        when(entry.getOrders()).thenReturn(orders);

        return entry;
    }

    private static SkyBlockBazaarReply.Product.Status status(
            double buyPrice,
            long buyVolume,
            long buyMovingWeek,
            long buyOrders,
            double sellPrice,
            long sellVolume,
            long sellMovingWeek,
            long sellOrders
    ) {
        SkyBlockBazaarReply.Product.Status status = mock(SkyBlockBazaarReply.Product.Status.class);
        when(status.getBuyPrice()).thenReturn(buyPrice);
        when(status.getBuyVolume()).thenReturn(buyVolume);
        when(status.getBuyMovingWeek()).thenReturn(buyMovingWeek);
        when(status.getBuyOrders()).thenReturn(buyOrders);
        when(status.getSellPrice()).thenReturn(sellPrice);
        when(status.getSellVolume()).thenReturn(sellVolume);
        when(status.getSellMovingWeek()).thenReturn(sellMovingWeek);
        when(status.getSellOrders()).thenReturn(sellOrders);

        return status;
    }
}
