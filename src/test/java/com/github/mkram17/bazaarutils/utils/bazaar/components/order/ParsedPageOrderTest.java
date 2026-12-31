package com.github.mkram17.bazaarutils.utils.bazaar.components.order;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.components.order.ParsedPageOrderFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.UnitCount;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("ParsedPageOrder")
class ParsedPageOrderTest {
    @BeforeAll
    void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Claimed arithmetic")
    class ClaimedArithmetic {
        @Test
        @DisplayName("screenClaimed clamps fill and claimable against originalAmount")
        void screenClaimedClampsFillAndClaimableAgainstOriginalAmount() {
            var entry = ParsedPageOrderFixtures.buy("FIG_LOG").slot(19).name("Fig Log").price(5.0).volume(1_000).filled(UnitCount.exact(900)).claimable(UnitCount.exact(300)).status(new OrderStatus.Partial(100L, 200L)).build();

            assertEquals(600, entry.screenClaimed());
            assertEquals(600, entry.screenClaimed(1_000));
            assertEquals(200, entry.screenClaimed(500));
        }

        @Test
        @DisplayName("displayScreenClaimed suppresses abbreviation rounding while preserving genuine partial claims")
        void displayScreenClaimedSuppressesAbbreviationRounding() {
            var roundingResidual = ParsedPageOrderFixtures.buy("FIG_LOG").slot(19).name("Fig Log").price(5.0).volume(10_000).filled(UnitCount.exact(1_424)).claimable(UnitCount.fromItemWire(1_400, "1.4k")).status(new OrderStatus.Partial(100L, 200L)).build();

            assertTrue(roundingResidual.fillIsExact());
            assertTrue(roundingResidual.claimableIsTruncated());
            assertFalse(roundingResidual.claimIsExact());
            assertEquals(24, roundingResidual.screenClaimed());
            assertEquals(0, roundingResidual.displayScreenClaimed());

            var genuinePartialClaim = ParsedPageOrderFixtures.buy("FIG_LOG").slot(19).name("Fig Log").price(5.0).volume(10_000).filled(UnitCount.exact(5_000)).claimable(UnitCount.fromItemWire(1_400, "1.4k")).status(new OrderStatus.Partial(100L, 200L)).build();

            assertEquals(3_600, genuinePartialClaim.displayScreenClaimed());
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Fill precision and ceiling")
    class FillPrecisionAndCeiling {
        @Test
        @DisplayName("fill bounds, ceiling, tolerance, and expiry helpers match underlying intervals")
        void fillBoundsAndClaimExactnessHelpersMatchUnderlyingIntervals() {
            var trunc = ParsedPageOrderFixtures.sell("MITHRIL").slot(10).name("Mithril").price(10.0).volume(5_000).filled(UnitCount.fromItemWire(1_400, "1.4k")).status(new OrderStatus.Expired(500L, new OrderStatus.Partial(100L, 200L))).expiry(Optional.of(new ParsedPageOrder.ExpiryObservation(500L, ParsedPageOrder.ExpiryPrecision.EXPIRED))).build();

            assertFalse(trunc.fillIsExact());
            assertFalse(trunc.claimIsExact());
            assertTrue(trunc.claimableIsZero());
            assertEquals(1_499, trunc.fillCeiling());
            assertEquals(99, trunc.fillTolerance());
            assertTrue(trunc.expired());
            assertEquals(OptionalLong.of(500L), trunc.expiresAt());

            var exact = ParsedPageOrderFixtures.buy("MITHRIL").slot(19).name("Mithril").price(10.0).volume(500).filled(200).claimable(100).build();
            assertTrue(exact.fillIsExact());
            assertTrue(exact.claimIsExact());
            assertEquals(200, exact.fillCeiling());
            assertEquals(0, exact.fillTolerance());
            assertFalse(exact.expired());
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Contributor breakdown totals")
    class ContributorBreakdownTotals {
        @Test
        @DisplayName("exactFillTotal requires non-empty untruncated contributions")
        void fillBreakdownExactFillTotalRequiresNonEmptyUntruncatedContributions() {
            var c1 = new ParsedPageOrder.FillBreakdown.Contribution(1_024, "PlayerA");
            var c2 = new ParsedPageOrder.FillBreakdown.Contribution(400, "PlayerB");

            assertEquals(OptionalInt.empty(), ParsedPageOrder.FillBreakdown.EMPTY.exactFillTotal());
            assertEquals(OptionalInt.empty(), new ParsedPageOrder.FillBreakdown(List.of(c1, c2), true).exactFillTotal());
            assertEquals(OptionalInt.of(1_424), new ParsedPageOrder.FillBreakdown(List.of(c1, c2), false).exactFillTotal());
        }
    }
}
