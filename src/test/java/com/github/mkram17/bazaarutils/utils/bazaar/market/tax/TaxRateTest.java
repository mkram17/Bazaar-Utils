package com.github.mkram17.bazaarutils.utils.bazaar.market.tax;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("TaxRate")
class TaxRateTest {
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
    @ValueSource(doubles = {-0.01, 100.0, 120.0, Double.NaN, Double.POSITIVE_INFINITY})
    @DisplayName("rejects negative, >=100%, and non-finite tax percentages")
    void rejectsInvalidTaxPercentages(double invalidPercent) {
        assertThrows(IllegalArgumentException.class, () -> TaxRate.ofPercent(invalidPercent));
    }
}
