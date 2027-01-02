package com.github.mkram17.bazaarutils.data.bazaar.sources.lifecycle;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataRegistry;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.bazaar.sources.OrderDataSourceTestBase;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.testsupport.assertions.AuditAssertions;
import com.github.mkram17.bazaarutils.testsupport.assertions.BookAssertions;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.RequestFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderSlotPosition;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.UnitCount;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tech.thatgravyboat.skyblockapi.api.events.time.TickEvent;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("OrderExpiryDataSource — 7-day order expiry sweep")
class OrderExpiryDataSourceTest extends OrderDataSourceTestBase {
    private static final long SEVEN_DAYS_MS = 7L * 24 * 3_600_000L;
    private static final int ONE_MINUTE_TICKS = 1_200;
    private static final ProfileKey DEFAULT_PROFILE = RequestFixtures.profile("MainProfile");

    @BeforeEach
    void registerSource() {
        eventBus.register(new OrderExpiryDataSource(clock::millis));
    }

    @Nested
    @DisplayName("Multi-profile overdue expiry")
    class MultiProfileOverdueExpiry {
        @Test
        @DisplayName("Expires overdue Set and Partial orders across profiles with deduplicated update and audit")
        void expiresOverdueSetAndPartialAcrossProfilesWithDeduplicatedUpdateAndAudit() {
            ProfileKey mainProfile = RequestFixtures.profile("MainExpiry");
            ProfileKey coopProfile = RequestFixtures.profile("CoopExpiry");

            long now = clock.millis();
            long overduePlaced = now - SEVEN_DAYS_MS - 60_000L;

            String sharedPid = "ENCHANTED_DIAMOND";
            Order mainOverdueSet = OrderFixtures.buyOrder(sharedPid, 10.0, 100, overduePlaced);
            Order coopOverduePartial = OrderFixtures.buy(sharedPid).price(10.0).amount(100).partiallyFilled(30, overduePlaced + 2_000L).placedAt(overduePlaced).build();

            BookFixtures.product(sharedPid).apiAt(now - 10_000L).bid(10.0, 170L, 2).seed();
            orderStore.seed(mainProfile, mainOverdueSet);
            orderStore.seed(coopProfile, coopOverduePartial);

            triggerExpirySweep();

            Order mainAfter = Order.findById(orderStore.orders(mainProfile), mainOverdueSet.id()).orElseThrow();
            assertInstanceOf(OrderStatus.Expired.class, mainAfter.status());
            assertEquals(OrderStatus.Set.INSTANCE, ((OrderStatus.Expired) mainAfter.status()).interrupted());

            Order coopAfter = Order.findById(orderStore.orders(coopProfile), coopOverduePartial.id()).orElseThrow();
            assertInstanceOf(OrderStatus.Expired.class, coopAfter.status());
            assertInstanceOf(OrderStatus.Partial.class, ((OrderStatus.Expired) coopAfter.status()).interrupted());

            assertTrue(BazaarDataRegistry.get(sharedPid).tradableLevels(PriceType.INSTASELL).isEmpty());

            var expiredEvents = eventBus.emittedEvents(UserOrderEvent.Expired.class);
            assertEquals(2, expiredEvents.size());
            assertTrue(expiredEvents.stream().anyMatch(event ->
                    event.getOrder().id().equals(mainOverdueSet.id())
                            && event.getOrder().hasExpired()
                            && event.getProfileKey().equals(mainProfile)));
            assertTrue(expiredEvents.stream().anyMatch(event ->
                    event.getOrder().id().equals(coopOverduePartial.id())
                            && event.getOrder().hasExpired()
                            && event.getProfileKey().equals(coopProfile)));

            var dataUpdates = eventBus.emittedEvents(BazaarDataUpdateEvent.class);
            assertEquals(1, dataUpdates.size());
            assertEquals(Set.of(sharedPid), dataUpdates.getFirst().getBookChangedProducts());

            var audits = audit.entries();
            assertEquals(2, audits.size());
            AuditAssertions.assertContainsEntry(audits, "OrderExpiryDataSource", "time-based", "Expired", mainOverdueSet.id());
            AuditAssertions.assertContainsEntry(audits, "OrderExpiryDataSource", "time-based", "Expired", coopOverduePartial.id());
            AuditAssertions.assertDumpContains(audit.plainBody(), "OrderExpiryDataSource -> Expired", "path: time-based");
        }

        @Test
        @DisplayName("Leaves fresh, filled, and already-expired orders untouched")
        void leavesFreshFilledAndAlreadyExpiredOrdersUntouched() {
            ProfileKey mainProfile = RequestFixtures.profile("MainExpiry");

            long now = clock.millis();
            long overduePlaced = now - SEVEN_DAYS_MS - 60_000L;
            long freshPlaced = now - 86_400_000L;
            long originalExpiredAt = now - 5_000L;

            String freshPid = "ENCHANTED_GOLD";
            String filledPid = "ENCHANTED_IRON";
            String alreadyExpiredPid = "ENCHANTED_COAL";

            Order mainFresh = OrderFixtures.withSlot(
                    OrderFixtures.buyOrder(freshPid, 20.0, 50, freshPlaced),
                    new OrderSlotPosition.OnScreen(20));
            Order mainFilled = OrderFixtures.withSlot(
                    OrderFixtures.buy(filledPid).price(30.0).amount(50).placedAt(overduePlaced).filledAt(overduePlaced + 1_000L).build(),
                    new OrderSlotPosition.OnScreen(21));
            Order mainAlreadyExpired = OrderFixtures.withSlot(
                    OrderFixtures.buy(alreadyExpiredPid).price(40.0).amount(50).fill(10).placedAt(overduePlaced).expiredAt(originalExpiredAt).build(),
                    new OrderSlotPosition.OnScreen(22));

            BookFixtures.product(freshPid).apiAt(now - 10_000L).bid(20.0, 50L, 1).seed();
            orderStore.seed(mainProfile, mainFresh, mainFilled, mainAlreadyExpired);

            triggerExpirySweep();

            assertEquals(mainFresh, Order.findById(orderStore.orders(mainProfile), mainFresh.id()).orElseThrow());
            assertEquals(mainFilled, Order.findById(orderStore.orders(mainProfile), mainFilled.id()).orElseThrow());
            Order persistedExpired = Order.findById(orderStore.orders(mainProfile), mainAlreadyExpired.id()).orElseThrow();
            assertEquals(mainAlreadyExpired, persistedExpired);
            assertEquals(originalExpiredAt, ((OrderStatus.Expired) persistedExpired.status()).expiredAt());
            assertEquals(50L, BazaarDataRegistry.get(freshPid).tradableLevels(PriceType.INSTASELL).get(20.0).totalVolume());
            assertTrue(eventBus.allEvents().isEmpty());
            AuditAssertions.assertNoEntries(audit.entries());
        }
    }

    @Nested
    @DisplayName("Truncated sibling settlement and fill inference")
    class TruncatedSiblingSettlement {
        @Test
        @DisplayName("Truncated fill siblings reconcile multi-profile occupancy without spurious withdrawal inference")
        void settlesTruncatedSiblingsAndInfersFill() {
            ProfileKey mainProfile = RequestFixtures.profile("MainTruncExpiry");
            ProfileKey coopProfile = RequestFixtures.profile("CoopTruncExpiry");

            long now = clock.millis();
            long overduePlaced = now - SEVEN_DAYS_MS - 60_000L;
            long freshPlaced = now - 5_000L;

            String pidTrunc = "ENCHANTED_REDSTONE";
            String pidInfer = "ENCHANTED_LAPIS";

            Order truncSibA = OrderFixtures.buy(pidTrunc)
                    .price(50.0)
                    .amount(2_000)
                    .fill(UnitCount.fromItemWire(1_400, "1.4k"))
                    .claimed(UnitCount.ZERO)
                    .slot(19)
                    .status(new OrderStatus.Partial(overduePlaced, freshPlaced))
                    .placedAt(overduePlaced)
                    .lastUpdatedAt(freshPlaced)
                    .build();
            Order truncSibB = OrderFixtures.buy(pidTrunc)
                    .price(50.0)
                    .amount(2_000)
                    .fill(UnitCount.fromItemWire(1_200, "1.2k"))
                    .claimed(UnitCount.ZERO)
                    .slot(20)
                    .status(new OrderStatus.Partial(overduePlaced, freshPlaced))
                    .placedAt(overduePlaced)
                    .lastUpdatedAt(freshPlaced)
                    .build();
            Order coopLiveAtSamePrice = OrderFixtures.buyOrder(pidTrunc, 50.0, 1_000, freshPlaced);

            BookFixtures.product(pidTrunc).apiAt(freshPlaced - 1_000L).bid(50.0, 2_350L, 3).seed();

            Order mainExpiringForInfer = OrderFixtures.buyOrder(pidInfer, 60.0, 100, overduePlaced);
            Order coopLiveForInfer = OrderFixtures.buyOrder(pidInfer, 60.0, 200, freshPlaced);
            BookFixtures.product(pidInfer).apiAt(freshPlaced - 1_000L).bid(60.0, 250L, 2).seed();

            orderStore.seed(mainProfile, truncSibA, truncSibB, mainExpiringForInfer);
            orderStore.seed(coopProfile, coopLiveAtSamePrice, coopLiveForInfer);

            triggerExpirySweep();

            PriceLevel<?> truncLevel = BookAssertions.assertBestBid(BazaarDataRegistry.get(pidTrunc), 50.0, 1_000L);
            BookAssertions.assertLevel(truncLevel, 50.0, 1_000L, 1);

            PriceLevel<?> inferLevel = BookAssertions.assertBestBid(BazaarDataRegistry.get(pidInfer), 60.0, 150L);
            BookAssertions.assertLevel(inferLevel, 60.0, 150L, 1);

            Order unaffectedCoop = Order.findById(orderStore.orders(coopProfile), coopLiveForInfer.id()).orElseThrow();
            assertEquals(0, unaffectedCoop.filledAmount());
            assertInstanceOf(OrderStatus.Set.class, unaffectedCoop.status());

            assertTrue(eventBus.emittedEvents(UserOrderEvent.PartiallyFilled.class).isEmpty());
            var dataUpdates = eventBus.emittedEvents(BazaarDataUpdateEvent.class);
            assertEquals(1, dataUpdates.size());
            assertEquals(Set.of(pidTrunc, pidInfer), dataUpdates.getFirst().getBookChangedProducts());
        }
    }

    @Nested
    @DisplayName("Unknown price and no-op guards")
    class UnknownPriceAndNoOpGuards {
        @Test
        @DisplayName("Overdue order with unknown price expires and records audit without book mutation")
        void unknownPriceOrderExpiresWithoutBookMutation() {
            long now = clock.millis();
            long overduePlaced = now - SEVEN_DAYS_MS - 60_000L;

            String productId = "ENCHANTED_QUARTZ";

            Order unknownPriceOpen = OrderFixtures.buy(productId)
                    .unknownPrice()
                    .amount(100)
                    .slot(OrderSlotPosition.Unknown.INSTANCE)
                    .status(OrderStatus.Set.INSTANCE)
                    .placedAt(overduePlaced)
                    .lastUpdatedAt(overduePlaced)
                    .build();
            BookFixtures.product(productId).apiAt(now - 10_000L).bid(10.0, 100L, 1).seed();
            orderStore.seed(DEFAULT_PROFILE, unknownPriceOpen);

            triggerExpirySweep();

            Order after = Order.findById(orderStore.orders(DEFAULT_PROFILE), unknownPriceOpen.id()).orElseThrow();
            assertTrue(after.hasExpired());
            BookAssertions.assertBestBid(BazaarDataRegistry.get(productId), 10.0, 100L);
            assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Expired.class).size());
            assertTrue(eventBus.emittedEvents(BazaarDataUpdateEvent.class).isEmpty());

            AuditAssertions.assertSingleEntry(
                    audit.entries(), "OrderExpiryDataSource", "time-based", "Expired", unknownPriceOpen.id());
            AuditAssertions.assertDumpContains(audit.plainBody(), "OrderExpiryDataSource -> Expired", "path: time-based");
        }

        @Test
        @DisplayName("Fresh non-overdue orders produce no events or audit entries")
        void freshOrdersProduceNoEventsOrAudit() {
            long now = clock.millis();

            String productId = "ENCHANTED_EMERALD";
            Order fresh = OrderFixtures.buyOrder(productId, 10.0, 100, now - 1_000L);
            orderStore.seed(DEFAULT_PROFILE, fresh);

            triggerExpirySweep();

            assertEquals(List.of(fresh), orderStore.orders(DEFAULT_PROFILE));
            assertTrue(eventBus.allEvents().isEmpty());
            AuditAssertions.assertNoEntries(audit.entries());
        }
    }

    private void triggerExpirySweep() {
        eventBus.post(TickEvent.INSTANCE, ONE_MINUTE_TICKS);
    }
}
