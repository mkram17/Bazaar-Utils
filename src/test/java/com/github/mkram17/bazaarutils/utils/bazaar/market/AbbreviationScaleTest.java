package com.github.mkram17.bazaarutils.utils.bazaar.market;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EmptySource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("AbbreviationScale")
class AbbreviationScaleTest {
    @BeforeAll
    void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Parsing")
    class Parsing {
        @ParameterizedTest(name = "\"{0}\" -> {1}")
        @DisplayName("parses comma-grouped and k/M/B-suffixed numbers")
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
        void parsesCommaGroupedAndSuffixedNumbers(String input, double expected) {
            assertEquals(expected, AbbreviationScale.parseDouble(input), 1e-6);
        }

        @ParameterizedTest(name = "\"{0}\" -> {1}")
        @DisplayName("parses and clamps integer counts")
        @CsvSource({
                "'1,234', 1234",
                "'1.4k', 1400",
                "'2.5M', 2500000",
                "'1.2B', 1200000000",
                "'§a3.5k', 3500",
                "'3.0B', 2147483647"
        })
        void parsesAndClampsIntegerCounts(String input, int expected) {
            assertEquals(expected, AbbreviationScale.parseInt(input));
        }

        @ParameterizedTest(name = "\"{0}\"")
        @DisplayName("rejects blank, negative, and malformed numeric tokens")
        @EmptySource
        @ValueSource(strings = {"   ", "-5", "-1.4k", "abc", "1.2.3", "1.4x", "1k2", "k"})
        void rejectsBlankNegativeAndMalformedNumericTokens(String invalid) {
            assertThrows(NumberFormatException.class, () -> AbbreviationScale.parseDouble(invalid));
            assertThrows(NumberFormatException.class, () -> AbbreviationScale.parseInt(invalid));
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Formatting and rollover")
    class FormattingAndRollover {
        @ParameterizedTest(name = "{0} (threshold {1}) -> \"{2}\"")
        @DisplayName("formats compacted values including scale rollovers")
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
        void formatsCompactedValuesIncludingScaleRollovers(double exactValue, double threshold, String expected) {
            assertEquals(expected, AbbreviationScale.format(exactValue, threshold));
        }

        @ParameterizedTest(name = "{0} ({1}dp, min {2}) -> \"{3}\"")
        @DisplayName("formats fixed decimals with minimum scale and rollover")
        @CsvSource({
                "500000.0, 2, MILLION, '0.50M'",
                "1500.0, 1, THOUSAND, '1.5k'",
                "999999.0, 2, THOUSAND, '1.00M'",
                "999999000.0, 2, MILLION, '1.00B'",
                "15000000000.0, 2, THOUSAND, '15.00B'"
        })
        void formatsFixedDecimalsWithMinimumScaleAndRollover(
                double exactValue, int decimals, AbbreviationScale minScale, String expected
        ) {
            assertEquals(expected, AbbreviationScale.formatFixed(exactValue, decimals, minScale));
        }

        @Test
        @DisplayName("formats NaN and Infinity literally without scale suffix")
        void formatsNonFiniteFixedValuesLiterally() {
            assertEquals("NaN", AbbreviationScale.formatFixed(Double.NaN, 2, AbbreviationScale.MILLION));
            assertEquals("Infinity", AbbreviationScale.formatFixed(Double.POSITIVE_INFINITY, 2, AbbreviationScale.BILLION));
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Suffix and magnitude lookup")
    class SuffixAndMagnitudeLookup {
        @ParameterizedTest(name = "\"{0}\" -> {1}")
        @DisplayName("resolves scale from trailing k/M/B suffix")
        @CsvSource({
                "'1.4k', THOUSAND",
                "'2M', MILLION",
                "'3b', BILLION"
        })
        void resolvesScaleFromTokenSuffix(String token, AbbreviationScale expected) {
            assertEquals(expected, AbbreviationScale.fromSuffix(token));
        }

        @ParameterizedTest(name = "token=\"{0}\" -> null")
        @DisplayName("returns null for null, empty, or unsuffixed tokens")
        @NullAndEmptySource
        @ValueSource(strings = {"123"})
        void returnsNullWhenSuffixIsAbsent(String token) {
            assertNull(AbbreviationScale.fromSuffix(token));
        }

        @ParameterizedTest(name = "value {0} -> {1}")
        @DisplayName("selects scale matching numeric magnitude")
        @CsvSource({
                "999999.0, THOUSAND",
                "1000000.0, MILLION",
                "1000000000.0, BILLION"
        })
        void selectsScaleForMagnitude(double value, AbbreviationScale expected) {
            assertEquals(expected, AbbreviationScale.forMagnitude(value));
        }

        @Test
        @DisplayName("exposes step, half-step, and divisor metadata")
        void exposesStepHalfStepAndDivisorMetadata() {
            assertEquals(100L, AbbreviationScale.THOUSAND.step());
            assertEquals(50L, AbbreviationScale.THOUSAND.halfStep());
            assertEquals(1_000_000L, AbbreviationScale.MILLION.divisor());
        }
    }
}
