package com.github.mkram17.bazaarutils.features.notification.order;

import com.github.mkram17.bazaarutils.config.features.notification.OrderNotificationRule;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderPositionEvent;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.config.features.notification.NotificationsConfigFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.features.notification.NotificationEngineFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.notifications.NotificationFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderSlotPosition;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PricingPosition;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationBusType;

import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("OrderNotificationHandler")
class OrderNotificationHandlerTest {
    private static final long BASE_TIME_MS = 1_000_000_000L;

    @org.junit.jupiter.api.Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @org.junit.jupiter.api.Order(2)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    @RegisterExtension
    final ProfileSessionFixture profile = ProfileSessionFixture.extension();

    @RegisterExtension
    final NotificationsConfigFixture config = NotificationsConfigFixture.extension();

    @RegisterExtension
    final NotificationEngineFixture engine = NotificationEngineFixture.extension();

    private OrderNotificationHandler handler;

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @BeforeEach
    void registerHandler() {
        config.setEnabled(true)
                .setOrderNotificationsEnabled(true)
                .setIgnoreCoopPeers(true)
                .clearOrderRules();

        handler = eventBus.register(new OrderNotificationHandler());
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Toggle gating and rule eligibility")
    class GatingAndEligibility {
        @Test
        @DisplayName("requires both master and order toggles to be enabled")
        void checksBothToggles() {
            config.addOrderRule(NotificationFixtures.orderRule()
                    .topics(OrderNotificationTopic.FILLED)
                    .build());

            Order filled = OrderFixtures.buy("ENCHANTED_DIAMOND").price(1200.0).amount(64).placedAt(BASE_TIME_MS).filledAt(BASE_TIME_MS + 10).build();
            ProfileKey key = profile.requireActiveProfile();

            config.setEnabled(false);
            assertFalse(handler.isEnabled());
            eventBus.post(new UserOrderEvent.Filled(filled, key));
            engine.assertNoSubmissions();

            config.setEnabled(true).setOrderNotificationsEnabled(false);
            assertFalse(handler.isEnabled());
            eventBus.post(new UserOrderEvent.Filled(filled, key));
            engine.assertNoSubmissions();

            config.setOrderNotificationsEnabled(true);
            assertTrue(handler.isEnabled());
            eventBus.post(new UserOrderEvent.Filled(filled, key));
            assertEquals(1, engine.submissions(OrderNotificationSubject.class).size());
        }

        @Test
        @DisplayName("fans out to matching rules with distinct routeKeys and shared batchKey, skipping disabled, unmatched, or muted-empty rules")
        void fansOutToMatchingRulesOnly() {
            OrderNotificationRule matchA = NotificationFixtures.orderRule()
                    .topics(OrderNotificationTopic.FILLED)
                    .channels(NotificationBusType.CHAT)
                    .build();
            OrderNotificationRule matchB = NotificationFixtures.orderRule()
                    .topics(OrderNotificationTopic.FILLED, OrderNotificationTopic.EXPIRED)
                    .channels(NotificationBusType.TOAST)
                    .build();
            OrderNotificationRule disabled = NotificationFixtures.orderRule()
                    .disabled()
                    .topics(OrderNotificationTopic.FILLED)
                    .build();
            OrderNotificationRule wrongTopic = NotificationFixtures.orderRule()
                    .topics(OrderNotificationTopic.OUTBID)
                    .build();
            OrderNotificationRule emptyChannels = NotificationFixtures.orderRule()
                    .topics(OrderNotificationTopic.FILLED)
                    .channels()
                    .build();
            OrderNotificationRule allMuted = NotificationFixtures.orderRule()
                    .topics(OrderNotificationTopic.FILLED)
                    .channels(NotificationBusType.SOUND)
                    .build();

            config.muteChannels(NotificationBusType.SOUND)
                    .setOrderRules(matchA, matchB, disabled, wrongTopic, emptyChannels, allMuted);
            Order filled = OrderFixtures.buy("ENCHANTED_DIAMOND").price(1200.0).amount(64).placedAt(BASE_TIME_MS).filledAt(BASE_TIME_MS + 10).build();
            ProfileKey key = profile.requireActiveProfile();

            eventBus.post(new UserOrderEvent.Filled(filled, key));

            var calls = engine.submissions(OrderNotificationSubject.class);
            assertEquals(2, calls.size());
            assertEquals(List.of(matchA.ruleId(), matchB.ruleId()),
                    calls.stream().map(call -> call.route().routeKey()).toList());
            assertEquals(calls.get(0).subject().batchKey(), calls.get(1).subject().batchKey());
            assertFalse(OrderNotificationHandler.isRuleEligible(null, OrderNotificationTopic.FILLED));
        }
    }

    @Nested
    @DisplayName("Position transitions and self-outbid policy")
    class PositionTransitions {
        @ParameterizedTest(name = "{0}")
        @MethodSource("transitionCases")
        @DisplayName("classifies standing transitions according to previous state and per-rule selfOutbid")
        void classifiesPositionTransitions(TransitionCase testCase) {
            config.addOrderRule(NotificationFixtures.orderRule()
                    .selfOutbid(testCase.selfOutbid())
                    .topics(
                            OrderNotificationTopic.COMPETITIVE,
                            OrderNotificationTopic.MATCHED,
                            OrderNotificationTopic.OUTBID
                    )
                    .build());

            Order order = OrderFixtures.buyOrder("ENCHANTED_DIAMOND", 1200.0, 64, BASE_TIME_MS);
            ProfileKey key = profile.requireActiveProfile();

            eventBus.post(new UserOrderPositionEvent(key, order, testCase.current(), testCase.previous()));

            if (testCase.expectedTopic() == null) {
                engine.assertNoSubmissions();
            } else {
                var calls = engine.submissions(OrderNotificationSubject.class);
                assertEquals(1, calls.size());
                assertEquals(testCase.expectedTopic(), calls.getFirst().subject().topic());
            }
        }

        @Test
        @DisplayName("evaluates selfOutbid independently per rule and scopes position evictions by ruleId")
        void evaluatesSelfOutbidPerRuleAndScopesEviction() {
            OrderNotificationRule ignoreSelf = NotificationFixtures.orderRule()
                    .selfOutbid(false)
                    .topics(OrderNotificationTopic.MATCHED)
                    .build();
            OrderNotificationRule countSelf = NotificationFixtures.orderRule()
                    .selfOutbid(true)
                    .topics(OrderNotificationTopic.MATCHED)
                    .build();
            config.setOrderRules(ignoreSelf, countSelf);

            Order order = OrderFixtures.buyOrder("ENCHANTED_DIAMOND", 1200.0, 64, BASE_TIME_MS);
            ProfileKey key = profile.requireActiveProfile();

            eventBus.post(new UserOrderPositionEvent(
                    key,
                    order,
                    NotificationFixtures.sharedTopWithSelf(64, 128, 2),
                    NotificationFixtures.soleTopOfBook(64)
            ));

            var calls = engine.submissions(OrderNotificationSubject.class);
            assertEquals(1, calls.size());
            assertEquals(countSelf.ruleId(), calls.getFirst().route().routeKey());
            assertEquals(OrderNotificationTopic.MATCHED, calls.getFirst().subject().topic());

            assertEquals(1, engine.evictions().size());
            var eviction = engine.evictions().getFirst();
            assertTrue(eviction.routeKeyFilter().test(countSelf.ruleId()));
            assertFalse(eviction.routeKeyFilter().test(ignoreSelf.ruleId()));
        }

        static Stream<TransitionCase> transitionCases() {
            var sole = NotificationFixtures.soleTopOfBook(64);
            var sharedSelf = NotificationFixtures.sharedTopWithSelf(64, 128, 2);
            var sharedExternal = NotificationFixtures.sharedTopWithExternal(64, 128, 2);
            var outbid1 = NotificationFixtures.outbidBy(1);
            var outbid2 = NotificationFixtures.outbidBy(2);

            return Stream.of(
                    new TransitionCase("initial observation (previous == null) suppressed",
                            null, outbid1, false, null),
                    new TransitionCase("unchanged outbid depth suppressed",
                            outbid1, outbid2, false, null),
                    new TransitionCase("COMPETITIVE -> OUTBID emits OUTBID",
                            sole, outbid1, false, OrderNotificationTopic.OUTBID),
                    new TransitionCase("OUTBID -> COMPETITIVE emits COMPETITIVE",
                            outbid1, sole, false, OrderNotificationTopic.COMPETITIVE),
                    new TransitionCase("COMPETITIVE -> MATCHED (external) emits MATCHED",
                            sole, sharedExternal, false, OrderNotificationTopic.MATCHED),
                    new TransitionCase("MATCHED -> OUTBID emits OUTBID",
                            sharedExternal, outbid1, false, OrderNotificationTopic.OUTBID),
                    new TransitionCase("COMPETITIVE -> sharedWithSelf suppressed when selfOutbid=false",
                            sole, sharedSelf, false, null),
                    new TransitionCase("COMPETITIVE -> sharedWithSelf emits MATCHED when selfOutbid=true",
                            sole, sharedSelf, true, OrderNotificationTopic.MATCHED)
            );
        }

        record TransitionCase(
                String label,
                @Nullable PricingPosition.PositionContext previous,
                PricingPosition.PositionContext current,
                boolean selfOutbid,
                @Nullable OrderNotificationTopic expectedTopic
        ) {
            @Override
            public String toString() {
                return label;
            }
        }
    }

    @Nested
    @DisplayName("Lifecycle events and co-op peer filtering")
    class LifecycleAndCoopPeers {
        @Test
        @DisplayName("dispatches PartiallyFilled with filledDelta and Expired with zero delta")
        void dispatchesPartialFillAndExpired() {
            config.addOrderRule(NotificationFixtures.orderRule()
                    .topics(OrderNotificationTopic.PARTIALLY_FILLED, OrderNotificationTopic.EXPIRED)
                    .build());
            ProfileKey key = profile.requireActiveProfile();
            Order partial = OrderFixtures.buy("ENCHANTED_DIAMOND")
                    .price(1200.0)
                    .amount(64)
                    .fill(16)
                    .status(OrderStatus.FillState.of(16, 64, BASE_TIME_MS + 5))
                    .placedAt(BASE_TIME_MS)
                    .lastUpdatedAt(BASE_TIME_MS + 5)
                    .build();
            Order expired = OrderFixtures.sell("ENCHANTED_DIAMOND")
                    .price(1300.0)
                    .amount(64)
                    .status(new OrderStatus.Expired(BASE_TIME_MS + 100, OrderStatus.FillState.of(0, 64, BASE_TIME_MS + 100)))
                    .placedAt(BASE_TIME_MS)
                    .lastUpdatedAt(BASE_TIME_MS + 100)
                    .build();

            eventBus.post(new UserOrderEvent.PartiallyFilled(partial, 16, key));
            eventBus.post(new UserOrderEvent.Expired(expired, key));

            var calls = engine.submissions(OrderNotificationSubject.class);
            assertEquals(2, calls.size());
            assertEquals(OrderNotificationTopic.PARTIALLY_FILLED, calls.get(0).subject().topic());
            assertEquals(16, calls.get(0).subject().filledDelta());
            assertEquals(OrderNotificationTopic.EXPIRED, calls.get(1).subject().topic());
            assertEquals(0, calls.get(1).subject().filledDelta());
        }

        @Test
        @DisplayName("filters confirmed co-op peer orders only when ORDER_IGNORE_COOP_PEERS is true")
        void filtersConfirmedCoopPeersWhenEnabled() {
            config.addOrderRule(NotificationFixtures.orderRule()
                    .topics(OrderNotificationTopic.FILLED)
                    .build());
            ProfileKey key = profile.requireActiveProfile();
            Order peerOrder = OrderFixtures.buy("ENCHANTED_DIAMOND").price(1200.0).amount(64).placedAt(BASE_TIME_MS).coopPeer("CoopMate").build();

            config.setIgnoreCoopPeers(true);
            eventBus.post(new UserOrderEvent.Filled(peerOrder, key));
            engine.assertNoSubmissions();

            config.setIgnoreCoopPeers(false);
            eventBus.post(new UserOrderEvent.Filled(peerOrder, key));

            var calls = engine.submissions(OrderNotificationSubject.class);
            assertEquals(1, calls.size());
            assertEquals(peerOrder, calls.getFirst().subject().order());
        }

        @Test
        @DisplayName("evicts superseded topics even when no rule matches the incoming topic")
        void evictsSupersededTopicsEvenWhenNoRuleMatches() {
            ProfileKey key = profile.requireActiveProfile();
            Order filled = OrderFixtures.buy("ENCHANTED_DIAMOND")
                    .price(1200.0).amount(64).placedAt(BASE_TIME_MS).filledAt(BASE_TIME_MS + 10).build();

            eventBus.post(new UserOrderEvent.Filled(filled, key));

            engine.assertNoSubmissions();
            assertEquals(1, engine.evictions().size());
            var eviction = engine.evictions().getFirst();
            assertEquals(OrderNotificationSubject.class, eviction.subjectType());
            assertEquals(filled.id(), eviction.entityKey());
            assertTrue(eviction.topicFilter().test(OrderNotificationTopic.OUTBID));
            assertTrue(eviction.topicFilter().test(OrderNotificationTopic.PARTIALLY_FILLED));
            assertFalse(eviction.topicFilter().test(OrderNotificationTopic.FILLED));
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("evictionCases")
        @DisplayName("evicts buffered alerts according to terminal lifecycle transition")
        void evictsBufferedAlertsOnTerminalTransitions(EvictionCase testCase) {
            ProfileKey key = profile.requireActiveProfile();
            Order order = testCase.order();
            eventBus.post(testCase.eventFactory().apply(order, key));

            if (testCase.expectedEvictedTopics().isEmpty()) {
                assertTrue(engine.evictions().isEmpty(), "non-terminal event must not evict buffered alerts");
                return;
            }

            assertEquals(1, engine.evictions().size());
            var eviction = engine.evictions().getFirst();
            assertEquals(order.id(), eviction.entityKey());
            for (OrderNotificationTopic topic : OrderNotificationTopic.values()) {
                assertEquals(
                        testCase.expectedEvictedTopics().contains(topic),
                        eviction.topicFilter().test(topic),
                        () -> "Unexpected eviction filter result for " + topic
                );
            }
        }

        static Stream<EvictionCase> evictionCases() {
            Order cancelled = OrderFixtures.buy("ENCHANTED_DIAMOND")
                    .price(1200.0).amount(64).placedAt(BASE_TIME_MS)
                    .slot(OrderSlotPosition.Terminal.INSTANCE)
                    .status(new OrderStatus.Cancelled(BASE_TIME_MS + 20))
                    .build();
            Order partialClaim = OrderFixtures.buy("ENCHANTED_DIAMOND")
                    .price(1200.0).amount(64).partiallyFilled(16, BASE_TIME_MS + 5).claimed(16).placedAt(BASE_TIME_MS).build();
            Order terminalClaim = OrderFixtures.buy("ENCHANTED_DIAMOND")
                    .price(1200.0).amount(64).fill(64).claimed(64).placedAt(BASE_TIME_MS)
                    .slot(OrderSlotPosition.Terminal.INSTANCE)
                    .status(new OrderStatus.Claimed(BASE_TIME_MS + 30))
                    .build();
            Order flippedOrder = OrderFixtures.buy("ENCHANTED_DIAMOND")
                    .price(1200.0).amount(64).fill(64).claimed(64).placedAt(BASE_TIME_MS)
                    .slot(OrderSlotPosition.Terminal.INSTANCE)
                    .status(new OrderStatus.Claimed(BASE_TIME_MS + 40))
                    .build();
            Order newSell = OrderFixtures.sellOrder("ENCHANTED_DIAMOND", 1300.0, 64, BASE_TIME_MS + 40);

            Set<OrderNotificationTopic> openTopics = EnumSet.of(
                    OrderNotificationTopic.COMPETITIVE,
                    OrderNotificationTopic.MATCHED,
                    OrderNotificationTopic.OUTBID,
                    OrderNotificationTopic.PARTIALLY_FILLED
            );
            Set<OrderNotificationTopic> allTopics = EnumSet.allOf(OrderNotificationTopic.class);

            return Stream.of(
                    new EvictionCase("Cancelled evicts open-order topics", cancelled, UserOrderEvent.Cancelled::new, openTopics),
                    new EvictionCase("Non-terminal Claimed evicts nothing", partialClaim, (order, key) -> new UserOrderEvent.Claimed(order, 16, key), Set.of()),
                    new EvictionCase("Terminal Claimed evicts all topics", terminalClaim, (order, key) -> new UserOrderEvent.Claimed(order, 64, key), allTopics),
                    new EvictionCase("Flipped evicts all topics", flippedOrder, (order, key) -> new UserOrderEvent.Flipped(order, newSell, key), allTopics)
            );
        }

        record EvictionCase(
                String label,
                Order order,
                BiFunction<Order, ProfileKey, UserOrderEvent> eventFactory,
                Set<OrderNotificationTopic> expectedEvictedTopics
        ) {
            @Override
            public String toString() {
                return label;
            }
        }
    }
}
