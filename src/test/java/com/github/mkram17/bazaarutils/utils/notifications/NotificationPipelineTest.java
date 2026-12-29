package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.features.debug.DebugDumps;
import com.github.mkram17.bazaarutils.features.notification.NotificationEngine;
import com.github.mkram17.bazaarutils.features.notification.order.OrderNotificationTopic;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.assertions.NotificationAssertions;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.RequestFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.MutableClock;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.notifications.NotificationFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.notifications.RecordingNotificationBus;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastCue;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundCue;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("Notification pipeline")
final class NotificationPipelineTest {
    private static final String START_ISO = "2026-12-13T10:00:00Z";
    private static final ProfileKey TEST_PROFILE = RequestFixtures.profile("Pear");

    private static final NotificationBatchBuffer.Renderer<NotificationSubject> STUB_RENDERER = (subjects, route) -> {
        NotificationSubject lead = subjects.getLast();
        NotificationArtifact.Builder builder = NotificationArtifact.builder(lead, subjects.size());
        if (route.isBusEnabled(NotificationBusType.CHAT)) {
            builder.put(new BusPayload.Chat(Component.literal("batch=" + subjects.size())));
        }
        if (route.isBusEnabled(NotificationBusType.OS)) {
            builder.put(new BusPayload.Os("Alert", "count=" + subjects.size(), BusPayload.Os.Urgency.NORMAL));
        }
        if (route.isBusEnabled(NotificationBusType.COMMAND)) {
            builder.put(new BusPayload.Command("/managebazaarorders"));
        }
        return builder.build();
    };

    @RegisterExtension
    final PlayerChatFixture playerChat = PlayerChatFixture.extension();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Payloads, keys, and artifacts")
    class PayloadsAndArtifacts {
        @ParameterizedTest(name = "{0}")
        @EnumSource(NotificationBusType.class)
        @DisplayName("maps every NotificationBusType to a unique BusPayload.Key in Key.all()")
        void keyBijectionCoversAllBusTypes(NotificationBusType busType) {
            BusPayload.Key<?> key = BusPayload.Key.forBusType(busType);
            assertEquals(busType, key.busType());
            assertTrue(BusPayload.Key.all().contains(key));
            assertEquals(NotificationBusType.values().length, BusPayload.Key.all().size());
        }

        @ParameterizedTest(name = "\"{0}\" -> \"{1}\" (deliverable={2})")
        @CsvSource(delimiter = '|', nullValues = {"<empty>"}, value = {
                "///bz                      | bz            | true",
                "/ / bz                     | bz            | true",
                "/bz §fHard Stone           | bz Hard Stone | true",
                "   /                       | <empty>       | false"
        })
        @DisplayName("canonicalizes BusPayload.Command and rejects blank commands")
        void canonicalizesCommandPayload(String raw, String expected, boolean deliverable) {
            String expectedValue = expected == null ? "" : expected;
            BusPayload.Command payload = new BusPayload.Command(raw);
            assertEquals(expectedValue, payload.normalizedCommand());
            assertEquals(deliverable, payload.isDeliverable());
        }

        @Test
        @DisplayName("strips formatting codes and illegal control characters from BusPayload.Command")
        void stripsControlCharsFromCommand() {
            BusPayload.Command newline = new BusPayload.Command("/bz §fHard Stone\n");
            assertEquals("bz Hard Stone", newline.normalizedCommand());

            BusPayload.Command crlf = new BusPayload.Command("/bz\r\nfoo");
            assertEquals("bzfoo", crlf.normalizedCommand());

            BusPayload.Command nullChar = new BusPayload.Command("/bz\0bar");
            assertEquals("bzbar", nullChar.normalizedCommand());

            BusPayload.Command spacedSlashes = new BusPayload.Command("  ///bz   ");
            assertEquals("bz", spacedSlashes.normalizedCommand());
        }

        @ParameterizedTest(name = "title=\"{0}\", body=\"{1}\" -> deliverable={2}")
        @CsvSource(delimiter = '|', value = {
                "  Alert  |  body  | true",
                "   ''    |  body  | true",
                "  Alert  |  ''    | true",
                "   ''    |  ''    | false"
        })
        @DisplayName("strips whitespace from BusPayload.Os fields and checks deliverability")
        void normalizesOsPayload(String rawTitle, String rawBody, boolean expectedDeliverable) {
            BusPayload.Os payload = new BusPayload.Os(rawTitle, rawBody, BusPayload.Os.Urgency.NORMAL);
            assertEquals(rawTitle.strip(), payload.title());
            assertEquals(rawBody.strip(), payload.body());
            assertEquals(expectedDeliverable, payload.isDeliverable());
        }

        @Test
        @DisplayName("enforces artifact batchSize >= 1, tracks presentKeys, and rejects key mismatch")
        @SuppressWarnings({"unchecked", "rawtypes"})
        void artifactEnforcesBatchSizeAndKeyConsistency() {
            NotificationSubject sub = subject(OrderNotificationTopic.OUTBID, "k1", "outbid");
            assertThrows(IllegalArgumentException.class,
                    () -> NotificationArtifact.builder(sub, 0).build());

            assertThrows(IllegalArgumentException.class, () -> {
                BusPayload.Key rawKey = BusPayload.Key.OS;
                NotificationArtifact.builder(sub, 1)
                        .put(rawKey, new BusPayload.Chat(Component.literal("wrong")));
            });

            NotificationArtifact artifact = NotificationArtifact.builder(sub, 2)
                    .put(BusPayload.Key.CHAT, new BusPayload.Chat(Component.literal("hello")))
                    .build();
            assertTrue(artifact.isBatched());
            assertFalse(artifact.isEmpty());
            assertEquals(Set.of(BusPayload.Key.CHAT), artifact.presentKeys());
            assertTrue(artifact.payload(BusPayload.Key.OS).isEmpty());
        }

        @Test
        @DisplayName("order topics default to Always condition")
        void orderTopicsDefaultToAlwaysCondition() {
            for (OrderNotificationTopic topic : OrderNotificationTopic.values()) {
                assertEquals("Always", topic.condition().describe());
            }
            NotificationRoute filledRoute = NotificationRoute.builder(OrderNotificationTopic.FILLED)
                    .enableBus(NotificationBusType.CHAT)
                    .build();
            assertEquals("Always", filledRoute.routeCondition().describe());
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("BatchPolicy and NotificationBatchBuffer")
    class BatchPolicyAndBuffer {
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
            // Second arrival carries a different route, but the open window keeps openingRoute.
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

            // COMPETITIVE supersedes OUTBID for order-1 and drops the empty OUTBID window.
            assertTrue(buffer.submit(NotificationFixtures.subject(OrderNotificationTopic.COMPETITIVE)
                    .batchKey("k").entityKey("order-1").profile(TEST_PROFILE).build(), competitiveRoute, STUB_RENDERER).isEmpty());
            assertEquals(1, buffer.pendingWindowCount());
            assertEquals(OrderNotificationTopic.COMPETITIVE, buffer.activeWindows().getFirst().topic());

            // Add a second order to the same COMPETITIVE window, then immediately FILLED order-1.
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

            // Submitting a superseding topic on routeA must not evict a sibling routeB's window.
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

            // Route-scoped eviction leaves sibling routes on the same topic intact.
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
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("NotificationDispatcher routing and isolation")
    class DispatcherRoutingAndIsolation {
        @Test
        @DisplayName("evaluates bus conditions and isolates throwing buses without blocking siblings")
        void evaluatesConditionsAndIsolatesBusFailures() {
            MutableClock clock = MutableClock.utc(START_ISO);
            NotificationDispatcher dispatcher = new NotificationDispatcher(clock);
            AtomicBoolean windowUnfocused = new AtomicBoolean(false);

            var chatBus = RecordingNotificationBus.of(BusPayload.Key.CHAT)
                    .failingWith(() -> new IllegalStateException("boom"));
            var osBus = RecordingNotificationBus.of(BusPayload.Key.OS);
            var cmdBus = RecordingNotificationBus.of(BusPayload.Key.COMMAND);
            dispatcher.registerAll(List.of(chatBus, osBus, cmdBus));

            NotificationRoute route = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                    .enableBus(NotificationBusType.CHAT)
                    .enableBus(NotificationBusType.OS)
                    .enableBus(NotificationBusType.COMMAND)
                    .busCondition(BusPayload.Key.OS, NotificationCondition.of("WindowUnfocused", windowUnfocused::get))
                    .build();

            NotificationArtifact artifact = STUB_RENDERER.render(
                    List.of(subject(OrderNotificationTopic.OUTBID, "k", "outbid-1")), route);

            NotificationDispatcher.Trace trace = dispatcher.dispatch(
                    artifact, route, NotificationBatchBuffer.FlushReason.IMMEDIATE);

            var error = playerChat.assertError(
                    PlayerChatFixture.ErrorKind.ERROR, ErrorSource.of("notifications/dispatcher/bus_deliver").with(NotificationBusType.CHAT));
            assertTrue(error.message().contains("chat"));
            assertInstanceOf(IllegalStateException.class, error.cause());
            assertNotNull(error.report());

            osBus.assertEmpty();
            cmdBus.assertDeliveredCount(1);
            assertEquals("managebazaarorders", cmdBus.payloads().getFirst().normalizedCommand());
            assertEquals(1, dispatcher.totalDelivered());
            assertEquals(1, dispatcher.totalSkipped());
            assertEquals(1, dispatcher.totalFailed());
            NotificationAssertions.assertOutcome(trace, NotificationBusType.CHAT, NotificationDispatcher.Trace.OutcomeStatus.FAILED, "boom");
            NotificationAssertions.assertSkippedCondition(trace, NotificationBusType.OS, "WindowUnfocused");
            NotificationAssertions.assertDelivered(trace, NotificationBusType.COMMAND);
        }

        @Test
        @DisplayName("composes repeated route busCondition calls instead of overwriting")
        void routeBusConditionComposesInsteadOfOverwriting() {
            NotificationRoute route = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                    .enableBus(NotificationBusType.OS)
                    .busCondition(BusPayload.Key.OS, NotificationCondition.of("C1", () -> true))
                    .busCondition(BusPayload.Key.OS, NotificationCondition.of("C2", () -> false))
                    .build();

            assertEquals("(C1 && C2)", route.busConditionFor(BusPayload.Key.OS).describe());
        }

        @Test
        @DisplayName("skips undeliverable payloads with PayloadNotDeliverable detail")
        void skipsUndeliverablePayload() {
            NotificationDispatcher dispatcher = new NotificationDispatcher(MutableClock.utc(START_ISO));
            var chatBus = RecordingNotificationBus.of(BusPayload.Key.CHAT);
            dispatcher.register(chatBus);

            NotificationRoute route = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                    .enableBus(NotificationBusType.CHAT)
                    .build();
            NotificationArtifact artifact = NotificationArtifact.builder(subject(OrderNotificationTopic.OUTBID, "k1", "blank"), 1)
                    .put(BusPayload.Key.CHAT, new BusPayload.Chat(Component.literal("   ")))
                    .build();

            NotificationDispatcher.Trace trace = dispatcher.dispatch(
                    artifact, route, NotificationBatchBuffer.FlushReason.IMMEDIATE);

            chatBus.assertEmpty();
            assertEquals(1, dispatcher.totalSkipped());
            NotificationAssertions.assertSkippedCondition(trace, NotificationBusType.CHAT, "PayloadNotDeliverable");
        }

        @Test
        @DisplayName("handles duplicate registration, missing bus, missing payload, and trace history eviction")
        void handlesDuplicateMissingAndEviction() {
            NotificationDispatcher dispatcher = new NotificationDispatcher(MutableClock.utc(START_ISO));
            var first = RecordingNotificationBus.of(BusPayload.Key.CHAT);
            var duplicate = RecordingNotificationBus.of(BusPayload.Key.CHAT);
            var toastBus = RecordingNotificationBus.of(BusPayload.Key.TOAST);

            dispatcher.register(first);
            dispatcher.register(duplicate);
            dispatcher.register(toastBus);

            var duplicateError = playerChat.assertError(
                    PlayerChatFixture.ErrorKind.SILENT, ErrorSource.of("notifications/dispatcher/bus_duplicate").with(NotificationBusType.CHAT));
            assertTrue(duplicateError.message().contains("Duplicate NotificationBus"));
            assertNull(duplicateError.cause());
            assertNotNull(duplicateError.report());

            NotificationRoute route = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                    .enableBus(NotificationBusType.CHAT)
                    .enableBus(NotificationBusType.OS)
                    .enableBus(NotificationBusType.TOAST)
                    .build();
            NotificationArtifact artifact = NotificationArtifact.builder(subject(OrderNotificationTopic.OUTBID, "k1", "outbid"), 1)
                    .put(new BusPayload.Chat(Component.literal("ok")))
                    .build();

            NotificationDispatcher.Trace trace = dispatcher.dispatch(
                    artifact, route, NotificationBatchBuffer.FlushReason.IMMEDIATE);
            first.assertDeliveredCount(1);
            duplicate.assertEmpty();
            NotificationAssertions.assertOutcome(trace, NotificationBusType.TOAST, NotificationDispatcher.Trace.OutcomeStatus.SKIPPED_NO_PAYLOAD);
            NotificationAssertions.assertOutcome(trace, NotificationBusType.OS, NotificationDispatcher.Trace.OutcomeStatus.SKIPPED_NO_BUS);

            for (int i = 0; i < NotificationDispatcher.TRACE_HISTORY_CAPACITY + 5; i++) {
                dispatcher.dispatch(artifact, route, NotificationBatchBuffer.FlushReason.IMMEDIATE);
            }
            assertEquals(NotificationDispatcher.TRACE_HISTORY_CAPACITY, dispatcher.recentTraces().size());
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("soundSuppressionCases")
        @DisplayName("suppresses vanilla toast sound only when SOUND is DELIVERED and keeps enum trace order")
        void soundDeliverySuppressesToastVanillaSoundOnlyOnDelivered(SoundSuppressionCase testCase) {
            NotificationDispatcher dispatcher = new NotificationDispatcher(MutableClock.utc(START_ISO));
            var toastBus = RecordingNotificationBus.of(BusPayload.Key.TOAST);
            dispatcher.register(toastBus);

            if (testCase.registerSoundBus()) {
                var soundBus = RecordingNotificationBus.of(BusPayload.Key.SOUND)
                        .withCondition(NotificationCondition.of("SoundAllowed", () -> testCase.allowSoundCondition()));
                if (testCase.failSoundDelivery()) {
                    soundBus.failingWith(() -> new IllegalStateException("audio boom"));
                }
                dispatcher.register(soundBus);
            }

            NotificationRoute route = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                    .enableBus(NotificationBusType.TOAST)
                    .enableBus(NotificationBusType.SOUND)
                    .build();
            NotificationArtifact.Builder artifactBuilder = NotificationArtifact.builder(
                    subject(OrderNotificationTopic.OUTBID, "k1", "outbid"), 1)
                    .put(new BusPayload.Toast(ToastCue.of(Component.literal("Outbid"), null)));
            if (testCase.includeSoundPayload()) {
                artifactBuilder.put(new BusPayload.Sound(
                        SoundCue.ui(Identifier.withDefaultNamespace("ui.button.click"), 1.0f, 1.0f)));
            }

            NotificationDispatcher.Trace trace = dispatcher.dispatch(
                    artifactBuilder.build(), route, NotificationBatchBuffer.FlushReason.IMMEDIATE);

            assertEquals(NotificationBusType.TOAST, trace.outcomes().get(0).busType());
            assertEquals(NotificationBusType.SOUND, trace.outcomes().get(1).busType());
            NotificationAssertions.assertOutcome(trace, NotificationBusType.SOUND, testCase.expectedSoundStatus());
            toastBus.assertDeliveredCount(1);
            assertEquals(testCase.expectedToastVanillaSound(), toastBus.payloads().getFirst().toast().playVanillaSound());
        }

        Stream<SoundSuppressionCase> soundSuppressionCases() {
            return Stream.of(
                    new SoundSuppressionCase("DELIVERED suppresses vanilla toast sound",
                            true, true, true, false, NotificationDispatcher.Trace.OutcomeStatus.DELIVERED, false),
                    new SoundSuppressionCase("SKIPPED_CONDITION preserves vanilla toast sound",
                            true, true, false, false, NotificationDispatcher.Trace.OutcomeStatus.SKIPPED_CONDITION, true),
                    new SoundSuppressionCase("SKIPPED_NO_PAYLOAD preserves vanilla toast sound",
                            true, false, true, false, NotificationDispatcher.Trace.OutcomeStatus.SKIPPED_NO_PAYLOAD, true),
                    new SoundSuppressionCase("SKIPPED_NO_BUS preserves vanilla toast sound",
                            false, true, true, false, NotificationDispatcher.Trace.OutcomeStatus.SKIPPED_NO_BUS, true),
                    new SoundSuppressionCase("FAILED preserves vanilla toast sound",
                            true, true, true, true, NotificationDispatcher.Trace.OutcomeStatus.FAILED, true)
            );
        }

        record SoundSuppressionCase(
                String label,
                boolean registerSoundBus,
                boolean includeSoundPayload,
                boolean allowSoundCondition,
                boolean failSoundDelivery,
                NotificationDispatcher.Trace.OutcomeStatus expectedSoundStatus,
                boolean expectedToastVanillaSound
        ) {
            @Override
            public String toString() {
                return label;
            }
        }
    }

    @Nested
    @DisplayName("End-to-end buffer and dispatcher")
    class EndToEndPipeline {
        @Test
        @DisplayName("route condition gates both admission and deferred dispatch")
        void routeConditionGatesAdmissionAndDispatch() {
            MutableClock clock = MutableClock.utc(START_ISO);
            NotificationBatchBuffer buffer = new NotificationBatchBuffer(clock);
            NotificationDispatcher dispatcher = new NotificationDispatcher(clock);
            var chatBus = RecordingNotificationBus.of(BusPayload.Key.CHAT);
            dispatcher.register(chatBus);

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

            // NotificationEngine dump omits Recent Admission Skips when empty and includes it when populated.
            NotificationEngine.State emptyState = new NotificationEngine.State(clock, List.of());
            String emptyDump = new DebugDumps(List.of(emptyState.dumpEntry())).build(emptyState.dumpEntry()).toPlainBody();
            assertFalse(emptyDump.contains("Recent Admission Skips"), emptyDump);

            NotificationEngine.State state = new NotificationEngine.State(clock, List.of(chatBus));
            state.buffer().submit(subject(OrderNotificationTopic.OUTBID, "k-skip", "s1"), route, STUB_RENDERER);
            String populatedDump = new DebugDumps(List.of(state.dumpEntry())).build(state.dumpEntry()).toPlainBody();
            assertTrue(populatedDump.contains("Recent Admission Skips (newest -> oldest)"), populatedDump);
            assertTrue(populatedDump.contains("condition: OrdersClosed"), populatedDump);

            allowed.set(true);
            assertTrue(buffer.submit(subject(OrderNotificationTopic.OUTBID, "k", "b"), route, STUB_RENDERER).isEmpty());
            assertEquals(1, buffer.pendingWindowCount());

            allowed.set(false);
            clock.advance(Duration.ofSeconds(3));
            List<NotificationBatchBuffer.ReadyNotification> flushed = buffer.drainExpired();
            assertEquals(1, flushed.size());

            NotificationDispatcher.Trace trace = dispatcher.dispatch(flushed.getFirst());
            chatBus.assertEmpty();
            var outcome = NotificationAssertions.assertSkippedCondition(trace, NotificationBusType.CHAT, "OrdersClosed");
            assertEquals("skipped_condition(OrdersClosed)", outcome.describe());
            assertTrue(trace.describe().contains("chat=skipped_condition(OrdersClosed)"));
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static NotificationSubject subject(OrderNotificationTopic topic, String batchKey, String label) {
        return NotificationFixtures.subject(topic)
                .batchKey(batchKey)
                .profile(TEST_PROFILE)
                .label(label)
                .build();
    }

    // ── Nested Types ──────────────────────────────────────────────────────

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
