package com.github.mkram17.bazaarutils.data.bazaar;

import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BazaarDataRegistryFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("BazaarDataQuery — product-scoped generation")
class BazaarDataQueryTest {
    @RegisterExtension
    final BazaarDataRegistryFixture registry = BazaarDataRegistryFixture.extension();

    @Test
    @DisplayName("generation(productId) advances only when that product registers or changes tradable levels")
    void productGenerationIsolatesPerProduct() {
        Generation mithrilGen = BazaarDataQuery.generation("MITHRIL");
        Generation marketGen = BazaarDataQuery.generation();

        Object missingMithril = mithrilGen.capture();
        Object initialMarket = marketGen.capture();

        // Registering and updating an unrelated product advances marketGen, not mithrilGen.
        BookFixtures.product("DIAMOND").apiAt(1_000L).bid(100.0, 64, 1).seed();
        assertTrue(mithrilGen.isCurrent(missingMithril));
        assertFalse(marketGen.isCurrent(initialMarket));

        // Seeding MITHRIL advances mithrilGen.
        BookFixtures.product("MITHRIL").apiAt(1_000L).bid(10.0, 64, 1).seed();
        assertFalse(mithrilGen.isCurrent(missingMithril));
        Object mithrilV1 = mithrilGen.capture();

        // No-op repeat keeps mithrilGen current.
        BookFixtures.product("MITHRIL").apiAt(2_000L).bid(10.0, 64, 1).seed();
        assertTrue(mithrilGen.isCurrent(mithrilV1));

        // Price change advances mithrilGen.
        BookFixtures.product("MITHRIL").apiAt(3_000L).bid(12.0, 64, 1).seed();
        assertFalse(mithrilGen.isCurrent(mithrilV1));
    }
}
