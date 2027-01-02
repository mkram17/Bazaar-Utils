package com.github.mkram17.bazaarutils.data.bazaar.sources.remote;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.book.BookCoverage;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.events.bazaar.remote.ApiSnapshotEvent;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("ApiSettlement coalescing and applied-snapshot watermark")
class ApiSettlementTest {
    @Test
    @DisplayName("merge unions changed products losslessly, and keeps latest event")
    void mergeUnionsChangedProductsAndKeepsLatestEvent() {
        var event1 = new ApiSnapshotEvent(Map.of(), new BazaarDataOrigin.ApiSnapshot(10_000L));
        var event2 = new ApiSnapshotEvent(Map.of(), new BazaarDataOrigin.ApiSnapshot(20_000L));
        var event3 = new ApiSnapshotEvent(Map.of(), new BazaarDataOrigin.ApiSnapshot(30_000L));

        var batch1 = ApiSnapshotDataSource.ApiSettlement.of(
                event1,
                Set.of("MITHRIL", "GOLD_INGOT"),
                Set.of("MITHRIL"),
                Map.of(
                        "MITHRIL", new ApiSnapshotDataSource.ProductCoverage(BookCoverage.FULL, BookCoverage.FULL),
                        "GOLD_INGOT", new ApiSnapshotDataSource.ProductCoverage(BookCoverage.NONE, BookCoverage.FULL)));

        var batch2 = ApiSnapshotDataSource.ApiSettlement.of(
                event2,
                Set.of("ENCHANTED_SUGAR"),
                Set.of("BOOSTER_COOKIE"),
                Map.of(
                        "MITHRIL", new ApiSnapshotDataSource.ProductCoverage(BookCoverage.NONE, BookCoverage.NONE),
                        "ENCHANTED_SUGAR", new ApiSnapshotDataSource.ProductCoverage(BookCoverage.FULL, BookCoverage.FULL)));

        var batch3 = ApiSnapshotDataSource.ApiSettlement.of(
                event3,
                Set.of("COAL"),
                Set.of(),
                Map.of("COAL", new ApiSnapshotDataSource.ProductCoverage(BookCoverage.FULL, BookCoverage.NONE)));

        assertSame(event1, batch1.latestEvent());

        var merged = batch1.merge(batch2);
        assertSame(event2, merged.latestEvent());
        assertEquals(Set.of("MITHRIL", "GOLD_INGOT", "ENCHANTED_SUGAR"), merged.bookChangedProducts());
        assertEquals(Set.of("MITHRIL", "BOOSTER_COOKIE"), merged.summaryChangedProducts());
        assertEquals(BookCoverage.NONE, merged.coverages().get("MITHRIL").askCoverage());
        assertEquals(BookCoverage.FULL, merged.coverages().get("GOLD_INGOT").bidCoverage());
        assertEquals(BookCoverage.FULL, merged.coverages().get("ENCHANTED_SUGAR").askCoverage());

        var mergedThree = merged.merge(batch3);
        assertSame(event3, mergedThree.latestEvent());
        assertEquals(Set.of("MITHRIL", "GOLD_INGOT", "ENCHANTED_SUGAR", "COAL"), mergedThree.bookChangedProducts());
        assertEquals(Set.of("MITHRIL", "BOOSTER_COOKIE"), mergedThree.summaryChangedProducts());
        assertEquals(BookCoverage.FULL, mergedThree.coverages().get("COAL").askCoverage());
        assertEquals(BookCoverage.NONE, mergedThree.coverages().get("COAL").bidCoverage());
    }

    @Test
    @DisplayName("recordSnapshotApplied advances monotonically and ignores regressions")
    void recordSnapshotAppliedIsMonotonic() {
        long baseline = Math.max(100_000L, ApiSnapshotDataSource.getLastAppliedSnapshotTs() + 10_000L);
        ApiSnapshotDataSource.recordSnapshotApplied(baseline);
        assertEquals(baseline, ApiSnapshotDataSource.getLastAppliedSnapshotTs());
        assertTrue(ApiSnapshotDataSource.hasAppliedSnapshot());

        ApiSnapshotDataSource.recordSnapshotApplied(baseline - 5_000L);
        assertEquals(baseline, ApiSnapshotDataSource.getLastAppliedSnapshotTs());

        ApiSnapshotDataSource.recordSnapshotApplied(baseline + 2_500L);
        assertEquals(baseline + 2_500L, ApiSnapshotDataSource.getLastAppliedSnapshotTs());
    }

    @Test
    @DisplayName("BazaarDataUpdateEvent tracks book and summary product sets independently")
    void bazaarDataUpdateEventPredicatesAndFactories() {
        var origin = new BazaarDataOrigin.ApiSnapshot(10_000L);
        var bookOnly = BazaarDataUpdateEvent.ofBook("MITHRIL", origin);
        assertTrue(bookOnly.affectsBook("MITHRIL"));
        assertFalse(bookOnly.affectsSummary("MITHRIL"));
        assertTrue(bookOnly.affects("MITHRIL"));
        assertFalse(bookOnly.affects("COAL"));

        var split = BazaarDataUpdateEvent.of(Set.of("MITHRIL"), Set.of("BOOSTER_COOKIE"), origin);
        assertTrue(split.affectsBook("MITHRIL"));
        assertFalse(split.affectsSummary("MITHRIL"));
        assertFalse(split.affectsBook("BOOSTER_COOKIE"));
        assertTrue(split.affectsSummary("BOOSTER_COOKIE"));
        assertTrue(split.affects("MITHRIL"));
        assertTrue(split.affects("BOOSTER_COOKIE"));
        assertFalse(split.affects("DIAMOND"));
    }
}
