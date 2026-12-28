package com.github.mkram17.bazaarutils.testsupport.assertions;

import com.github.mkram17.bazaarutils.data.bazaar.activity.BazaarActivityRecord;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.bazaar.activity.BazaarActivityPrunedEvent;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRate;

import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/** Domain-level JUnit assertions for {@link BazaarActivityRecord} and {@link BazaarActivityPrunedEvent}. */
public final class ActivityAssertions {
    private ActivityAssertions() {}

    // ── Public API ────────────────────────────────────────────────────────────

    public static @NotNull BazaarActivityRecord.BuyOrderActivity assertBuyOrderActivity(
            @NotNull BazaarActivityRecord record,
            int expectedFilled,
            int expectedClaimed,
            int expectedFlipped
    ) {
        BazaarActivityRecord.BuyOrderActivity buy = assertInstanceOf(BazaarActivityRecord.BuyOrderActivity.class, record, "Expected BuyOrderActivity");
        assertEquals(expectedFilled, buy.filledAmount(), "Unexpected filledAmount");
        assertEquals(expectedClaimed, buy.claimedAmount(), "Unexpected claimedAmount");
        assertEquals(expectedFlipped, buy.flippedAmount(), "Unexpected flippedAmount");
        assertEquals(expectedClaimed - expectedFlipped, buy.playerClaimedAmount(), "Unexpected playerClaimedAmount");

        return buy;
    }

    public static @NotNull BazaarActivityRecord.FlipSellActivity assertFlipSellActivity(
            @NotNull BazaarActivityRecord record,
            @NotNull UUID expectedSourceOrderId,
            @NotNull PriceInfo expectedSourcePrice
    ) {
        BazaarActivityRecord.FlipSellActivity flip = assertInstanceOf(BazaarActivityRecord.FlipSellActivity.class, record, "Expected FlipSellActivity");
        assertEquals(expectedSourceOrderId, flip.origin().sourceOrderId(), "Unexpected flip sourceOrderId");
        assertEquals(expectedSourcePrice, flip.origin().sourcePrice(), "Unexpected flip sourcePrice");

        return flip;
    }

    public static @NotNull BazaarActivityRecord.InstantBuy assertInstantBuy(
            @NotNull BazaarActivityRecord record,
            @NotNull String expectedProductId,
            double expectedTotalCoins,
            int expectedVolume
    ) {
        BazaarActivityRecord.InstantBuy buy = assertInstanceOf(BazaarActivityRecord.InstantBuy.class, record, "Expected InstantBuy");
        assertEquals(expectedProductId, buy.productId(), "Unexpected productId");
        assertEquals(expectedTotalCoins, buy.totalCoins(), 1e-6, "Unexpected totalCoins");
        assertEquals(expectedVolume, buy.volume(), "Unexpected volume");

        return buy;
    }

    public static @NotNull BazaarActivityRecord.InstantSell assertInstantSell(
            @NotNull BazaarActivityRecord record,
            @NotNull String expectedProductId,
            double expectedNetCoins,
            @NotNull TaxRate expectedTaxRate,
            int expectedVolume
    ) {
        BazaarActivityRecord.InstantSell sell = assertInstanceOf(BazaarActivityRecord.InstantSell.class, record, "Expected InstantSell");
        assertEquals(expectedProductId, sell.productId(), "Unexpected productId");
        assertEquals(expectedNetCoins, sell.netCoins(), 1e-6, "Unexpected netCoins");
        assertEquals(expectedTaxRate, sell.taxRate(), "Unexpected taxRate");
        assertEquals(expectedVolume, sell.volume(), "Unexpected volume");

        return sell;
    }

    public static void assertPrunedEvent(
            @NotNull BazaarActivityPrunedEvent event,
            @NotNull ProfileKey expectedProfile,
            @NotNull List<UUID> expectedRecordIds
    ) {
        assertEquals(expectedProfile, event.getProfileKey(), "Unexpected pruned event profileKey");
        assertEquals(
                expectedRecordIds,
                event.getPrunedRecords().stream().map(BazaarActivityRecord::id).toList(),
                "Unexpected pruned record IDs"
        );
    }
}
