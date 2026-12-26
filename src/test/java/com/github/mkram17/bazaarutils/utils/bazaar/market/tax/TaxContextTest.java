package com.github.mkram17.bazaarutils.utils.bazaar.market.tax;

import com.github.mkram17.bazaarutils.data.stored.ProfileFlagsStorage;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.RequestFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.PlayerAccountUpgrades;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import tech.thatgravyboat.skyblockapi.api.events.info.MayorChangeEvent;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("TaxContext and TaxRate")
class TaxContextTest {
    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @AfterEach
    void restoreQuadTaxesOverride() {
        TaxContext.QUAD_TAXES_OVERRIDE.set(null);
        TaxContext.QUAD_TAXES_OVERRIDE.reset();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("TaxRate arithmetic and validation")
    class TaxRateMath {
        @Test
        @DisplayName("converts between gross and net coins, scales rates, and formats percentages")
        void convertsBetweenGrossAndNetCoinsAndScalesRates() {
            TaxRate standard = TaxRate.ofPercent(1.25);

            assertEquals(0.0125, standard.fraction(), 1e-12);
            assertEquals(0.9875, standard.netMultiplier(), 1e-12);
            assertEquals(987.5, standard.applyTo(1_000.0), 1e-9);
            assertEquals(1_000.0, standard.reverseGross(987.5), 1e-9);
            assertEquals(TaxRate.ofPercent(5.0), standard.scaled(4.0));
            assertEquals(standard, TaxRate.ofPercent(5.0).scaled(0.25));
            assertEquals("1.250%", standard.format());
            assertEquals("1.000%", TaxRate.ofPercent(1.0).format());
        }

        @Test
        @DisplayName("matches rates strictly within tolerance")
        void matchesRatesStrictlyWithinTolerance() {
            TaxRate base = TaxRate.ofPercent(1.25);

            assertTrue(base.matches(TaxRate.ofPercent(1.255), 0.01));
            assertFalse(base.matches(TaxRate.ofPercent(1.26), 0.01));
        }

        @ParameterizedTest(name = "{0}%")
        @DisplayName("rejects negative, >=100%, and non-finite tax percentages")
        @ValueSource(doubles = {-0.01, 100.0, 120.0, Double.NaN, Double.POSITIVE_INFINITY})
        void rejectsInvalidTaxPercentages(double invalidPercent) {
            assertThrows(IllegalArgumentException.class, () -> TaxRate.ofPercent(invalidPercent));
        }
    }

    @Nested
    @DisplayName("Quad taxes override and effective tax")
    class QuadTaxOverrides {
        @Test
        @DisplayName("falls back to mayor state when override is null and honors explicit overrides")
        void nullOverrideFallsBackToMayorStateWhileExplicitOverrideTakesPrecedence() {
            try (var runtime = new FabricRuntimeFixture()) {
                MayorChangeEvent noMayor = Mockito.mock(MayorChangeEvent.class);
                Mockito.when(noMayor.getMayor()).thenReturn(null);
                new TaxContext().onMayorChange(noMayor);

                TaxContext.QUAD_TAXES_OVERRIDE.set(null);
                assertNull(TaxContext.QUAD_TAXES_OVERRIDE.get());
                assertFalse(TaxContext.isQuadTaxes());

                TaxContext.QUAD_TAXES_OVERRIDE.set(true);
                assertTrue(TaxContext.isQuadTaxes());

                TaxContext.QUAD_TAXES_OVERRIDE.set(false);
                assertFalse(TaxContext.isQuadTaxes());

                TaxContext.QUAD_TAXES_OVERRIDE.set(null);
                assertFalse(TaxContext.isQuadTaxes());
            }
        }

        @ParameterizedTest(name = "tier={0}, quadTaxes={1} -> {2}%")
        @CsvSource({
                "NOT_UPGRADED, false, 1.25",
                "NOT_UPGRADED, true, 5.0",
                "FIRST_TIER, false, 1.125",
                "FIRST_TIER, true, 4.5",
                "SECOND_TIER, false, 1.0",
                "SECOND_TIER, true, 4.0"
        })
        @DisplayName("computes effective tax from Bazaar Flipper tier and Quad Taxes state")
        void computesEffectiveTaxFromFlipperTierAndQuadTaxes(
                PlayerAccountUpgrades.BazaarFlipper tier, boolean quadTaxes, double expectedPercent
        ) {
            ProfileKey key = RequestFixtures.profile("tax-test");
            try (MockedStatic<ProfileFlagsStorage> flags = Mockito.mockStatic(ProfileFlagsStorage.class)) {
                flags.when(() -> ProfileFlagsStorage.effectiveBazaarFlipperTier(key)).thenReturn(tier);

                TaxContext.QUAD_TAXES_OVERRIDE.set(quadTaxes);
                assertEquals(expectedPercent, TaxContext.effectiveTax(key).percent(), 1e-9);
            }
        }
    }

    @Nested
    @DisplayName("Observed tax normalization")
    class ObservedTaxNormalization {
        @ParameterizedTest(name = "quadTaxes={0}, observed={1}% -> base={2}%")
        @DisplayName("normalizes observed tax rates according to Quad Taxes state")
        @CsvSource({
                "true, 5.0, 1.25",
                "true, 4.5, 1.125",
                "true, 4.0, 1.0",
                "false, 1.25, 1.25",
                "false, 1.125, 1.125"
        })
        void normalizesObservedTaxRatesAccordingToQuadTaxesState(
                boolean quadTaxes, double observedPercent, double expectedBasePercent
        ) {
            TaxContext.QUAD_TAXES_OVERRIDE.set(quadTaxes);

            assertEquals(quadTaxes, TaxContext.isQuadTaxes());
            assertEquals(
                    expectedBasePercent,
                    TaxContext.normalizeObserved(TaxRate.ofPercent(observedPercent)).percent(),
                    1e-9);
        }
    }
}
