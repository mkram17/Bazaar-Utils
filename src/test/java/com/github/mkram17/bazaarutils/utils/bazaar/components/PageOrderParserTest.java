package com.github.mkram17.bazaarutils.utils.bazaar.components;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversionsTestBridge;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.PlayerAccountUpgrades.BazaarFlipper;
import com.github.mkram17.bazaarutils.utils.bazaar.components.order.ParsedPageOrder;
import com.github.mkram17.bazaarutils.utils.bazaar.market.AbbreviationScale;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.UnitCount;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxContext;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("PageOrderParser")
class PageOrderParserTest {
    private static final int CONTAINER_SIZE = 54;
    private static final int BUY_SLOT = 19;
    private static final int SELL_SLOT = 10;
    private static final long OBSERVED_AT = 10_000_000L;
    private static final BazaarDataOrigin.OrdersScreen ORIGIN = new BazaarDataOrigin.OrdersScreen(OBSERVED_AT, "orders");

    @Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @Order(2)
    @RegisterExtension
    final ProfileSessionFixture profileSession = ProfileSessionFixture.extension();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void setUp() {
        BazaarConversionsTestBridge.seedDefaults(Map.of());
        profileSession.setFlipperTier(BazaarFlipper.NOT_UPGRADED);
        TaxContext.QUAD_TAXES_OVERRIDE.set(false);
    }

    @AfterEach
    void tearDown() {
        TaxContext.QUAD_TAXES_OVERRIDE.reset();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Basic order and offer lore")
    class BasicOrderAndOfferLore {
        @Test
        @DisplayName("BUY abbreviated partial without breakdown keeps Truncated fill and clamps exact claim")
        void buyAbbreviatedPartialWithoutBreakdownKeepsTruncatedFillAndClampsExactClaim() {
            var item = ItemInfoFixtures.itemInfo(BUY_SLOT, "§a§lBUY §fFig Log",
                    "§7Order amount: §a71,680x",
                    "§7Filled: §a1.4k§7/71.7k (§e2%§7)",
                    "§7Price per unit: §62.8 coins",
                    "§eYou have §a1,429 items §eto claim!");

            var parsed = parseSingle(item, false);
            assertEquals(1, parsed.size());
            var order = parsed.getFirst();
            assertEquals("FIG_LOG", order.info().getProductId());
            assertEquals(TransactionType.Side.BUY, order.info().getTransaction().getSide());
            assertEquals(UnitCount.fromItemWire(1_429, "1.4k"), order.fill());
            assertEquals(UnitCount.exact(1_429), order.claimable());
            assertEquals(OrderAttribution.Self.INSTANCE, order.attribution());
        }

        @Test
        @DisplayName("BUY 100%! full fill sets Exact fill and TruncatedItems claimable")
        void buyFullFillMarkerSetsExactFillAndTruncatedItemsClaimable() {
            var item = ItemInfoFixtures.itemInfo(BUY_SLOT, "BUY Fig Log",
                    "Order amount: 71,680x",
                    "Filled: 71.7k/71.7k 100%!",
                    "Price per unit: 2.8 coins",
                    "You have 71.7k items to claim!");

            var parsed = parseSingle(item, false);
            assertEquals(1, parsed.size());
            var order = parsed.getFirst();
            assertEquals(UnitCount.exact(71_680), order.fill());
            assertEquals(UnitCount.fromItemWire(71_680, "71.7k"), order.claimable());
            assertInstanceOf(OrderStatus.Filled.class, order.observedStatus());
        }

        @Test
        @DisplayName("SELL singular coin claim line parses cleanly")
        void sellSingularCoinClaimLineParsesCleanly() {
            var item = ItemInfoFixtures.itemInfo(SELL_SLOT, "SELL Mithril",
                    "Offer amount: 16x",
                    "Filled: 1/16 (6%)",
                    "Price per unit: 1.0 coins",
                    "You have 1 coin to claim!");

            var parsed = parseSingle(item, false);
            assertEquals(1, parsed.size());
            var order = parsed.getFirst();
            assertEquals(UnitCount.exact(1), order.fill());
            assertEquals(UnitCount.exact(1), order.claimable());
        }
    }

    @Nested
    @DisplayName("Contributor breakdown and fill clamping")
    class ContributorBreakdownAndClamping {
        @Test
        @DisplayName("complete contributor breakdown with now token upgrades abbreviated fill to Exact")
        void completeContributorBreakdownUpgradesAbbreviatedFillToExact() {
            var item = ItemInfoFixtures.itemInfo(BUY_SLOT, "BUY Fig Log",
                    "Order amount: 10,000x",
                    "Filled: 1.4k/10k (14%)",
                    "Price per unit: 3.0 coins",
                    "Vendors:",
                    "- 1,024x [VIP+] FiendChil now",
                    "- 400x [MVP+] ZavenLoth 1h ago");

            var parsed = parseSingle(item, false);
            assertEquals(1, parsed.size());
            var order = parsed.getFirst();
            assertEquals(UnitCount.exact(1_424), order.fill());
            assertFalse(order.contributors().truncated());
            assertEquals(2, order.contributors().contributions().size());
        }

        @Test
        @DisplayName("contributor breakdown with +N others fails safe to truncated")
        void contributorBreakdownWithOthersMarkerFailsSafeToTruncated() {
            var item = ItemInfoFixtures.itemInfo(BUY_SLOT, "BUY Fig Log",
                    "Order amount: 10,000x",
                    "Filled: 1.4k/10k (14%)",
                    "Price per unit: 3.0 coins",
                    "Vendors:",
                    "- 1,000x FiendChil now",
                    "+ 2 others");

            var parsed = parseSingle(item, false);
            assertEquals(1, parsed.size());
            var order = parsed.getFirst();
            assertTrue(order.contributors().truncated());
            assertEquals(UnitCount.fromItemWire(1_400, "1.4k"), order.fill());
        }

        @Test
        @DisplayName("unrecognized bullet inside contributor block fails safe to truncated")
        void unrecognizedContributorBulletFailsSafeToTruncated() {
            var item = ItemInfoFixtures.itemInfo(BUY_SLOT, "BUY Fig Log",
                    "Order amount: 10,000x",
                    "Filled: 1.4k/10k (14%)",
                    "Price per unit: 3.0 coins",
                    "Customers:",
                    "- 1,000x FiendChil now",
                    "- unexpected format line");

            var parsed = parseSingle(item, false);
            assertEquals(1, parsed.size());
            assertTrue(parsed.getFirst().contributors().truncated());
            assertTrue(parsed.getFirst().fill().isTruncated());
        }

        @Test
        @DisplayName("abbreviated partial without exact breakdown clamps fill below totalAmount")
        void abbreviatedPartialWithoutBreakdownClampsFillBelowTotalAmount() {
            var item = ItemInfoFixtures.itemInfo(SELL_SLOT, "SELL Fig Log",
                    "Offer amount: 10,000x",
                    "Filled: 10k/10k (99%)",
                    "Price per unit: 5.0 coins",
                    "You have 49.4k coins to claim!");

            var parsed = parseSingle(item, false);
            assertEquals(1, parsed.size());
            assertEquals(UnitCount.fromItemWire(9_999, "10k"), parsed.getFirst().fill());
        }

        @Test
        @DisplayName("exact full BUY item claim promotes abbreviated 99% order to Exact fill")
        void exactFullBuyItemClaimPromotesAbbreviatedOrderToExactFill() {
            var item = ItemInfoFixtures.itemInfo(BUY_SLOT, "BUY Fig Log",
                    "Order amount: 5,000x",
                    "Filled: 5.0k/5.0k (99%)",
                    "Price per unit: 5.0 coins",
                    "You have 5,000 items to claim!");

            var parsed = parseSingle(item, false);
            assertEquals(1, parsed.size());
            assertEquals(UnitCount.exact(5_000), parsed.getFirst().fill());
        }
    }

    @Nested
    @DisplayName("Claimable extraction and tax inversion")
    class ClaimableExtractionAndTaxes {
        @Test
        @DisplayName("SELL abbreviated coins reverses normal 1.25% tax into TruncatedCoins")
        void sellAbbreviatedCoinsReversesStandardTaxIntoTruncatedCoins() {
            var item = ItemInfoFixtures.itemInfo(SELL_SLOT, "SELL Enchanted Coal",
                    "Offer amount: 2,000x",
                    "Filled: 1.0k/2.0k (50%)",
                    "Price per unit: 10.0 coins",
                    "You have 9.8k coins to claim!");

            var parsed = parseSingle(item, false);
            assertEquals(1, parsed.size());
            UnitCount claimable = parsed.getFirst().claimable();
            assertTrue(claimable.isTruncated());
            int expectedAmount = (int) Math.round(9_800.0 / 9.875);
            assertEquals(UnitCount.fromCoinWire(expectedAmount, 9.875, AbbreviationScale.THOUSAND), claimable);
        }

        @Test
        @DisplayName("SELL abbreviated coins reverses Quad Taxes (4x = 5.0%)")
        void sellAbbreviatedCoinsReversesQuadTaxes() {
            TaxContext.QUAD_TAXES_OVERRIDE.set(true);
            var item = ItemInfoFixtures.itemInfo(SELL_SLOT, "SELL Enchanted Coal",
                    "Offer amount: 2,000x",
                    "Filled: 1.0k/2.0k (50%)",
                    "Price per unit: 10.0 coins",
                    "You have 9.5k coins to claim!");

            var parsed = parseSingle(item, false);
            assertEquals(1, parsed.size());
            UnitCount claimable = parsed.getFirst().claimable();
            assertTrue(claimable.isTruncated());
            assertEquals(UnitCount.fromCoinWire(1_000, 9.5, AbbreviationScale.THOUSAND), claimable);
        }

        @Test
        @DisplayName("SELL unabbreviated coins at pricePostTax <= 0.1 produces TruncatedCoins with null coinScale")
        void sellUnabbreviatedCoinsAtLowPriceProducesNullCoinScale() {
            var item = ItemInfoFixtures.itemInfo(SELL_SLOT, "SELL Mithril",
                    "Offer amount: 200x",
                    "Filled: 101/200 (50%)",
                    "Price per unit: 0.1 coins",
                    "You have 10.0 coins to claim!");

            var parsed = parseSingle(item, false);
            assertEquals(1, parsed.size());
            UnitCount claimable = parsed.getFirst().claimable();
            assertTrue(claimable.isTruncated());
            assertEquals(UnitCount.fromCoinWire(101, 0.09875, null), claimable);
        }

        @Test
        @DisplayName("inconsistent 100%! order with zero claimable is discarded")
        void inconsistentFullFillOrderWithZeroClaimableIsDiscarded() {
            var item = ItemInfoFixtures.itemInfo(BUY_SLOT, "BUY Fig Log",
                    "Order amount: 1,000x",
                    "Filled: 1k/1k 100%!",
                    "Price per unit: 5.0 coins");

            assertTrue(parseSingle(item, false).isEmpty());
        }
    }

    @Nested
    @DisplayName("Co-op attribution, expiry tokens, and frame slot filtering")
    class CoopExpiryAndFrameFiltering {
        @Test
        @DisplayName("co-op By line resolves peer attribution and expiry seconds tokens")
        void coopByLineResolvesPeerAttributionAndExpirySecondsToken() {
            var item = ItemInfoFixtures.itemInfo(BUY_SLOT, "BUY Fig Log",
                    "Order amount: 100x",
                    "Price per unit: 5.0 coins",
                    "By: [MVP+] OtherMate",
                    "Expires in 30s!");

            var parsed = parseSingle(item, true);
            assertEquals(1, parsed.size());
            var order = parsed.getFirst();
            assertEquals(OrderAttribution.CoopPeer.of("OtherMate"), order.attribution());
            var exp = order.expiry().orElseThrow();
            assertEquals(ParsedPageOrder.ExpiryPrecision.SECONDS, exp.precision());
            assertEquals(OBSERVED_AT + 30_000L, exp.expiresAt());
        }

        @Test
        @DisplayName("Expired! token stamps EXPIRED precision and Expired status")
        void expiredTokenStampsExpiredPrecisionAndExpiredStatus() {
            var item = ItemInfoFixtures.itemInfo(BUY_SLOT, "BUY Fig Log",
                    "Order amount: 100x",
                    "Price per unit: 5.0 coins",
                    "By: TestPlayer",
                    "Expired!");

            var parsed = parseSingle(item, true);
            assertEquals(1, parsed.size());
            var order = parsed.getFirst();
            assertEquals(OrderAttribution.SelfInCoop.INSTANCE, order.attribution());
            assertTrue(order.expired());
            assertEquals(
                    new ParsedPageOrder.ExpiryObservation(OBSERVED_AT, ParsedPageOrder.ExpiryPrecision.EXPIRED),
                    order.expiry().orElseThrow());
        }

        @Test
        @DisplayName("filters border slots and safely skips malformed or unresolved entries")
        void filtersBorderSlotsAndSkipsMalformedOrUnresolvedEntries() {
            var borderGlass = ItemInfoFixtures.itemInfo(9, "BUY Fig Log", "Order amount: 10x", "Price per unit: 2.0 coins");
            var topGlass = ItemInfoFixtures.itemInfo(4, "BUY Fig Log", "Order amount: 10x", "Price per unit: 2.0 coins");
            var missingLore = ItemInfoFixtures.itemInfo(BUY_SLOT, "BUY Fig Log", "Something changed");
            var unknownProduct = ItemInfoFixtures.itemInfo(BUY_SLOT + 1, "BUY Unknown Mystery Item",
                    "Order amount: 10x", "Price per unit: 2.0 coins");
            var valid = ItemInfoFixtures.itemInfo(BUY_SLOT + 2, "BUY Fig Log",
                    "Order amount: 100x", "Price per unit: 2.0 coins", "Expires in 10h!");

            var parsed = PageOrderParser.parse(
                    List.of(borderGlass, topGlass, missingLore, unknownProduct, valid),
                    CONTAINER_SIZE, profileSession.requireActiveProfile(), "TestPlayer", false, ORIGIN);

            assertEquals(1, parsed.size());
            assertEquals(BUY_SLOT + 2, parsed.getFirst().item().slotIndex());
            assertEquals(ParsedPageOrder.ExpiryPrecision.HOURS, parsed.getFirst().expiry().orElseThrow().precision());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private List<ParsedPageOrder> parseSingle(ItemInfo item, boolean isKnownCoop) {
        return PageOrderParser.parse(
                List.of(item), CONTAINER_SIZE, profileSession.requireActiveProfile(), "TestPlayer", isKnownCoop, ORIGIN);
    }
}
