package com.github.mkram17.bazaarutils.data.bazaar.activity;

import com.github.mkram17.bazaarutils.data.TaxAPI;
import com.github.mkram17.bazaarutils.data.stored.BazaarActivityStorage;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.events.bazaar.activity.BazaarActivityPrunedEvent;
import com.github.mkram17.bazaarutils.events.bazaar.activity.BazaarActivityRecordedEvent;
import com.github.mkram17.bazaarutils.events.bazaar.chat.market.InstantDealChatEvent;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.assertions.ActivityAssertions;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.RequestFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.stored.InMemoryActivityStore;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.MutableClock;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.ProductInfoFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderSlotPosition;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("BazaarActivityRecorder")
class BazaarActivityRecorderTest {
    private static final Instant START = Instant.parse("2026-06-15T12:00:00Z");
    private static final long DAY_MS = 86_400_000L;

    private final MutableClock clock = MutableClock.at(START);

    @org.junit.jupiter.api.Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @org.junit.jupiter.api.Order(2)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    @org.junit.jupiter.api.Order(3)
    @RegisterExtension
    final ProfileSessionFixture profileSession = ProfileSessionFixture.extension();

    @org.junit.jupiter.api.Order(4)
    @RegisterExtension
    final ProductInfoFixture productInfo = ProductInfoFixture.extension();

    @org.junit.jupiter.api.Order(5)
    @RegisterExtension
    final InMemoryActivityStore activityStore = InMemoryActivityStore.extension(clock, Duration.ofDays(2));

    @org.junit.jupiter.api.Order(6)
    @RegisterExtension
    final PlayerChatFixture playerChat = PlayerChatFixture.extension();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void setUp() {
        clock.set(START);
        activityStore.withRetention(Duration.ofDays(2));
        eventBus.register(new BazaarActivityRecorder());
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Test
    @DisplayName("isolates buy order and sell offer placements per profile")
    void isolatesOrderLifecycleEventsPerProfile() {
        ProfileKey profileA = RequestFixtures.profile("Apple");
        ProfileKey profileB = RequestFixtures.profile("Banana");
        long nowMs = clock.millis();

        Order buy = OrderFixtures.buy("DIAMOND").price(10.0).amount(100).placedAt(nowMs).build();
        Order sell = OrderFixtures.sell("GOLD_INGOT").price(50.0).amount(32).placedAt(nowMs + 10L).build();
        eventBus.post(new UserOrderEvent.Placed(buy, profileB));
        eventBus.post(new UserOrderEvent.Placed(sell, profileB));

        assertTrue(activityStore.all(profileA).isEmpty());
        assertEquals(2, activityStore.all(profileB).size());
        assertInstanceOf(BazaarActivityRecord.SellOfferActivity.class, BazaarActivityStorage.find(profileB, sell.id()).orElseThrow());
        List<BazaarActivityRecordedEvent> recorded = eventBus.emittedEvents(BazaarActivityRecordedEvent.class);
        assertEquals(2, recorded.size());
        assertEquals(profileB, recorded.getFirst().getProfileKey());
        assertEquals(buy.id(), recorded.getFirst().getRecord().id());
        assertEquals(sell.id(), recorded.get(1).getRecord().id());
    }

    @Test
    @DisplayName("records Claimed transitions and updates filled/claimed counts")
    void recordsClaimedTransition() {
        ProfileKey profile = RequestFixtures.profile("Claims");
        long nowMs = clock.millis();

        Order buy = OrderFixtures.buy("MITHRIL").price(12.0).amount(64).placedAt(nowMs).build();
        eventBus.post(new UserOrderEvent.Placed(buy, profile));

        Order claimed = OrderFixtures.from(buy)
                .fill(64)
                .claimed(64)
                .slot(OrderSlotPosition.Terminal.INSTANCE)
                .status(new OrderStatus.Claimed(nowMs + 5_000L))
                .lastUpdatedAt(nowMs + 5_000L)
                .build();
        eventBus.post(new UserOrderEvent.Claimed(claimed, 64, profile));

        var record = ActivityAssertions.assertBuyOrderActivity(
                BazaarActivityStorage.find(profile, buy.id()).orElseThrow(),
                64,
                64,
                0
        );
        assertTrue(record.isTerminal());
    }

    @Test
    @DisplayName("captures flips atomically (including untracked source buy) and tracks subsequent cancellation")
    void capturesFlipsAtomicallyWithSourcePriceAndTracksCancellation() {
        ProfileKey profile = RequestFixtures.profile("Banana");
        long nowMs = clock.millis();

        Order buy = OrderFixtures.buy("DIAMOND").price(10.0).amount(100).placedAt(nowMs).build();
        eventBus.post(new UserOrderEvent.Placed(buy, profile));

        Order partial = OrderFixtures.from(buy).partiallyFilled(40, nowMs + 1_000L).build();
        eventBus.post(new UserOrderEvent.PartiallyFilled(partial, 40, profile));

        Order filled = OrderFixtures.from(partial).filledAt(nowMs + 2_000L).build();
        eventBus.post(new UserOrderEvent.Filled(filled, profile));

        Order expired = OrderFixtures.from(filled).expiredAt(nowMs + 3_000L).build();
        eventBus.post(new UserOrderEvent.Expired(expired, profile));

        Order flipBuyClaimed = OrderFixtures.from(expired)
                .claimed(60)
                .lastUpdatedAt(nowMs + 4_000L)
                .build();
        Order flippedSell = OrderFixtures.sell("DIAMOND")
                .price(14.0)
                .amount(60)
                .placedAt(nowMs + 4_000L)
                .build();

        long versionBeforeFlip = activityStore.version();
        eventBus.post(new UserOrderEvent.Flipped(flipBuyClaimed, flippedSell, profile));
        assertEquals(versionBeforeFlip + 1, activityStore.version(), "Flip must commit atomically in one version bump");

        ActivityAssertions.assertBuyOrderActivity(
                BazaarActivityStorage.find(profile, buy.id()).orElseThrow(),
                100,
                60,
                60
        );
        BazaarActivityRecord.FlipSellActivity recordedFlip = ActivityAssertions.assertFlipSellActivity(
                BazaarActivityStorage.find(profile, flippedSell.id()).orElseThrow(),
                buy.id(),
                new PriceInfo.Exact(10.0)
        );
        assertEquals(4.0, recordedFlip.expectedUnitSpread().orElseThrow(), 1e-6);

        Order cancelledFlip = OrderFixtures.from(flippedSell)
                .fill(20)
                .claimed(20)
                .slot(OrderSlotPosition.Terminal.INSTANCE)
                .status(new OrderStatus.Cancelled(nowMs + 5_000L))
                .lastUpdatedAt(nowMs + 5_000L)
                .build();
        eventBus.post(new UserOrderEvent.Cancelled(cancelledFlip, profile));

        BazaarActivityRecord.FlipSellActivity afterCancel = ActivityAssertions.assertFlipSellActivity(
                BazaarActivityStorage.find(profile, flippedSell.id()).orElseThrow(),
                buy.id(),
                new PriceInfo.Exact(10.0)
        );
        assertEquals(40, afterCancel.returnedAmount());
        assertTrue(afterCancel.isTerminal());

        // Untracked source buy order flipped directly still inserts both buy and flip records atomically.
        Order untrackedBuy = OrderFixtures.buy("COAL")
                .price(5.0).amount(50).fill(50).claimed(50)
                .placedAt(nowMs).lastUpdatedAt(nowMs + 6_000L)
                .status(new OrderStatus.Filled(nowMs + 6_000L))
                .build();
        Order untrackedFlip = OrderFixtures.sell("COAL").price(8.0).amount(50).placedAt(nowMs + 6_000L).build();
        eventBus.post(new UserOrderEvent.Flipped(untrackedBuy, untrackedFlip, profile));
        assertTrue(BazaarActivityStorage.find(profile, untrackedBuy.id()).isPresent());
        ActivityAssertions.assertFlipSellActivity(
                BazaarActivityStorage.find(profile, untrackedFlip.id()).orElseThrow(),
                untrackedBuy.id(),
                new PriceInfo.Exact(5.0));
    }

    @Test
    @DisplayName("upserts in-window untracked orders without resurrecting expired ones and publishes pruned events")
    void upsertsInWindowUntrackedOrdersWithoutResurrectingExpiredOnesAndPublishesPrunedEvents() {
        ProfileKey profile = RequestFixtures.profile("Citrus");
        long nowMs = clock.millis();

        Order preInstallOrder = OrderFixtures.buy("GOLD_INGOT")
                .price(50.0)
                .amount(32)
                .placedAt(nowMs - DAY_MS)
                .filledAt(nowMs)
                .build();
        eventBus.post(new UserOrderEvent.Filled(preInstallOrder, profile));
        assertTrue(BazaarActivityStorage.find(profile, preInstallOrder.id()).isPresent());

        Order oldOrder = OrderFixtures.buy("COAL")
                .price(2.0)
                .amount(100)
                .placedAt(nowMs - 5L * DAY_MS)
                .filledAt(nowMs)
                .build();
        eventBus.post(new UserOrderEvent.Filled(oldOrder, profile));
        assertTrue(BazaarActivityStorage.find(profile, oldOrder.id()).isEmpty());
        assertTrue(eventBus.emittedEvents(BazaarActivityPrunedEvent.class).isEmpty(),
                "Silently dropping out-of-window inserts must not emit a prune event");

        clock.advance(Duration.ofDays(3));
        assertEquals(1, BazaarActivityStorage.pruneByRetention(profile));
        List<BazaarActivityPrunedEvent> prunedEvents = eventBus.emittedEvents(BazaarActivityPrunedEvent.class);
        assertEquals(1, prunedEvents.size());
        ActivityAssertions.assertPrunedEvent(prunedEvents.getFirst(), profile, List.of(preInstallOrder.id()));
    }

    @Test
    @DisplayName("records instant deals with active tax rate, clears profile, and drops invalid/unresolved/null-profile deals")
    void recordsInstantDealsAndDropsInvalidInputs() {
        ProfileKey profile = RequestFixtures.profile("Date");
        profileSession.setActiveProfile(profile);
        activityStore.withRetention(Duration.ofDays(14));
        productInfo.register("DIAMOND", "Diamond");

        try (MockedStatic<TaxAPI> taxApiMock = Mockito.mockStatic(TaxAPI.class)) {
            taxApiMock.when(() -> TaxAPI.effectiveTax(profile)).thenReturn(TaxRate.ofPercent(1.25));

            long nowMs = clock.millis();
            // Ignored invalid deals
            eventBus.post(new InstantDealChatEvent.InstantBuy(nowMs, "Diamond", 100.0, 0));
            eventBus.post(new InstantDealChatEvent.InstantSell(nowMs, "Unknown Item Name", 100.0, 5));
            profileSession.setActiveProfile(null);
            eventBus.post(new InstantDealChatEvent.InstantBuy(nowMs, "Diamond", 100.0, 5));
            assertTrue(activityStore.records(profile).isEmpty());

            // Valid deals
            profileSession.setActiveProfile(profile);
            eventBus.post(new InstantDealChatEvent.InstantBuy(nowMs, "Diamond", 1_000.0, 100));
            eventBus.post(new InstantDealChatEvent.InstantSell(nowMs + 100L, "Diamond", 987.5, 100));

            List<BazaarActivityRecord> records = activityStore.records(profile);
            assertEquals(2, records.size());
            ActivityAssertions.assertInstantBuy(records.get(0), "DIAMOND", 1_000.0, 100);
            var sell = ActivityAssertions.assertInstantSell(
                    records.get(1), "DIAMOND", 987.5, TaxRate.ofPercent(1.25), 100
            );
            assertEquals(1_000.0, sell.grossCoins(), 1e-6);
            List<BazaarActivityRecordedEvent> recorded = eventBus.emittedEvents(BazaarActivityRecordedEvent.class);
            assertEquals(2, recorded.size());
            assertEquals(records.get(0), recorded.get(0).getRecord());
            assertEquals(records.get(1), recorded.get(1).getRecord());

            assertEquals(2, BazaarActivityStorage.clear(profile));
            assertTrue(activityStore.records(profile).isEmpty());
            List<BazaarActivityPrunedEvent> prunedEvents = eventBus.emittedEvents(BazaarActivityPrunedEvent.class);
            assertEquals(1, prunedEvents.size());
            assertEquals(2, prunedEvents.getFirst().getPrunedRecords().size());
        }
    }
}
