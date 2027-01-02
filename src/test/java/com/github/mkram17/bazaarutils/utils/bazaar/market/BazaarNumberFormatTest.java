package com.github.mkram17.bazaarutils.utils.bazaar.market;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Tag("unit")
@DisplayName("BazaarNumberFormat")
class BazaarNumberFormatTest {
    @BeforeAll
    void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Parsing")
    class Parsing {
        @ParameterizedTest(name = "\"{0}\" -> {1}")
        @CsvSource({
                "'1,234.5', 1234.5",
                "'.5', 0.5",
                "'1.4k', 1400.0",
                "'1.4K', 1400.0",
                "'2.5M', 2500000.0",
                "'1.2B', 1200000000.0",
                "'§65.5k', 5500.0",
                "'  12,345  ', 12345.0"
        })
        @DisplayName("parses comma-grouped and k/M/B-suffixed numbers")
        void parsesCommaGroupedAndSuffixedNumbers(String input, double expected) {
            assertEquals(expected, BazaarNumberFormat.parseDouble(input), 1e-6);
        }

        @ParameterizedTest(name = "\"{0}\" -> {1}")
        @CsvSource({
                "'1,234', 1234",
                "'1.4k', 1400",
                "'2.5M', 2500000",
                "'1.2B', 1200000000",
                "'§a3.5k', 3500",
                "'3.0B', 2147483647"
        })
        @DisplayName("parses and clamps integer counts")
        void parsesAndClampsIntegerCounts(String input, int expected) {
            assertEquals(expected, BazaarNumberFormat.parseInt(input));
        }

        @ParameterizedTest(name = "\"{0}\"")
        @EmptySource
        @ValueSource(strings = {"   ", "-5", "-1.4k", "abc", "1.2.3", "1.4x", "1k2", "k"})
        @DisplayName("rejects blank, negative, and malformed numeric tokens")
        void rejectsBlankNegativeAndMalformedNumericTokens(String invalid) {
            assertTrue(BazaarNumberFormat.tryParseDouble(invalid).isEmpty());
            assertTrue(BazaarNumberFormat.tryParseInt(invalid).isEmpty());
            assertThrows(NumberFormatException.class, () -> BazaarNumberFormat.parseDouble(invalid));
            assertThrows(NumberFormatException.class, () -> BazaarNumberFormat.parseInt(invalid));
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Formatting and rollover")
    class FormattingAndRollover {
        @ParameterizedTest(name = "{0} (threshold {1}) -> \"{2}\"")
        @CsvSource({
                "999.0, 1000.0, '999'",
                "1000.0, 1000.0, '1k'",
                "1429.0, 1000.0, '1.4k'",
                "1450.0, 1000.0, '1.5k'",
                "2000.0, 1000.0, '2k'",
                "1500000.0, 1000.0, '1.5M'",
                "2000000000.0, 1000.0, '2B'",
                "999990.0, 1000.0, '1M'",
                "999990000.0, 1000.0, '1B'",
                "1500000000000.0, 1000.0, '1500B'"
        })
        @DisplayName("formats compacted values including scale rollovers")
        void formatsCompactedValuesIncludingScaleRollovers(double exactValue, double threshold, String expected) {
            assertEquals(expected, BazaarNumberFormat.format(exactValue, threshold));
        }
    }
}
