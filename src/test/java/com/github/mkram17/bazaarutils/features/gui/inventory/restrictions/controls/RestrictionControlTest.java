package com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls;

import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.RestrictionTarget;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.MarketDataFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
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
    }
}
