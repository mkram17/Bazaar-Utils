package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.data.stored.ProfileFlagsStorage;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.features.debug.DebugDumps;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.assertions.DebugDumpAssertions;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.PlayerAccountUpgrades;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRate;
import com.github.mkram17.bazaarutils.utils.debug.DebugDocument;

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
import tech.thatgravyboat.skyblockapi.api.data.MayorCandidate;
import tech.thatgravyboat.skyblockapi.api.data.MayorPerk;
import tech.thatgravyboat.skyblockapi.api.data.MayorPerks;
import tech.thatgravyboat.skyblockapi.api.events.info.MayorChangeEvent;

import java.time.Duration;
import java.util.List;
import java.util.Set;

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

        @Order(4)
        @RegisterExtension
        final PlayerChatFixture playerChat = PlayerChatFixture.extension();

        @AfterEach
        void restoreQuadTaxesOverride() {
            TaxAPI.QUAD_TAXES_OVERRIDE.set(null);
            TaxAPI.QUAD_TAXES_OVERRIDE.reset();
            eventBus.register(new TaxAPI());
            eventBus.post(mayorEvent(Set.of()));
        }

        @Test
        @DisplayName("falls back to mayor state when override is null and honors explicit overrides")
        void nullOverrideFallsBackToMayorStateWhileExplicitOverrideTakesPrecedence() {
            eventBus.register(new TaxAPI());
            eventBus.post(mayorEvent(Set.of()));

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

        @Test
        @DisplayName("updates cached Quad Taxes state when MayorChangeEvent includes QUAD_TAXES perk")
        void updatesCachedQuadTaxesOnMayorChangeWithQuadTaxesPerk() {
            eventBus.register(new TaxAPI());
            eventBus.post(mayorEvent(Set.of(MayorPerks.INSTANCE.getQUAD_TAXES())));

            assertTrue(TaxAPI.isQuadTaxes());
            ProfileKey key = profile.requireActiveProfile();
            profile.setFlipperTier(PlayerAccountUpgrades.BazaarFlipper.NOT_UPGRADED);
            assertEquals(5.0, TaxAPI.effectiveTax(key).percent(), 1e-9);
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

        @Test
        @DisplayName("reconcileObservedTax persists detected tier changes, strips Quad Taxes, ignores unchanged and unknown rates")
        void reconcileObservedTaxHandlesUpdatesQuadTaxesNoopAndUnknownRates() {
            ProfileKey key = profile.requireActiveProfile();
            profile.setFlipperTier(PlayerAccountUpgrades.BazaarFlipper.NOT_UPGRADED);

            // Normal tier change
            TaxAPI.QUAD_TAXES_OVERRIDE.set(false);
            TaxAPI.reconcileObservedTax(TaxRate.ofPercent(1.125), key);
            assertEquals(PlayerAccountUpgrades.BazaarFlipper.FIRST_TIER, ProfileFlagsStorage.get(key).bazaarFlipperTier());
            assertEquals(1, playerChat.infoMessages().size());
            assertTrue(playerChat.infoMessages().getFirst().text().contains("FIRST_TIER"));

            // Unchanged tier is a no-op (no duplicate chat message)
            TaxAPI.reconcileObservedTax(TaxRate.ofPercent(1.125), key);
            assertEquals(1, playerChat.infoMessages().size());

            // Quad Taxes strips /4 before matching
            TaxAPI.QUAD_TAXES_OVERRIDE.set(true);
            TaxAPI.reconcileObservedTax(TaxRate.ofPercent(4.0), key);
            assertEquals(PlayerAccountUpgrades.BazaarFlipper.SECOND_TIER, ProfileFlagsStorage.get(key).bazaarFlipperTier());
            assertEquals(2, playerChat.infoMessages().size());
            assertTrue(playerChat.infoMessages().get(1).text().contains("SECOND_TIER"));

            // Unrecognized rate is ignored without changing stored tier or notifying chat
            TaxAPI.QUAD_TAXES_OVERRIDE.set(false);
            TaxAPI.reconcileObservedTax(TaxRate.ofPercent(3.33), key);
            assertEquals(PlayerAccountUpgrades.BazaarFlipper.SECOND_TIER, ProfileFlagsStorage.get(key).bazaarFlipperTier());
            assertEquals(2, playerChat.infoMessages().size());
        }

        @Test
        @DisplayName("warnTaxMisconfiguration emits throttled warning with expected key and interval")
        void warnTaxMisconfigurationUsesThrottledWarning() {
            TaxAPI.warnTaxMisconfiguration("Mismatch detected.");

            assertEquals(1, playerChat.throttledWarnings().size());
            PlayerChatFixture.ThrottledWarnCall call = playerChat.throttledWarnings().getFirst();
            assertEquals("tax-misconfiguration", call.key());
            assertEquals(Duration.ofMinutes(1), call.interval());
            assertTrue(call.message().contains("Mismatch detected."));
        }

        @Test
        @DisplayName("TaxAPI.DUMP renders Quad Taxes state and effective tax rate")
        void rendersTaxDump() {
            profile.setFlipperTier(PlayerAccountUpgrades.BazaarFlipper.FIRST_TIER);
            TaxAPI.QUAD_TAXES_OVERRIDE.set(true);

            DebugDumps dumps = new DebugDumps(List.of(TaxAPI.DUMP));
            DebugDocument doc = dumps.build(TaxAPI.DUMP);

            DebugDumpAssertions.assertLabeledDumpContains(
                    "tax",
                    doc.toPlainBody(),
                    "effective=true",
                    "override=true",
                    "4.500%");
        }

        private static MayorChangeEvent mayorEvent(Set<MayorPerk> activePerks) {
            MayorCandidate candidate = Mockito.mock(MayorCandidate.class);
            Mockito.when(candidate.getActivePerks()).thenReturn(activePerks);

            return new MayorChangeEvent(candidate, null);
        }
    }
}
