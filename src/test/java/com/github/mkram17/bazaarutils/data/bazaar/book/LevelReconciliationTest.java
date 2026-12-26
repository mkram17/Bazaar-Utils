package com.github.mkram17.bazaarutils.data.bazaar.book;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("LevelReconciliation")
class LevelReconciliationTest {
    @AfterEach
    void restoreBases() {
        PriceLevel.OWNERSHIP_BASIS.reset();
        PriceLevel.EQUALITY_BASIS.reset();
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Prevailing layer and grace boundaries")
    class PrevailingLayerAndGrace {
        @Test
        @DisplayName("rejects both-null layers or mismatched level prices")
        void rejectsBothNullOrMismatchedPrices() {
            var apiAt10 = BookFixtures.apiLevel(10.0, 100L, 1, 1_000L);
            var overlayAt11 = BookFixtures.level(11.0, 100L, 1, new BazaarDataOrigin.OrderPlaced(1_000L));

            assertThrows(IllegalArgumentException.class, () -> new LevelReconciliation(10.0, null, null));
            assertThrows(IllegalArgumentException.class, () -> new LevelReconciliation(11.0, apiAt10, null));
            assertThrows(IllegalArgumentException.class, () -> new LevelReconciliation(10.0, apiAt10, overlayAt11));
        }

        @Test
        @DisplayName("selects single present layer when only base or overlay is populated")
        void resolvesSinglePresentLayer() {
            var baseOnly = new LevelReconciliation(10.0, BookFixtures.apiLevel(10.0, 100L, 1, 1_000L), null);
            assertEquals(LevelReconciliation.Layer.BASE, baseOnly.prevailingLayer());
            assertTrue(baseOnly.hasLiquidity());
            assertFalse(baseOnly.isVacated());

            var overlayPlaced = BookFixtures.level(10.0, 200L, 2, new BazaarDataOrigin.OrderPlaced(1_000L));
            var overlayOnly = new LevelReconciliation(10.0, null, overlayPlaced);
            assertEquals(LevelReconciliation.Layer.OVERLAY, overlayOnly.prevailingLayer());
            assertTrue(overlayOnly.hasLiquidity());
            assertFalse(overlayOnly.isVacated());
        }

        @Test
        @DisplayName("prefers overlay inside 300ms API flight grace and 2,500ms PageSummary cache grace")
        void resolvesPrevailingLayerAcrossGraceBoundaries() {
            var overlayPlaced = BookFixtures.level(10.0, 200L, 2, new BazaarDataOrigin.OrderPlaced(1_000L));

            var insideApiGrace = new LevelReconciliation(
                    10.0,
                    BookFixtures.apiLevel(10.0, 100L, 1, 1_200L),
                    overlayPlaced);
            assertEquals(LevelReconciliation.Layer.OVERLAY, insideApiGrace.prevailingLayer());
            assertSame(overlayPlaced, insideApiGrace.prevailing());

            var baseAt300 = BookFixtures.apiLevel(10.0, 100L, 1, 1_300L);
            var pastApiGrace = new LevelReconciliation(10.0, baseAt300, overlayPlaced);
            assertEquals(LevelReconciliation.Layer.BASE, pastApiGrace.prevailingLayer());
            assertSame(baseAt300, pastApiGrace.prevailing());

            var insidePageGrace = new LevelReconciliation(
                    10.0,
                    BookFixtures.pageLevel(10.0, 100L, 1, 3_499L),
                    overlayPlaced);
            assertEquals(LevelReconciliation.Layer.OVERLAY, insidePageGrace.prevailingLayer());

            var pastPageGrace = new LevelReconciliation(
                    10.0,
                    BookFixtures.pageLevel(10.0, 100L, 1, 3_500L),
                    overlayPlaced);
            assertEquals(LevelReconciliation.Layer.BASE, pastPageGrace.prevailingLayer());
        }

        @Test
        @DisplayName("vacated tombstone suppresses base until snapshot clears grace and is distinct from zero-volume base")
        void vacatedTombstoneSuppressesBaseUntilSnapshotClearsGrace() {
            var tombstone = BookFixtures.level(10.0, 0L, 0, new BazaarDataOrigin.OrderFilled(1_000L));
            var insideGrace = new LevelReconciliation(
                    10.0,
                    BookFixtures.apiLevel(10.0, 500L, 2, 1_299L),
                    tombstone);

            assertEquals(LevelReconciliation.Layer.OVERLAY, insideGrace.prevailingLayer());
            assertTrue(insideGrace.isVacated());
            assertFalse(insideGrace.hasLiquidity());
            assertNull(insideGrace.tradableOrNull());
            assertTrue(insideGrace.tradable().isEmpty());

            var clearedGrace = new LevelReconciliation(
                    10.0,
                    BookFixtures.apiLevel(10.0, 500L, 2, 1_300L),
                    tombstone);
            assertEquals(LevelReconciliation.Layer.BASE, clearedGrace.prevailingLayer());
            assertFalse(clearedGrace.isVacated());
            assertTrue(clearedGrace.hasLiquidity());
            assertTrue(clearedGrace.tradable().isPresent());

            var zeroBase = new LevelReconciliation(
                    10.0,
                    BookFixtures.apiLevel(10.0, 0L, 0, 1_300L),
                    BookFixtures.level(10.0, 100L, 1, new BazaarDataOrigin.OrderPlaced(1_000L)));
            assertEquals(LevelReconciliation.Layer.BASE, zeroBase.prevailingLayer());
            assertFalse(zeroBase.isVacated());
        }
    }

    @Nested
    @DisplayName("Layer disagreement and describe formatting")
    class LayerDisagreementAndDescribe {
        @Test
        @DisplayName("single layer never disagrees under either basis")
        void singleLayerNeverDisagrees() {
            var base = BookFixtures.apiLevel(10.0, 100L, 1, 1_100L);
            var single = new LevelReconciliation(10.0, base, null);

            assertFalse(single.layersDisagree());
            PriceLevel.EQUALITY_BASIS.set(PriceLevel.Basis.VOLUME_ONLY);
            assertFalse(single.layersDisagree());
        }

        @Test
        @DisplayName("detects layer disagreement and omits losing layer in describe only when layers agree")
        void layersDisagreeAndDescribeReflectEqualityBasis() {
            var base = BookFixtures.apiLevel(10.0, 100L, 1, 1_100L);
            var overlaySameVolDiffCount = BookFixtures.level(10.0, 100L, 2, new BazaarDataOrigin.OrderPlaced(1_000L));
            var overlayDiffVol = BookFixtures.level(10.0, 150L, 2, new BazaarDataOrigin.OrderPlaced(1_000L));

            var countMismatch = new LevelReconciliation(10.0, base, overlaySameVolDiffCount);
            assertTrue(countMismatch.layersDisagree());

            String bothLayersText = countMismatch.describe();
            assertTrue(bothLayersText.contains("OVERLAY: " + overlaySameVolDiffCount.describe()));
            assertTrue(bothLayersText.contains("BASE: " + base.describe()));

            PriceLevel.EQUALITY_BASIS.set(PriceLevel.Basis.VOLUME_ONLY);
            assertFalse(countMismatch.layersDisagree());
            String winningOnlyText = countMismatch.describe();
            assertTrue(winningOnlyText.contains("OVERLAY: " + overlaySameVolDiffCount.describe()));
            assertFalse(winningOnlyText.contains("BASE:"));

            var volMismatch = new LevelReconciliation(10.0, base, overlayDiffVol);
            assertTrue(volMismatch.layersDisagree());
        }
    }
}
