package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.features.notification.order.OrderNotificationTopic;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.RequestFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.MutableClock;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.notifications.NotificationFixtures;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;

import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("NotificationBatchBuffer and BatchPolicy")
class NotificationBatchBufferTest {
    private static final String START_ISO = "2026-12-13T10:00:00Z";
    private static final ProfileKey TEST_PROFILE = RequestFixtures.profile("Pear");

    private static final NotificationBatchBuffer.Renderer<NotificationSubject> STUB_RENDERER = (subjects, route) -> {
        NotificationSubject lead = subjects.getLast();
        NotificationArtifact.Builder builder = NotificationArtifact.builder(lead, subjects.size());
        if (route.isBusEnabled(NotificationBusType.CHAT)) {
            builder.put(new BusPayload.Chat(Component.literal("batch=" + subjects.size())));
        }

        return builder.build();
    };

    @RegisterExtension
    final PlayerChatFixture playerChat = PlayerChatFixture.extension();

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @ParameterizedTest(name = "window={0}ms, maxWait={1}ms, maxBatch={2} -> enabled={3}, maxWait={4}ms")
    @CsvSource(delimiter = '|', value = {
            "0    | 0    | 5 | false | 0",
            "2000 | 5000 | 1 | false | 0",
            "3000 | 1000 | 5 | true  | 3000",
            "2000 | 6000 | 8 | true  | 6000"
    })
    @DisplayName("normalizes degenerate and inverted BatchPolicy bounds")
    void normalizesBatchPolicy(
            long windowMs,
            long maxWaitMs,
            int maxBatchSize,
            boolean expectedEnabled,
            long expectedMaxWaitMs
    ) {
        NotificationRoute.BatchPolicy policy = NotificationRoute.BatchPolicy.windowed(
                Duration.ofMillis(windowMs), Duration.ofMillis(maxWaitMs), maxBatchSize);
        assertEquals(expectedEnabled, policy.enabled());
        assertEquals(Duration.ofMillis(expectedMaxWaitMs), policy.maxWait());
    }

    @Test
    @DisplayName("rejects negative durations and non-positive maxBatchSize in BatchPolicy")
    void rejectsInvalidBatchPolicyBounds() {
        assertThrows(IllegalArgumentException.class,
                () -> NotificationRoute.BatchPolicy.windowed(Duration.ofMillis(-1), Duration.ofSeconds(1), 2));
        assertThrows(IllegalArgumentException.class,
                () -> NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(1), Duration.ofMillis(-1), 2));
        assertThrows(IllegalArgumentException.class,
                () -> NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(1), Duration.ofSeconds(2), 0));
    }

    @Test
    @DisplayName("flushes immediate policies without buffering")
    void immediatePolicyFlushesWithoutBuffering() {
        MutableClock clock = MutableClock.utc(START_ISO);
        NotificationBatchBuffer buffer = new NotificationBatchBuffer(clock);
        NotificationRoute route = NotificationRoute.builder(OrderNotificationTopic.FILLED)
                .batchPolicy(NotificationRoute.BatchPolicy.immediate())
                .enableBus(NotificationBusType.CHAT)
                .build();

        Optional<NotificationBatchBuffer.ReadyNotification> ready = buffer.submit(
                subject(OrderNotificationTopic.FILLED, "p1", "filled-1"), route, STUB_RENDERER);

        assertTrue(ready.isPresent());
        assertEquals(NotificationBatchBuffer.FlushReason.IMMEDIATE, ready.get().reason());
        assertEquals(1, ready.get().artifact().batchSize());
        assertEquals(0, buffer.pendingWindowCount());
    }

    @Test
    @DisplayName("distinguishes WINDOW_ELAPSED (including equal tie) and MAX_WAIT_ELAPSED under bursts")
    void distinguishesWindowAndMaxWaitElapsed() {
        MutableClock clock = MutableClock.utc(START_ISO);
        NotificationBatchBuffer buffer = new NotificationBatchBuffer(clock);

        NotificationRoute equalRoute = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(2), Duration.ofSeconds(2), 5))
                .enableBus(NotificationBusType.CHAT)
                .build();
        assertTrue(buffer.submit(subject(OrderNotificationTopic.OUTBID, "k-eq", "a"), equalRoute, STUB_RENDERER).isEmpty());
        clock.advance(Duration.ofSeconds(2));
        List<NotificationBatchBuffer.ReadyNotification> eqFlushed = buffer.drainExpired();
        assertEquals(1, eqFlushed.size());
        assertEquals(NotificationBatchBuffer.FlushReason.WINDOW_ELAPSED, eqFlushed.getFirst().reason());

        NotificationRoute route = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(2), Duration.ofSeconds(5), 10))
                .enableBus(NotificationBusType.CHAT)
                .build();

        assertTrue(buffer.submit(subject(OrderNotificationTopic.OUTBID, "k", "a"), route, STUB_RENDERER).isEmpty());
        clock.advanceMillis(1500);
        assertTrue(buffer.drainExpired().isEmpty());

        assertTrue(buffer.submit(subject(OrderNotificationTopic.OUTBID, "k", "b"), route, STUB_RENDERER).isEmpty());
        clock.advanceMillis(1500);
        assertTrue(buffer.drainExpired().isEmpty(), "debounce window should reset on second arrival");

        clock.advanceMillis(2100);
        List<NotificationBatchBuffer.ReadyNotification> flushed = buffer.drainExpired();
        assertEquals(1, flushed.size());
        assertEquals(2, flushed.getFirst().artifact().batchSize());
        assertEquals(NotificationBatchBuffer.FlushReason.MAX_WAIT_ELAPSED, flushed.getFirst().reason());
    }

    @Test
    @DisplayName("handles MAX_BATCH_SIZE, flushAll (FORCED), and clear cleanly")
    void maxBatchSizeFlushAllAndClear() {
        MutableClock clock = MutableClock.utc(START_ISO);
        NotificationBatchBuffer buffer = new NotificationBatchBuffer(clock);
        NotificationRoute route = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(5), Duration.ofSeconds(10), 2))
                .enableBus(NotificationBusType.CHAT)
                .build();

        assertTrue(buffer.submit(subject(OrderNotificationTopic.OUTBID, "k", "a"), route, STUB_RENDERER).isEmpty());
        Optional<NotificationBatchBuffer.ReadyNotification> second =
                buffer.submit(subject(OrderNotificationTopic.OUTBID, "k", "b"), route, STUB_RENDERER);

        assertTrue(second.isPresent());
        assertEquals(2, second.get().artifact().batchSize());
        assertEquals(NotificationBatchBuffer.FlushReason.MAX_BATCH_SIZE, second.get().reason());
        assertEquals(0, buffer.pendingWindowCount());

        buffer.submit(subject(OrderNotificationTopic.OUTBID, "k2", "c"), route, STUB_RENDERER);
        List<NotificationBatchBuffer.ReadyNotification> forced = buffer.flushAll();
        assertEquals(1, forced.size());
        assertEquals(NotificationBatchBuffer.FlushReason.FORCED, forced.getFirst().reason());

        buffer.submit(subject(OrderNotificationTopic.OUTBID, "k3", "d"), route, STUB_RENDERER);
        assertEquals(1, buffer.pendingWindowCount());
        buffer.clear();
        assertEquals(0, buffer.pendingWindowCount());
    }

    @Test
    @DisplayName("isolates batch slots by topic, subject class, and batchKey with independent deadlines")
    void isolatesBatchSlotsByTopicSubjectClassAndKey() {
        MutableClock clock = MutableClock.utc(START_ISO);
        NotificationBatchBuffer buffer = new NotificationBatchBuffer(clock);
        NotificationRoute outbidRoute = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(2), Duration.ofSeconds(10), 5))
                .enableBus(NotificationBusType.CHAT)
                .build();
        NotificationRoute filledRoute = NotificationRoute.builder(OrderNotificationTopic.FILLED)
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(5), Duration.ofSeconds(10), 5))
                .enableBus(NotificationBusType.CHAT)
                .build();

        buffer.submit(subject(OrderNotificationTopic.OUTBID, "same-key", "a"), outbidRoute, STUB_RENDERER);
        buffer.submit(subject(OrderNotificationTopic.FILLED, "same-key", "b"), filledRoute, STUB_RENDERER);
        buffer.submit(new AlternateSubject(OrderNotificationTopic.OUTBID, "same-key"), outbidRoute,
                (submissions, reason) -> NotificationArtifact.builder(submissions.getLast(), submissions.size())
                        .put(new BusPayload.Chat(Component.literal("alt=" + submissions.size()))).build());

        assertEquals(3, buffer.pendingWindowCount());

        clock.advance(Duration.ofSeconds(2));
        List<NotificationBatchBuffer.ReadyNotification> expired = buffer.drainExpired();
        assertEquals(2, expired.size(), "Only the two OUTBID 2s windows should expire");
        assertEquals(1, buffer.pendingWindowCount(), "FILLED 5s window must remain open");
    }

    @Test
    @DisplayName("preserves opening route snapshot across mid-window arrivals")
    void preservesOpeningRouteSnapshotMidWindow() {
        MutableClock clock = MutableClock.utc(START_ISO);
        NotificationBatchBuffer buffer = new NotificationBatchBuffer(clock);
        NotificationRoute openingRoute = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(2), Duration.ofSeconds(10), 5))
                .enableBus(NotificationBusType.CHAT)
                .build();
        NotificationRoute laterRoute = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(30), Duration.ofSeconds(60), 2))
                .enableBus(NotificationBusType.OS)
                .build();

        buffer.submit(subject(OrderNotificationTopic.OUTBID, "k", "first"), openingRoute, STUB_RENDERER);
        assertTrue(buffer.submit(subject(OrderNotificationTopic.OUTBID, "k", "second"), laterRoute, STUB_RENDERER).isEmpty());

        clock.advance(Duration.ofSeconds(2));
        List<NotificationBatchBuffer.ReadyNotification> flushed = buffer.drainExpired();
        assertEquals(1, flushed.size());
        assertSame(openingRoute, flushed.getFirst().route());
        assertEquals(2, flushed.getFirst().artifact().batchSize());
        assertEquals(Set.of(NotificationBusType.CHAT), flushed.getFirst().route().enabledBuses());
    }

    @Test
    @DisplayName("isolates renderer failures on flushAll and reports structured error")
    void isolatesRendererFailureOnFlush() {
        MutableClock clock = MutableClock.utc(START_ISO);
        NotificationBatchBuffer buffer = new NotificationBatchBuffer(clock);
        NotificationRoute route = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(2), Duration.ofSeconds(5), 5))
                .enableBus(NotificationBusType.CHAT)
                .build();

        NotificationBatchBuffer.Renderer<NotificationSubject> failingRenderer = (subjects, targetRoute) -> {
            throw new IllegalStateException("render boom");
        };

        buffer.submit(subject(OrderNotificationTopic.OUTBID, "bad", "a"), route, failingRenderer);
        buffer.submit(subject(OrderNotificationTopic.OUTBID, "good", "b"), route, STUB_RENDERER);
        assertEquals(2, buffer.activeWindows().size());

        List<NotificationBatchBuffer.ReadyNotification> flushed = buffer.flushAll();
        var renderError = playerChat.assertError(
                PlayerChatFixture.ErrorKind.ERROR, ErrorSource.of("notifications/batch/render").with(OrderNotificationTopic.OUTBID));
        assertTrue(renderError.message().contains("order.outbid"));
        assertInstanceOf(IllegalStateException.class, renderError.cause());
        assertNotNull(renderError.report());

        assertEquals(1, flushed.size());
        assertEquals("good", flushed.getFirst().artifact().subject().batchKey());
        assertTrue(buffer.activeWindows().isEmpty());
    }

    @Test
    @DisplayName("isolates batch slots by routeKey when topic and batchKey match")
    void isolatesBatchSlotsByRouteKey() {
        MutableClock clock = MutableClock.utc(START_ISO);
        NotificationBatchBuffer buffer = new NotificationBatchBuffer(clock);
        NotificationRoute routeA = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .routeKey("rule-a")
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(2), Duration.ofSeconds(10), 5))
                .enableBus(NotificationBusType.CHAT)
                .build();
        NotificationRoute routeB = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .routeKey("rule-b")
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(5), Duration.ofSeconds(10), 5))
                .enableBus(NotificationBusType.OS)
                .build();

        buffer.submit(subject(OrderNotificationTopic.OUTBID, "same-key", "a"), routeA, STUB_RENDERER);
        buffer.submit(subject(OrderNotificationTopic.OUTBID, "same-key", "b"), routeB, STUB_RENDERER);

        assertEquals(2, buffer.pendingWindowCount());
        clock.advance(Duration.ofSeconds(2));
        List<NotificationBatchBuffer.ReadyNotification> expired = buffer.drainExpired();
        assertEquals(1, expired.size());
        assertEquals("rule-a", expired.getFirst().route().routeKey());
        assertEquals(1, buffer.pendingWindowCount());
    }

    @Test
    @DisplayName("coalesces same entityKey within a window and counts distinct entities toward maxBatchSize")
    void coalescesSameEntityKeyAndCountsDistinctEntities() {
        MutableClock clock = MutableClock.utc(START_ISO);
        NotificationBatchBuffer buffer = new NotificationBatchBuffer(clock);
        NotificationRoute route = NotificationRoute.builder(OrderNotificationTopic.PARTIALLY_FILLED)
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(5), Duration.ofSeconds(10), 2))
                .enableBus(NotificationBusType.CHAT)
                .build();

        NotificationBatchBuffer.Renderer<NotificationFixtures.TestSubject> sumRenderer = (subjects, targetRoute) -> {
            int sum = subjects.stream().mapToInt(NotificationFixtures.TestSubject::count).sum();
            return NotificationArtifact.builder(subjects.getLast(), subjects.size())
                    .put(new BusPayload.Chat(Component.literal("entities=" + subjects.size() + ",sum=" + sum)))
                    .build();
        };

        NotificationFixtures.TestSubject e1a = NotificationFixtures.subject(OrderNotificationTopic.PARTIALLY_FILLED)
                .batchKey("k").entityKey("entity-1").profile(TEST_PROFILE).count(10).build();
        NotificationFixtures.TestSubject e1b = NotificationFixtures.subject(OrderNotificationTopic.PARTIALLY_FILLED)
                .batchKey("k").entityKey("entity-1").profile(TEST_PROFILE).count(15).build();
        NotificationFixtures.TestSubject e2 = NotificationFixtures.subject(OrderNotificationTopic.PARTIALLY_FILLED)
                .batchKey("k").entityKey("entity-2").profile(TEST_PROFILE).count(7).build();

        assertTrue(buffer.submit(e1a, route, sumRenderer).isEmpty());
        assertTrue(buffer.submit(e1b, route, sumRenderer).isEmpty(),
                "coalescing same entityKey must not trip maxBatchSize=2");
        assertEquals(1, buffer.activeWindows().getFirst().subjectCount());

        Optional<NotificationBatchBuffer.ReadyNotification> flushed = buffer.submit(e2, route, sumRenderer);
        assertTrue(flushed.isPresent());
        assertEquals(NotificationBatchBuffer.FlushReason.MAX_BATCH_SIZE, flushed.get().reason());
        assertEquals(2, flushed.get().artifact().batchSize());
        assertEquals("entities=2,sum=32",
                flushed.get().artifact().payload(BusPayload.Key.CHAT).orElseThrow().message().getString());
    }

    @Test
    @DisplayName("supersedes stale buffered entities across topics on both windowed and immediate submits")
    void supersedesStaleBufferedEntitiesOnSubmit() {
        MutableClock clock = MutableClock.utc(START_ISO);
        NotificationBatchBuffer buffer = new NotificationBatchBuffer(clock);
        NotificationRoute outbidRoute = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .routeKey("rule-1")
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(5), Duration.ofSeconds(10), 5))
                .enableBus(NotificationBusType.CHAT)
                .build();
        NotificationRoute competitiveRoute = NotificationRoute.builder(OrderNotificationTopic.COMPETITIVE)
                .routeKey("rule-1")
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(5), Duration.ofSeconds(10), 5))
                .enableBus(NotificationBusType.CHAT)
                .build();
        NotificationRoute filledImmediate = NotificationRoute.builder(OrderNotificationTopic.FILLED)
                .routeKey("rule-1")
                .batchPolicy(NotificationRoute.BatchPolicy.immediate())
                .enableBus(NotificationBusType.CHAT)
                .build();

        buffer.submit(NotificationFixtures.subject(OrderNotificationTopic.OUTBID)
                .batchKey("k").entityKey("order-1").profile(TEST_PROFILE).build(), outbidRoute, STUB_RENDERER);
        assertEquals(1, buffer.pendingWindowCount());

        assertTrue(buffer.submit(NotificationFixtures.subject(OrderNotificationTopic.COMPETITIVE)
                .batchKey("k").entityKey("order-1").profile(TEST_PROFILE).build(), competitiveRoute, STUB_RENDERER).isEmpty());
        assertEquals(1, buffer.pendingWindowCount());
        assertEquals(OrderNotificationTopic.COMPETITIVE, buffer.activeWindows().getFirst().topic());

        buffer.submit(NotificationFixtures.subject(OrderNotificationTopic.COMPETITIVE)
                .batchKey("k").entityKey("order-2").profile(TEST_PROFILE).build(), competitiveRoute, STUB_RENDERER);
        Optional<NotificationBatchBuffer.ReadyNotification> ready = buffer.submit(
                NotificationFixtures.subject(OrderNotificationTopic.FILLED)
                        .batchKey("k").entityKey("order-1").profile(TEST_PROFILE).build(),
                filledImmediate,
                STUB_RENDERER
        );
        assertTrue(ready.isPresent());
        assertEquals(1, buffer.pendingWindowCount());
        assertEquals(1, buffer.activeWindows().getFirst().subjectCount(),
                "only order-2 should remain buffered after order-1 FILLED");

        NotificationRoute matchedRouteA = NotificationRoute.builder(OrderNotificationTopic.MATCHED)
                .routeKey("rule-a")
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(5), Duration.ofSeconds(10), 5))
                .enableBus(NotificationBusType.CHAT)
                .build();
        NotificationRoute matchedRouteB = NotificationRoute.builder(OrderNotificationTopic.MATCHED)
                .routeKey("rule-b")
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(5), Duration.ofSeconds(10), 5))
                .enableBus(NotificationBusType.CHAT)
                .build();
        NotificationRoute competitiveRouteA = NotificationRoute.builder(OrderNotificationTopic.COMPETITIVE)
                .routeKey("rule-a")
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(5), Duration.ofSeconds(10), 5))
                .enableBus(NotificationBusType.CHAT)
                .build();

        buffer.submit(NotificationFixtures.subject(OrderNotificationTopic.MATCHED)
                .batchKey("k").entityKey("order-3").profile(TEST_PROFILE).build(), matchedRouteA, STUB_RENDERER);
        buffer.submit(NotificationFixtures.subject(OrderNotificationTopic.MATCHED)
                .batchKey("k").entityKey("order-3").profile(TEST_PROFILE).build(), matchedRouteB, STUB_RENDERER);
        buffer.submit(NotificationFixtures.subject(OrderNotificationTopic.COMPETITIVE)
                .batchKey("k").entityKey("order-3").profile(TEST_PROFILE).build(), competitiveRouteA, STUB_RENDERER);

        List<NotificationBatchBuffer.ReadyNotification> remaining = buffer.flushAll();
        List<Object> survivingMatchedRoutes = remaining.stream()
                .filter(item -> item.artifact().subject().topic() == OrderNotificationTopic.MATCHED)
                .map(item -> item.route().routeKey())
                .toList();
        assertEquals(List.of("rule-b"), survivingMatchedRoutes);
    }

    @Test
    @DisplayName("evict removes matching entities across routes and drops windows that become empty")
    void evictRemovesMatchingEntitiesAndDropsEmptyWindows() {
        MutableClock clock = MutableClock.utc(START_ISO);
        NotificationBatchBuffer buffer = new NotificationBatchBuffer(clock);
        NotificationRoute routeA = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .routeKey("rule-a")
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(5), Duration.ofSeconds(10), 5))
                .enableBus(NotificationBusType.CHAT)
                .build();
        NotificationRoute routeB = NotificationRoute.builder(OrderNotificationTopic.FILLED)
                .routeKey("rule-b")
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(5), Duration.ofSeconds(10), 5))
                .enableBus(NotificationBusType.CHAT)
                .build();

        buffer.submit(NotificationFixtures.subject(OrderNotificationTopic.OUTBID)
                .batchKey("k").entityKey("order-1").profile(TEST_PROFILE).build(), routeA, STUB_RENDERER);
        buffer.submit(NotificationFixtures.subject(OrderNotificationTopic.FILLED)
                .batchKey("k").entityKey("order-1").profile(TEST_PROFILE).build(), routeB, STUB_RENDERER);

        buffer.evict(NotificationFixtures.TestSubject.class, "order-1",
                topic -> topic instanceof OrderNotificationTopic orderTopic && orderTopic.isOpenOrder());

        assertEquals(1, buffer.pendingWindowCount());
        assertEquals(OrderNotificationTopic.FILLED, buffer.activeWindows().getFirst().topic());

        NotificationRoute routeC = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .routeKey("rule-c")
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(5), Duration.ofSeconds(10), 5))
                .enableBus(NotificationBusType.CHAT)
                .build();
        buffer.submit(NotificationFixtures.subject(OrderNotificationTopic.OUTBID)
                .batchKey("k").entityKey("order-2").profile(TEST_PROFILE).build(), routeA, STUB_RENDERER);
        buffer.submit(NotificationFixtures.subject(OrderNotificationTopic.OUTBID)
                .batchKey("k").entityKey("order-2").profile(TEST_PROFILE).build(), routeC, STUB_RENDERER);

        buffer.evict(NotificationFixtures.TestSubject.class, "order-2", "rule-a"::equals, topic -> true);
        assertEquals(2, buffer.pendingWindowCount());
        List<NotificationBatchBuffer.ReadyNotification> flushed = buffer.flushAll();
        List<Object> survivingOutbidRoutes = flushed.stream()
                .filter(ready -> ready.artifact().subject().topic() == OrderNotificationTopic.OUTBID)
                .map(ready -> ready.route().routeKey())
                .toList();
        assertEquals(List.of("rule-c"), survivingOutbidRoutes);
    }

    @Test
    @DisplayName("records admission skips when routeCondition fails on submit")
    void recordsAdmissionSkipsWhenRouteConditionFails() {
        MutableClock clock = MutableClock.utc(START_ISO);
        NotificationBatchBuffer buffer = new NotificationBatchBuffer(clock);
        AtomicBoolean allowed = new AtomicBoolean(false);
        NotificationRoute route = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(2), Duration.ofSeconds(5), 5))
                .enableBus(NotificationBusType.CHAT)
                .routeCondition(NotificationCondition.of("OrdersClosed", allowed::get))
                .build();

        assertTrue(buffer.submit(subject(OrderNotificationTopic.OUTBID, "k", "a"), route, STUB_RENDERER).isEmpty());
        assertEquals(0, buffer.pendingWindowCount());
        assertEquals(1, buffer.totalAdmissionSkipped());
        assertEquals(1, buffer.recentAdmissionSkips().size());
        assertEquals("OrdersClosed", buffer.recentAdmissionSkips().getFirst().condition());

        allowed.set(true);
        assertTrue(buffer.submit(subject(OrderNotificationTopic.OUTBID, "k", "b"), route, STUB_RENDERER).isEmpty());
        assertEquals(1, buffer.pendingWindowCount());
    }

    private static NotificationSubject subject(OrderNotificationTopic topic, String batchKey, String label) {
        return NotificationFixtures.subject(topic)
                .batchKey(batchKey)
                .profile(TEST_PROFILE)
                .label(label)
                .build();
    }

    private record AlternateSubject(
            @NotNull OrderNotificationTopic topic,
            @NotNull Object batchKey
    ) implements NotificationSubject {
        @Override
        public @NotNull ProfileKey getProfileKey() {
            return TEST_PROFILE;
        }

        @Override
        public @NotNull String describe() {
            return "alt(" + batchKey + ")";
        }
    }
}
