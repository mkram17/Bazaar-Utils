package com.github.mkram17.bazaarutils.utils;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("NumberScale")
class NumberScaleTest {

    @Nested
    @DisplayName("Suffix and magnitude lookup")
    class SuffixAndMagnitudeLookup {
        @ParameterizedTest(name = "\"{0}\" -> {1}")
        @DisplayName("resolves scale from trailing k/M/B suffix")
        @CsvSource(delimiter = '|', value = {
                "1.4k | THOUSAND",
                "2M   | MILLION",
                "3b   | BILLION"
        })
        void resolvesScaleFromTokenSuffix(String token, NumberScale expected) {
            assertEquals(expected, NumberScale.fromSuffix(token));
        }

        @ParameterizedTest(name = "token=\"{0}\" -> null")
        @DisplayName("returns null for null, empty, or unsuffixed tokens")
        @NullAndEmptySource
        @ValueSource(strings = {"123"})
        void returnsNullWhenSuffixIsAbsent(String token) {
            assertNull(NumberScale.fromSuffix(token));
        }

        @ParameterizedTest(name = "value {0} -> {1}")
        @DisplayName("selects scale matching numeric magnitude for positive and negative values")
        @CsvSource(delimiter = '|', value = {
                "999999.0      | THOUSAND",
                "1000000.0     | MILLION",
                "1000000000.0  | BILLION",
                "-999999.0     | THOUSAND",
                "-1000000.0    | MILLION",
                "-1000000000.0 | BILLION"
        })
        void selectsScaleForMagnitude(double value, NumberScale expected) {
            assertEquals(expected, NumberScale.forMagnitude(value));
        }
    }

    @Nested
    @DisplayName("Formatting")
    class Formatting {
        @ParameterizedTest(name = "{0} -> \"{1}\"")
        @DisplayName("formats compact integer-truncated lowercase k/m/b labels including negatives and Long.MIN_VALUE")
        @CsvSource(delimiter = '|', value = {
                "0                    | 0",
                "999                  | 999",
                "1000                 | 1k",
                "1999                 | 1k",
                "1500000              | 1m",
                "2500000000           | 2b",
                "-500                 | -500",
                "-999                 | -999",
                "-1000                | -1k",
                "-1999                | -1k",
                "-1500000             | -1m",
                "-2500000000          | -2b",
                "-9223372036854775808 | -9223372036b"
        })
        void formatsCompactLowercaseLabels(long count, String expected) {
            assertEquals(expected, NumberScale.formatCompact(count));
        }

        @ParameterizedTest(name = "{0} ({1}dp, min {2}) -> \"{3}\"")
        @DisplayName("formats fixed decimals with minimum scale and rollover including negatives")
        @CsvSource(delimiter = '|', value = {
                "500000.0       | 2 | MILLION  | 0.50M",
                "1500.0         | 1 | THOUSAND | 1.5k",
                "999999.0       | 2 | THOUSAND | 1.00M",
                "999999000.0    | 2 | MILLION  | 1.00B",
                "15000000000.0  | 2 | THOUSAND | 15.00B",
                "-500000.0      | 2 | MILLION  | -0.50M",
                "-1500.0        | 1 | THOUSAND | -1.5k",
                "-999999.0      | 2 | THOUSAND | -1.00M",
                "-999999000.0   | 2 | MILLION  | -1.00B",
                "-15000000000.0 | 2 | THOUSAND | -15.00B"
        })
        void formatsFixedDecimalsWithMinimumScaleAndRollover(
                double exactValue, int decimals, NumberScale minScale, String expected
        ) {
            assertEquals(expected, NumberScale.formatFixed(exactValue, decimals, minScale));
        }

        @Test
        @DisplayName("formats NaN and Infinity literally without scale suffix")
        void formatsNonFiniteFixedValuesLiterally() {
            assertEquals("NaN", NumberScale.formatFixed(Double.NaN, 2, NumberScale.MILLION));
            assertEquals("Infinity", NumberScale.formatFixed(Double.POSITIVE_INFINITY, 2, NumberScale.BILLION));
            assertEquals("-Infinity", NumberScale.formatFixed(Double.NEGATIVE_INFINITY, 2, NumberScale.BILLION));
        }
    }
}
