package com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls;

import com.github.mkram17.bazaarutils.config.features.gui.InventoryConfig;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.RestrictionTarget;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.assertions.LangAssertions;
import com.github.mkram17.bazaarutils.testsupport.config.features.gui.InventoryConfigFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.MarketDataFixture;
import com.github.mkram17.bazaarutils.testsupport.features.gui.inventory.restrictions.RestrictionFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("RestrictionControl")
class RestrictionControlTest {
    @BeforeAll
    void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Numeric double restriction rules")
    class DoubleRules {
        private @Nullable MarketDataFixture market;

        @BeforeAll
        void setUpMarket() {
            market = new MarketDataFixture();
        }

        @AfterAll
        void tearDownMarket() {
            if (market != null) {
                market.close();
            }
        }

        @ParameterizedTest(name = "{0} threshold={1} -> restricted={2}")
        @DisplayName("uses total order value and excludes strict equality")
        @CsvSource({
                "PRICE, 99, true", "PRICE, 100, false", "PRICE, 101, false",
                "VOLUME, 9, true", "VOLUME, 10, false", "VOLUME, 11, false"
        })
        void numericRulesUseTotalValueAndExcludeEquality(NumericRestrictBy rule, double threshold, boolean expected) {
            var item = OrderInfo.of("Mithril", "MITHRIL", TransactionType.Side.BUY, 10.0, 10, true);
            assertEquals(expected, new DoubleRestrictionControl(rule, threshold).shouldRestrict(item));
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("String name restriction rules")
    class StringRules {
        private @Nullable MarketDataFixture market;

        @BeforeAll
        void setUpMarket() {
            market = new MarketDataFixture();
        }

        @AfterAll
        void tearDownMarket() {
            if (market != null) {
                market.close();
            }
        }

        @ParameterizedTest(name = "rule=\"{0}\" -> restricted={1}")
        @DisplayName("requires exact full display name match ignoring case")
        @CsvSource({"enchanted mithril, true", "MITHRIL, false", "Enchanted, false", "Enchanted Mithril Ore, false"})
        void nameRulesRequireTheFullNameIgnoringCase(String ruleName, boolean expected) {
            var item = OrderInfo.of("Enchanted Mithril", "ENCHANTED_MITHRIL", TransactionType.Side.BUY, 10.0, 10, true);
            assertEquals(expected, new StringRestrictionControl(ruleName).shouldRestrict(item));
        }
    }

    @Nested
    @DisplayName("Target applicability")
    class TargetApplicability {
        @Test
        @DisplayName("applies numeric and name rules only to configured restriction targets")
        void numericAndNameRulesOnlyApplyToConfiguredTargets() {
            var numeric = new DoubleRestrictionControl(NumericRestrictBy.PRICE, 100);
            var named = new StringRestrictionControl("Mithril");
            for (RestrictionControl<?> control : new RestrictionControl<?>[]{numeric, named}) {
                assertTrue(control.appliesTo(RestrictionTarget.INSTANT_SELL));
                assertTrue(control.appliesTo(RestrictionTarget.SELL_SACKS));
            }
            numeric.setTargets(new RestrictionTarget[]{RestrictionTarget.INSTANT_SELL});
            named.setTargets(new RestrictionTarget[]{RestrictionTarget.SELL_SACKS});
            assertTrue(numeric.appliesTo(RestrictionTarget.INSTANT_SELL));
            assertFalse(numeric.appliesTo(RestrictionTarget.SELL_SACKS));
            assertTrue(named.appliesTo(RestrictionTarget.SELL_SACKS));
            assertFalse(named.appliesTo(RestrictionTarget.INSTANT_SELL));
        }

        @Test
        @DisplayName("returns false when targets array is null")
        void returnsFalseWhenTargetsArrayIsNull() {
            var numeric = new DoubleRestrictionControl(NumericRestrictBy.PRICE, 100);
            var named = new StringRestrictionControl("Mithril");
            numeric.setTargets(null);
            named.setTargets(null);

            for (RestrictionControl<?> control : new RestrictionControl<?>[]{numeric, named}) {
                assertFalse(control.appliesTo(RestrictionTarget.INSTANT_SELL));
                assertFalse(control.appliesTo(RestrictionTarget.SELL_SACKS));
            }
        }
    }

    @Nested
    @DisplayName("Presentation and target formatting")
    class PresentationAndFormatting {
        @Test
        @DisplayName("formats rule descriptions, config entry titles, descriptions, and target lists")
        void formatsDescriptionsTitlesAndTargets() {
            var priceRule = new DoubleRestrictionControl(NumericRestrictBy.PRICE, 250.5);
            var volumeRule = new DoubleRestrictionControl(NumericRestrictBy.VOLUME, 64);
            var nameRule = new StringRestrictionControl("Booster Cookie");

            assertEquals("PRICE > 250.5", priceRule.describeRule());
            assertEquals("Blocks if total price > 250.5", priceRule.getTitle(0).getString());
            assertEquals("Applies to: Instant Sell, Sell Sacks", priceRule.getDescription(0).getString());

            assertEquals("VOLUME > 64.0", volumeRule.describeRule());
            assertEquals("Blocks if volume held > 64.0", volumeRule.getTitle(0).getString());

            assertEquals("NAME: Booster Cookie", nameRule.describeRule());
            assertEquals("Blocks items matching \"Booster Cookie\"", nameRule.getTitle(0).getString());

            priceRule.setTargets(new RestrictionTarget[]{RestrictionTarget.INSTANT_SELL});
            assertEquals("Instant Sell", priceRule.formatTargets());

            priceRule.setTargets(new RestrictionTarget[]{RestrictionTarget.SELL_SACKS});
            assertEquals("Sell Sacks", priceRule.formatTargets());

            priceRule.setTargets(new RestrictionTarget[0]);
            assertEquals("None", priceRule.formatTargets());

            priceRule.setTargets(null);
            assertEquals("None", priceRule.formatTargets());
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("anyMatch and InventoryConfig rule filtering")
    class AnyMatchAndConfigFiltering {
        private @Nullable MarketDataFixture market;

        @BeforeAll
        void setUpMarket() {
            market = new MarketDataFixture();
        }

        @AfterAll
        void tearDownMarket() {
            if (market != null) {
                market.close();
            }
        }

        @Test
        @DisplayName("matches any eligible item in a list and filters config rules in numeric-then-string order")
        void matchesAnyItemAndFiltersConfigRules() {
            var cheap = RestrictionFixtures.order("Coal", "COAL", 1.0, 10);
            var pricey = RestrictionFixtures.order("Diamond", "DIAMOND", 50.0, 10);
            var priceRule = RestrictionFixtures.priceAbove(100).targets(RestrictionTarget.INSTANT_SELL).build();
            var sacksRule = RestrictionFixtures.volumeAbove(5).targets(RestrictionTarget.SELL_SACKS).build();
            var sharedNameRule = RestrictionFixtures.named("Diamond").build();

            assertFalse(priceRule.anyMatch(List.of()));
            assertFalse(priceRule.anyMatch(List.of(cheap)));
            assertTrue(priceRule.anyMatch(List.of(cheap, pricey)));

            try (var config = new InventoryConfigFixture()) {
                config.setNumericRules(priceRule, sacksRule)
                        .setStringRules(sharedNameRule);

                assertEquals(
                        List.of(priceRule, sharedNameRule),
                        InventoryConfig.RestrictionRules.restrictors(RestrictionTarget.INSTANT_SELL));
                assertEquals(
                        List.of(sacksRule, sharedNameRule),
                        InventoryConfig.RestrictionRules.restrictors(RestrictionTarget.SELL_SACKS));
            }
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Co-op peer restriction controls")
    class CoopRules {
        private @Nullable MarketDataFixture market;

        @BeforeAll
        void setUpMarket() {
            market = new MarketDataFixture();
        }

        @AfterAll
        void tearDownMarket() {
            if (market != null) {
                market.close();
            }
        }

        @Test
        @DisplayName("formats named and unnamed peer descriptions, reports no targets, and restricts unconditionally")
        void formatsDescriptionsAndRestrictsUnconditionally() {
            var named = CoopRestrictionControl.of(OrderAttribution.CoopPeer.of("Alice"));
            var unknown = CoopRestrictionControl.of(OrderAttribution.CoopPeer.UNKNOWN);
            var item = RestrictionFixtures.order("Mithril", "MITHRIL", 10.0, 10);

            assertEquals(CoopRestrictionControl.Rule.COOP_PEER, named.getRule());
            assertEquals(CoopRestrictionControl.Rule.COOP_PEER, unknown.getRule());
            assertEquals("CO-OP PEER (Alice)", named.describeRule());
            assertEquals("CO-OP PEER", unknown.describeRule());

            for (CoopRestrictionControl control : new CoopRestrictionControl[]{named, unknown}) {
                assertEquals(0, control.getTargets().length);
                assertEquals("None", control.formatTargets());
                assertTrue(control.shouldRestrict(item));
                assertFalse(control.anyMatch(List.of()));
                assertTrue(control.anyMatch(List.of(item)));
            }
        }

        @ParameterizedTest(name = "appliesTo({0}) == false")
        @EnumSource(RestrictionTarget.class)
        @DisplayName("never applies to user-configured restriction targets or leaks into restrictors()")
        void neverAppliesToConfiguredTargets(RestrictionTarget target) {
            var named = CoopRestrictionControl.of(OrderAttribution.CoopPeer.of("Alice"));
            var unknown = CoopRestrictionControl.of(OrderAttribution.CoopPeer.UNKNOWN);
            assertFalse(named.appliesTo(target));
            assertFalse(unknown.appliesTo(target));

            var priceRule = RestrictionFixtures.priceAbove(100).targets(target).build();
            try (var config = new InventoryConfigFixture()) {
                config.setNumericRules(priceRule).setStringRules();
                var resolved = InventoryConfig.RestrictionRules.restrictors(target);
                assertEquals(List.of(priceRule), resolved);
                assertTrue(resolved.stream().noneMatch(CoopRestrictionControl.class::isInstance));
            }
        }
    }

    @Nested
    @DisplayName("Translation keys")
    class TranslationKeys {
        @Test
        @DisplayName("defines en_us entries for RestrictionTarget labels and tooltips")
        void definesLangEntriesForTargets() {
            for (RestrictionTarget target : RestrictionTarget.values()) {
                String key = target.getTranslationKey();
                assertTrue(target.getTooltip().getString().equals(key),
                        () -> "Expected translatable tooltip key " + key);
                LangAssertions.assertResolves(target);
            }
        }

        @Test
        @DisplayName("defines en_us entries for NumericRestrictBy labels")
        void definesLangEntriesForNumericRestrictBy() {
            LangAssertions.assertResolvesEnum(NumericRestrictBy.class);
        }
    }
}
