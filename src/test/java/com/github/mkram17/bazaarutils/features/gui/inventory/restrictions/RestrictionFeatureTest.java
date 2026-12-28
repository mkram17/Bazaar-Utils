package com.github.mkram17.bazaarutils.features.gui.inventory.restrictions;

import com.github.mkram17.bazaarutils.config.features.gui.InventoryConfig;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.assertions.LangAssertions;
import com.github.mkram17.bazaarutils.testsupport.config.features.gui.InventoryConfigFixture;
import com.github.mkram17.bazaarutils.utils.minecraft.item.SlotHighlight;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("RestrictionFeature & Co-op InventoryConfig")
class RestrictionFeatureTest {
    @RegisterExtension
    final InventoryConfigFixture config = InventoryConfigFixture.extension();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Feature enablement")
    class Enablement {
        @ParameterizedTest(name = "preset={0} -> instantSell={1}, sellSacks={2}, coopOrders={3}")
        @CsvSource(delimiter = '|', value = {
                "NULL           | false | false | false",
                "EMPTY          | false | false | false",
                "INSTANT_SELL   | true  | false | false",
                "SELL_SACKS     | false | true  | false",
                "COOP_ORDERS    | false | false | true",
                "DUPLICATE_COOP | false | false | true",
                "SELL_ONLY      | true  | true  | false",
                "ALL            | true  | true  | true"
        })
        @DisplayName("checks feature enablement safely across null, empty, single, duplicate, and combined arrays")
        void checksEnablementAcrossPresets(
                String preset,
                boolean expectedInstantSell,
                boolean expectedSellSacks,
                boolean expectedCoopOrders
        ) {
            RestrictionFeature[] features = switch (preset) {
                case "NULL" -> null;
                case "EMPTY" -> new RestrictionFeature[0];
                case "INSTANT_SELL" -> new RestrictionFeature[]{RestrictionFeature.INSTANT_SELL};
                case "SELL_SACKS" -> new RestrictionFeature[]{RestrictionFeature.SELL_SACKS};
                case "COOP_ORDERS" -> new RestrictionFeature[]{RestrictionFeature.COOP_ORDERS};
                case "DUPLICATE_COOP" -> new RestrictionFeature[]{RestrictionFeature.COOP_ORDERS, RestrictionFeature.COOP_ORDERS};
                case "SELL_ONLY" -> new RestrictionFeature[]{RestrictionFeature.INSTANT_SELL, RestrictionFeature.SELL_SACKS};
                case "ALL" -> RestrictionFeature.values();
                default -> throw new IllegalArgumentException(preset);
            };
            config.setEnabledFeatures(features);

            assertEquals(expectedInstantSell, RestrictionFeature.isEnabled(RestrictionFeature.INSTANT_SELL));
            assertEquals(expectedSellSacks, RestrictionFeature.isEnabled(RestrictionFeature.SELL_SACKS));
            assertEquals(expectedCoopOrders, RestrictionFeature.isEnabled(RestrictionFeature.COOP_ORDERS));
        }
    }

    @Nested
    @DisplayName("Translations and config defaults")
    class TranslationsAndDefaults {
        @ParameterizedTest(name = "{0}")
        @EnumSource(RestrictionFeature.class)
        @DisplayName("defines en_us entries matching each RestrictionFeature translation key and tooltip")
        void definesLangEntriesForAllFeatures(RestrictionFeature feature) {
            String key = feature.getTranslationKey();
            assertEquals(key, feature.getTooltip().getString());
            LangAssertions.assertResolves(feature);
        }

        @Test
        @DisplayName("keeps INSTANT_SELL translation key and tooltip locale-independent under Turkish locale")
        void keepsTranslationKeyLocaleIndependent() {
            Locale previous = Locale.getDefault();
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            try {
                String expected = "bazaarutils.restrictions.target.instant_sell.label";
                assertEquals(expected, RestrictionFeature.INSTANT_SELL.getTranslationKey());
                assertEquals(expected, RestrictionFeature.INSTANT_SELL.getTooltip().getString());
            } finally {
                Locale.setDefault(previous);
            }
        }

        @Test
        @DisplayName("defines expected co-op highlight defaults and en_us lang entries")
        void definesCoopHighlightDefaultsAndLangEntries() {
            assertTrue(InventoryConfig.Highlights.ORDER_COOP_HIGHLIGHT_TOGGLE);
            assertEquals(SlotHighlight.HighlightStyle.BORDER, InventoryConfig.Highlights.ORDER_COOP_HIGHLIGHT_STYLE);
            assertEquals(0xFF55FFFF, InventoryConfig.Highlights.ORDER_COOP_HIGHLIGHT_COLOR);
            assertEquals(0, InventoryConfig.RestrictionRules.RESTRICTIONS_ENABLED_FEATURES.length);

            LangAssertions.assertHasAllKeys(
                    "bazaarutils.config.inventory.highlights.order_coop_highlight.separator.label",
                    "bazaarutils.config.inventory.highlights.order_coop_highlight.enabled.label",
                    "bazaarutils.config.inventory.highlights.order_coop_highlight.enabled.hint",
                    "bazaarutils.restrictions.target.coop_orders.label"
            );
        }
    }
}
