package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.PlayerAccountUpgrades;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mockito;
import tech.thatgravyboat.skyblockapi.api.events.info.MayorChangeEvent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("TaxAPI")
class TaxApiTest {
    @Nested
    @Tag("unit")
    @DisplayName("Observed tax normalization")
    class ObservedTaxNormalization {
        @AfterEach
        void restoreQuadTaxesOverride() {
            TaxAPI.QUAD_TAXES_OVERRIDE.set(null);
            TaxAPI.QUAD_TAXES_OVERRIDE.reset();
        }

        @ParameterizedTest(name = "quadTaxes={0}, observed={1}% -> base={2}%")
        @CsvSource(delimiter = '|', value = {
                "true  | 5.0   | 1.25",
                "true  | 4.5   | 1.125",
                "true  | 4.0   | 1.0",
                "false | 1.25  | 1.25",
                "false | 1.125 | 1.125"
        })
        @DisplayName("normalizes observed tax rates according to Quad Taxes state")
        void normalizesObservedTaxRatesAccordingToQuadTaxesState(
                boolean quadTaxes, double observedPercent, double expectedBasePercent
        ) {
            TaxAPI.QUAD_TAXES_OVERRIDE.set(quadTaxes);

            assertEquals(quadTaxes, TaxAPI.isQuadTaxes());
            assertEquals(
                    expectedBasePercent,
                    TaxAPI.normalizeObserved(TaxRate.ofPercent(observedPercent)).percent(),
                    1e-9);
        }
    }

    @Nested
    @Tag("integration")
    @Tag("headless-runtime")
    @DisplayName("Quad taxes override and effective rate")
    class QuadTaxAndEffectiveRate {
        @Order(1)
        @RegisterExtension
        final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

        @Order(2)
        @RegisterExtension
        final ProfileSessionFixture profile = ProfileSessionFixture.extension();

        @Order(3)
        @RegisterExtension
        final TestEventBusFixture eventBus = TestEventBusFixture.extension();

        @AfterEach
        void restoreQuadTaxesOverride() {
            TaxAPI.QUAD_TAXES_OVERRIDE.set(null);
            TaxAPI.QUAD_TAXES_OVERRIDE.reset();
        }

        @Test
        @DisplayName("falls back to mayor state when override is null and honors explicit overrides")
        void nullOverrideFallsBackToMayorStateWhileExplicitOverrideTakesPrecedence() {
            eventBus.register(new TaxAPI());
            MayorChangeEvent noMayor = Mockito.mock(MayorChangeEvent.class);
            Mockito.when(noMayor.getMayor()).thenReturn(null);
            eventBus.post(noMayor);

            TaxAPI.QUAD_TAXES_OVERRIDE.set(null);
            assertNull(TaxAPI.QUAD_TAXES_OVERRIDE.get());
            assertFalse(TaxAPI.isQuadTaxes());

            TaxAPI.QUAD_TAXES_OVERRIDE.set(true);
            assertTrue(TaxAPI.isQuadTaxes());

            TaxAPI.QUAD_TAXES_OVERRIDE.set(false);
            assertFalse(TaxAPI.isQuadTaxes());

            TaxAPI.QUAD_TAXES_OVERRIDE.set(null);
            assertFalse(TaxAPI.isQuadTaxes());
        }

        @ParameterizedTest(name = "tier={0}, quadTaxes={1} -> {2}%")
        @CsvSource(delimiter = '|', value = {
                "NOT_UPGRADED | false | 1.25",
                "NOT_UPGRADED | true  | 5.0",
                "FIRST_TIER   | false | 1.125",
                "FIRST_TIER   | true  | 4.5",
                "SECOND_TIER  | false | 1.0",
                "SECOND_TIER  | true  | 4.0"
        })
        @DisplayName("computes effective tax from Bazaar Flipper tier and Quad Taxes state")
        void computesEffectiveTaxFromFlipperTierAndQuadTaxes(
                PlayerAccountUpgrades.BazaarFlipper tier, boolean quadTaxes, double expectedPercent
        ) {
            ProfileKey key = profile.requireActiveProfile();
            profile.setFlipperTier(tier);
            TaxAPI.QUAD_TAXES_OVERRIDE.set(quadTaxes);

            assertEquals(expectedPercent, TaxAPI.effectiveTax(key).percent(), 1e-9);
        }
    }
}
