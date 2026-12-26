package com.github.mkram17.bazaarutils.data.bazaar.book.remote;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductSnapshot;
import com.github.mkram17.bazaarutils.events.bazaar.remote.ApiSnapshotEvent;
import com.github.mkram17.bazaarutils.mixin.AccessorSkyBlockBazaarReply;
import net.hypixel.api.reply.skyblock.SkyBlockBazaarReply;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("BazaarApiConverter — Hypixel reply to ProductSnapshot conversion")
@ExtendWith(MockitoExtension.class)
class BazaarApiConverterTest {
    private static final long SNAPSHOT_TS = 1_700_000_000_000L;

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Empty and null reply payloads")
    class EmptyAndNullPayloads {
        @Test
        @DisplayName("Null products map yields empty batch with preserved origin timestamp")
        void nullProductsYieldsEmptyBatch() {
            SkyBlockBazaarReply reply = replyWith(SNAPSHOT_TS, null);

            ApiSnapshotEvent event = BazaarApiConverter.convert(reply);

            assertTrue(event.getSnapshot().isEmpty());
            assertEquals(new BazaarDataOrigin.ApiSnapshot(SNAPSHOT_TS), event.getOrigin());
        }

        @Test
        @DisplayName("Empty products map yields empty batch")
        void emptyProductsYieldsEmptyBatch() {
            SkyBlockBazaarReply reply = replyWith(SNAPSHOT_TS, Map.of());

            ApiSnapshotEvent event = BazaarApiConverter.convert(reply);

            assertTrue(event.getSnapshot().isEmpty());
            assertEquals(SNAPSHOT_TS, event.getOrigin().timestamp());
        }

        @Test
        @DisplayName("Null keys and null product entries are skipped without failing batch")
        void nullEntriesAreSkipped() {
            Map<String, SkyBlockBazaarReply.Product> products = new LinkedHashMap<>();
            products.put(null, mock(SkyBlockBazaarReply.Product.class));
            products.put("NULL_PRODUCT", null);
            SkyBlockBazaarReply.Product valid = mock(SkyBlockBazaarReply.Product.class);
            when(valid.getBuySummary()).thenReturn(List.of());
            when(valid.getSellSummary()).thenReturn(List.of());
            when(valid.getQuickStatus()).thenReturn(null);
            products.put("MITHRIL", valid);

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
            SkyBlockBazaarReply.Product.Summary ask1 = summary(12.5, 250L, 4L);
            SkyBlockBazaarReply.Product.Summary ask2 = summary(13.0, 100L, 2L);
            SkyBlockBazaarReply.Product.Summary bid1 = summary(11.0, 500L, 7L);

            SkyBlockBazaarReply.Product product = mock(SkyBlockBazaarReply.Product.class);
            when(product.getBuySummary()).thenReturn(List.of(ask1, ask2));
            when(product.getSellSummary()).thenReturn(List.of(bid1));
            when(product.getQuickStatus()).thenReturn(null);

            ApiSnapshotEvent event = BazaarApiConverter.convert(replyWith(SNAPSHOT_TS, Map.of("MITHRIL", product)));

            ProductSnapshot<BazaarDataOrigin.ApiSnapshot> snapshot = event.getSnapshot().get("MITHRIL");
            assertNotNull(snapshot);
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
            SkyBlockBazaarReply.Product product = mock(SkyBlockBazaarReply.Product.class);
            when(product.getBuySummary()).thenReturn(null);
            when(product.getSellSummary()).thenReturn(null);
            when(product.getQuickStatus()).thenReturn(null);

            ApiSnapshotEvent event = BazaarApiConverter.convert(replyWith(SNAPSHOT_TS, Map.of("ENCHANTED_SUGAR", product)));

            ProductSnapshot<BazaarDataOrigin.ApiSnapshot> snapshot = event.getSnapshot().get("ENCHANTED_SUGAR");
            assertNotNull(snapshot);
            assertTrue(snapshot.askLevels().isEmpty());
            assertTrue(snapshot.bidLevels().isEmpty());
        }

        @Test
        @DisplayName("Clamps negative and overflowing summary order counts to valid int range")
        void clampsOrderCountsToValidIntRange() {
            SkyBlockBazaarReply.Product.Summary negativeOrders = summary(10.0, 64L, -5L);
            SkyBlockBazaarReply.Product.Summary hugeOrders = summary(11.0, 128L, Long.MAX_VALUE);

            SkyBlockBazaarReply.Product product = mock(SkyBlockBazaarReply.Product.class);
            when(product.getBuySummary()).thenReturn(List.of(negativeOrders, hugeOrders));
            when(product.getSellSummary()).thenReturn(List.of());
            when(product.getQuickStatus()).thenReturn(null);

            ApiSnapshotEvent event = BazaarApiConverter.convert(replyWith(SNAPSHOT_TS, Map.of("BOOSTER_COOKIE", product)));

            List<PriceLevel<BazaarDataOrigin.ApiSnapshot>> asks = event.getSnapshot().get("BOOSTER_COOKIE").askLevels();
            assertEquals(0, asks.get(0).orderCount());
            assertEquals(Integer.MAX_VALUE, asks.get(1).orderCount());
        }
    }

    @Nested
    @DisplayName("QuickStatus summary conversion and sanitization")
    class QuickStatusSummaries {
        @Test
        @DisplayName("Maps quickStatus buy fields to askSummary and sell fields to bidSummary")
        void mapsQuickStatusToAskAndBidSummaries() {
            SkyBlockBazaarReply.Product.Status status = mock(SkyBlockBazaarReply.Product.Status.class);
            when(status.getBuyPrice()).thenReturn(15.5);
            when(status.getBuyVolume()).thenReturn(1_200L);
            when(status.getBuyMovingWeek()).thenReturn(50_000L);
            when(status.getBuyOrders()).thenReturn(12L);
            when(status.getSellPrice()).thenReturn(14.0);
            when(status.getSellVolume()).thenReturn(900L);
            when(status.getSellMovingWeek()).thenReturn(40_000L);
            when(status.getSellOrders()).thenReturn(9L);

            SkyBlockBazaarReply.Product product = mock(SkyBlockBazaarReply.Product.class);
            when(product.getBuySummary()).thenReturn(List.of());
            when(product.getSellSummary()).thenReturn(List.of());
            when(product.getQuickStatus()).thenReturn(status);

            ApiSnapshotEvent event = BazaarApiConverter.convert(replyWith(SNAPSHOT_TS, Map.of("MITHRIL", product)));

            ProductSnapshot<BazaarDataOrigin.ApiSnapshot> snapshot = event.getSnapshot().get("MITHRIL");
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
            SkyBlockBazaarReply.Product product = mock(SkyBlockBazaarReply.Product.class);
            when(product.getBuySummary()).thenReturn(List.of());
            when(product.getSellSummary()).thenReturn(List.of());
            when(product.getQuickStatus()).thenReturn(null);

            ApiSnapshotEvent event = BazaarApiConverter.convert(replyWith(SNAPSHOT_TS, Map.of("MITHRIL", product)));

            ProductSnapshot<BazaarDataOrigin.ApiSnapshot> snapshot = event.getSnapshot().get("MITHRIL");
            assertNull(snapshot.askSummary());
            assertNull(snapshot.bidSummary());
        }

        @ParameterizedTest(name = "price={0} sanitizes to 0.0")
        @DisplayName("Non-finite or non-positive quickStatus prices sanitize to zero")
        @ValueSource(doubles = {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 0.0, -10.5})
        void nonFiniteOrNonPositivePriceSanitizesToZero(double badPrice) {
            SkyBlockBazaarReply.Product.Status status = mock(SkyBlockBazaarReply.Product.Status.class);
            when(status.getBuyPrice()).thenReturn(badPrice);
            when(status.getBuyVolume()).thenReturn(-10L);
            when(status.getBuyMovingWeek()).thenReturn(-20L);
            when(status.getBuyOrders()).thenReturn(-3L);
            when(status.getSellPrice()).thenReturn(badPrice);
            when(status.getSellVolume()).thenReturn(-5L);
            when(status.getSellMovingWeek()).thenReturn(-15L);
            when(status.getSellOrders()).thenReturn(-1L);

            SkyBlockBazaarReply.Product product = mock(SkyBlockBazaarReply.Product.class);
            when(product.getBuySummary()).thenReturn(List.of());
            when(product.getSellSummary()).thenReturn(List.of());
            when(product.getQuickStatus()).thenReturn(status);

            ApiSnapshotEvent event = BazaarApiConverter.convert(replyWith(SNAPSHOT_TS, Map.of("MITHRIL", product)));

            ProductSnapshot<BazaarDataOrigin.ApiSnapshot> snapshot = event.getSnapshot().get("MITHRIL");
            assertEquals(0.0, snapshot.askSummary().weightedPrice());
            assertEquals(0L, snapshot.askSummary().totalVolume());
            assertEquals(0L, snapshot.askSummary().movingWeek());
            assertEquals(0L, snapshot.askSummary().totalOrders());

            assertEquals(0.0, snapshot.bidSummary().weightedPrice());
            assertEquals(0L, snapshot.bidSummary().totalVolume());
            assertEquals(0L, snapshot.bidSummary().movingWeek());
            assertEquals(0L, snapshot.bidSummary().totalOrders());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static SkyBlockBazaarReply replyWith(long lastUpdated, Map<String, SkyBlockBazaarReply.Product> products) {
        SkyBlockBazaarReply reply = mock(
                SkyBlockBazaarReply.class,
                Mockito.withSettings().extraInterfaces(AccessorSkyBlockBazaarReply.class));
        when(((AccessorSkyBlockBazaarReply) reply).getLastUpdated()).thenReturn(lastUpdated);
        when(reply.getProducts()).thenReturn(products);
        return reply;
    }

    private static SkyBlockBazaarReply.Product.Summary summary(double price, long amount, long orders) {
        SkyBlockBazaarReply.Product.Summary entry = mock(SkyBlockBazaarReply.Product.Summary.class);
        when(entry.getPricePerUnit()).thenReturn(price);
        when(entry.getAmount()).thenReturn(amount);
        when(entry.getOrders()).thenReturn(orders);
        return entry;
    }
}
