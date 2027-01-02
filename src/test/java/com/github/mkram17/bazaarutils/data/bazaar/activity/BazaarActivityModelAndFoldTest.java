package com.github.mkram17.bazaarutils.data.bazaar.activity;

import com.github.mkram17.bazaarutils.testsupport.data.bazaar.activity.ActivityFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRate;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("BazaarActivityRecord & BazaarActivityFold")
class BazaarActivityModelAndFoldTest {

    @Nested
    @DisplayName("Record invariants, derived metrics, and describe()")
    class RecordInvariantsAndMetrics {
        @Test
        @DisplayName("rejects invalid instant deal and OrderExecution inputs")
        void rejectsInvalidInputs() {
            UUID id = UUID.randomUUID();
            assertThrows(IllegalArgumentException.class, () -> ActivityFixtures.instantBuy(id, " ", 10.0, 1, 100L));
            assertThrows(IllegalArgumentException.class, () -> ActivityFixtures.instantBuy(id, "DIAMOND", -1.0, 1, 100L));
            assertThrows(IllegalArgumentException.class, () -> ActivityFixtures.instantBuy(id, "DIAMOND", 10.0, 0, 100L));
            assertThrows(IllegalArgumentException.class, () -> new BazaarActivityRecord.OrderExecution(
                    new PriceInfo.Exact(10.0), 10, 11, 0, 100L, 100L,
                    OrderStatus.Set.INSTANCE, OrderAttribution.Self.INSTANCE
            ));
            assertThrows(IllegalArgumentException.class, () -> new BazaarActivityRecord.OrderExecution(
                    new PriceInfo.Exact(10.0), 10, 5, 6, 100L, 100L,
                    OrderStatus.Set.INSTANCE, OrderAttribution.Self.INSTANCE
            ));
            assertThrows(IllegalArgumentException.class, () -> ActivityFixtures.buyOrder("DIAMOND")
                    .amount(10)
                    .filled(5)
                    .claimed(4)
                    .flipped(5)
                    .buildBuy());
        }

        @Test
        @DisplayName("computes derived metrics and describe() across all five record types")
        void computesDerivedMetricsAndDescribeAcrossAllFiveRecordTypes() {
            UUID id = UUID.randomUUID();
            BazaarActivityRecord.InstantBuy instantBuy = ActivityFixtures.instantBuy(id, "DIAMOND", 1_000.0, 100, 400L);
            assertTrue(instantBuy.describe().contains("DIAMOND"));
            assertTrue(instantBuy.describe().contains("100"));

            BazaarActivityRecord.InstantSell instantSell = ActivityFixtures.instantSell(id, "WHEAT", 987.5, TaxRate.ofPercent(1.25), 100, 500L);
            assertEquals(1_000.0, instantSell.grossCoins(), 1e-6);
            assertEquals(12.5, instantSell.taxPaid(), 1e-6);
            assertEquals(9.875, instantSell.effectiveUnitPrice(), 1e-6);
            assertEquals(10.0, instantSell.grossUnitPrice(), 1e-6);
            assertEquals(BazaarActivityRecord.Kind.INSTANT_SELL, instantSell.kind());
            assertTrue(instantSell.isPersonal());
            assertTrue(instantSell.describe().contains("WHEAT"));
            assertTrue(instantSell.describe().contains("1.25"));

            BazaarActivityRecord.BuyOrderActivity buy = ActivityFixtures.buyOrder("DIAMOND")
                    .id(id)
                    .price(12.0)
                    .amount(100)
                    .filled(100)
                    .claimed(70)
                    .flipped(30)
                    .placedAt(100L)
                    .lastUpdatedAt(200L)
                    .status(new OrderStatus.Filled(200L))
                    .buildBuy();
            assertEquals(40, buy.playerClaimedAmount());
            assertEquals(480.0, buy.playerClaimedCoins().orElseThrow(), 1e-6);
            assertEquals(1_200.0, buy.notionalCoins().orElseThrow(), 1e-6);
            assertFalse(buy.isTerminal());
            assertTrue(buy.isPersonal());
            assertTrue(buy.describe().contains("DIAMOND"));

            BazaarActivityRecord.SellOfferActivity cancelledSell = ActivityFixtures.sellOffer("COAL")
                    .price(5.0)
                    .amount(50)
                    .filled(20)
                    .claimed(20)
                    .placedAt(100L)
                    .lastUpdatedAt(250L)
                    .status(new OrderStatus.Cancelled(250L))
                    .buildSell();
            assertEquals(30, cancelledSell.returnedAmount());
            assertTrue(cancelledSell.isTerminal());
            assertTrue(cancelledSell.describe().contains("COAL"));

            BazaarActivityRecord.FlipSellActivity unknownFlip = ActivityFixtures.flipSell("DIAMOND", id, PriceInfo.Unknown.INSTANCE)
                    .price(15.0)
                    .amount(30)
                    .filled(10)
                    .placedAt(200L)
                    .lastUpdatedAt(300L)
                    .status(new OrderStatus.Cancelled(300L))
                    .buildFlip();
            assertEquals(20, unknownFlip.returnedAmount());
            assertTrue(unknownFlip.expectedUnitSpread().isEmpty());
            assertTrue(unknownFlip.describe().contains("DIAMOND"));

            BazaarActivityRecord.FlipSellActivity exactFlip = ActivityFixtures.flipSell("DIAMOND", id, new PriceInfo.Exact(12.0))
                    .price(15.0)
                    .amount(30)
                    .filled(10)
                    .placedAt(200L)
                    .lastUpdatedAt(300L)
                    .buildFlip();
            assertEquals(3.0, exactFlip.expectedUnitSpread().orElseThrow(), 1e-6);
        }
    }

    @Nested
    @DisplayName("Order reconciliation and flip claims")
    class ReconciliationAndFlipClaims {
        @Test
        @DisplayName("reconciles price and attribution without downgrading and reuses unchanged instances")
        void reconcilesPriceAndAttributionWithoutDowngrading() {
            Order unknownCoopOrder = OrderFixtures.buy("DIAMOND")
                    .unknownPrice()
                    .unknownCoopPeer()
                    .amount(64)
                    .fill(10)
                    .placedAt(1_000L)
                    .build();
            BazaarActivityRecord.BuyOrderActivity initial = BazaarActivityRecord.BuyOrderActivity.fromOrder(unknownCoopOrder);
            assertFalse(initial.hasKnownPrice());
            assertFalse(initial.isPersonal());

            Order refinedOrder = OrderFixtures.from(unknownCoopOrder)
                    .price(new PriceInfo.Exact(25.0))
                    .coopPeer("AllyPlayer")
                    .fill(32)
                    .claimed(16)
                    .lastUpdatedAt(2_000L)
                    .partiallyFilled(32, 2_000L)
                    .build();
            BazaarActivityRecord.BuyOrderActivity refined = initial.withOrderUpdate(refinedOrder);
            assertEquals(new PriceInfo.Exact(25.0), refined.price());
            assertEquals(OrderAttribution.CoopPeer.of("AllyPlayer"), refined.attribution());
            assertEquals(32, refined.filledAmount());
            assertEquals(16, refined.claimedAmount());
            assertSame(refined, refined.withOrderUpdate(refinedOrder));

            Order downgradedIncoming = OrderFixtures.from(refinedOrder)
                    .price(PriceInfo.implied(24.9, 64))
                    .unknownCoopPeer()
                    .lastUpdatedAt(3_000L)
                    .build();
            BazaarActivityRecord.BuyOrderActivity kept = refined.withOrderUpdate(downgradedIncoming);
            assertEquals(new PriceInfo.Exact(25.0), kept.price());
            assertEquals(OrderAttribution.CoopPeer.of("AllyPlayer"), kept.attribution());
        }

        @Test
        @DisplayName("withFlipClaim advances flipped count by incremental claim delta")
        void withFlipClaimTracksIncrementalDelta() {
            Order buy = OrderFixtures.buy("DIAMOND").price(10.0).amount(100).fill(100).claimed(20).placedAt(100L).filledAt(200L).build();
            BazaarActivityRecord.BuyOrderActivity initial = BazaarActivityRecord.BuyOrderActivity.fromOrder(buy);

            Order afterFlipClaim = OrderFixtures.from(buy).claimed(80).lastUpdatedAt(300L).build();
            BazaarActivityRecord.BuyOrderActivity flipped = initial.withFlipClaim(afterFlipClaim);
            assertEquals(80, flipped.claimedAmount());
            assertEquals(60, flipped.flippedAmount());
            assertEquals(20, flipped.playerClaimedAmount());
        }
    }

    @Nested
    @DisplayName("Kind parsing, predicates, and single-pass folds")
    class KindAndFoldCombinators {
        @Test
        @DisplayName("parses Kind keys case-insensitively and filters records with predicates")
        void parsesKindKeysAndAppliesPredicates() {
            for (BazaarActivityRecord.Kind kind : BazaarActivityRecord.Kind.values()) {
                assertEquals(Optional.of(kind), BazaarActivityRecord.Kind.fromKey(kind.key()));
                assertEquals(Optional.of(kind), BazaarActivityRecord.Kind.fromKey("  " + kind.key().toUpperCase() + " "));
            }

            assertTrue(BazaarActivityRecord.Kind.fromKey("unknown").isEmpty());

            List<BazaarActivityRecord> records = List.of(
                    ActivityFixtures.instantBuy("DIAMOND", 100.0, 10, 1_000L),
                    ActivityFixtures.instantBuy("GOLD_INGOT", 50.0, 5, 2_000L),
                    ActivityFixtures.instantSell("DIAMOND", 90.0, TaxRate.ofPercent(1.25), 5, 3_000L)
            );
            assertEquals(2, records.stream().filter(BazaarActivityRecord.forProduct("DIAMOND")).count());
            assertEquals(2, records.stream().filter(BazaarActivityRecord.ofKind(BazaarActivityRecord.Kind.INSTANT_BUY)).count());
            assertEquals(2, records.stream().filter(BazaarActivityRecord.recordedSince(2_000L)).count());
        }

        @Test
        @DisplayName("composes teeing, groupingBy, ofType, filteredBy, summingLong, reducing, and asCollector in a single pass")
        void composesSinglePassFolds() {
            List<BazaarActivityRecord> records = List.of(
                    ActivityFixtures.instantBuy("DIAMOND", 100.0, 10, 1_000L),
                    ActivityFixtures.instantBuy("GOLD_INGOT", 50.0, 5, 2_000L),
                    ActivityFixtures.instantSell("DIAMOND", 90.0, TaxRate.ofPercent(1.25), 5, 3_000L)
            );

            BazaarActivityFold<Double> buyCoins = BazaarActivityFold.ofType(
                    BazaarActivityRecord.InstantBuy.class,
                    Collectors.summingDouble(BazaarActivityRecord.InstantBuy::totalCoins)
            );
            BazaarActivityFold<Map<BazaarActivityRecord.Kind, Long>> countsByKind = BazaarActivityFold.groupingBy(
                    BazaarActivityRecord::kind,
                    () -> new EnumMap<>(BazaarActivityRecord.Kind.class),
                    BazaarActivityFold.counting()
            );
            BazaarActivityFold<String> summary = BazaarActivityFold.teeing(
                    buyCoins,
                    BazaarActivityFold.teeing(BazaarActivityFold.counting(), countsByKind, (total, byKind) -> total + "/" + byKind.get(BazaarActivityRecord.Kind.INSTANT_BUY)),
                    (coins, counts) -> counts + ":" + coins
            ).andThen(String::toUpperCase);

            AtomicInteger visits = new AtomicInteger();
            String result = summary.apply(records.stream().peek(record -> visits.incrementAndGet()));
            assertEquals("3/2:150.0", result);
            assertEquals(records.size(), visits.get());

            BazaarActivityFold<Long> diamondVolume = BazaarActivityFold.summingLong(record -> switch (record) {
                case BazaarActivityRecord.InstantDealActivity deal -> deal.volume();
                case BazaarActivityRecord.OrderActivity order -> order.originalAmount();
            }).filteredBy(BazaarActivityRecord.forProduct("DIAMOND"));
            assertEquals(15L, diamondVolume.apply(records));

            BazaarActivityFold<List<String>> products = BazaarActivityFold.of(
                    Collectors.mapping(BazaarActivityRecord::productId, Collectors.toList())
            );
            assertEquals(List.of("DIAMOND", "GOLD_INGOT", "DIAMOND"), products.apply(records));
            assertEquals(3L, records.stream().collect(BazaarActivityFold.counting().asCollector()));
        }
    }
}
