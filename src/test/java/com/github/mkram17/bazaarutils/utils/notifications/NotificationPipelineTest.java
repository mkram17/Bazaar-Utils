package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.features.notification.order.OrderNotificationTopic;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastCue;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastHolder;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastProgress;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastTheme;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundCue;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("Notification pipeline")
final class NotificationPipelineTest {
    private static final ProfileKey TEST_PROFILE = new ProfileKey(new UUID(0L, 1L), "Pear");

    private static final NotificationBatchBuffer.Renderer<StubSubject> STUB_RENDERER = (subjects, route) -> {
        StubSubject lead = subjects.getLast();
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

    @Test
    void conditionAlgebraComposesAndSimplifiesCleanly() {
        StubSubject onProfile = new StubSubject(OrderNotificationTopic.OUTBID, "k1", "on", true);
        StubSubject offProfile = new StubSubject(OrderNotificationTopic.OUTBID, "k2", "off", false);

        NotificationCondition<BusPayload> currentProfile = NotificationCondition.currentProfileOnly();
        NotificationCondition<BusPayload> combined = NotificationCondition.all(List.of(
                NotificationCondition.always(),
                currentProfile,
                NotificationCondition.<BusPayload>never().negate()
        ));

        assertSame(currentProfile, combined);
        assertSame(currentProfile, combined.and(combined));
        assertSame(NotificationCondition.never(), combined.and(combined.negate()));
        assertSame(NotificationCondition.always(), combined.or(combined.negate()));
        assertSame(currentProfile, combined.negate().negate());
        assertEquals("CurrentProfileOnly", combined.describe());
        assertTrue(combined.testSubject(onProfile));
        assertFalse(combined.testSubject(offProfile));
    }

    @Test
    void immediateAndDegenerateBatchPoliciesFlushWithoutBuffering() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-13T10:00:00Z"));
        NotificationBatchBuffer buffer = new NotificationBatchBuffer(clock);

        assertFalse(NotificationRoute.BatchPolicy.windowed(Duration.ZERO, Duration.ZERO, 5).enabled());
        assertFalse(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(2), Duration.ofSeconds(5), 1).enabled());
        assertEquals(Duration.ofSeconds(3),
                NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(3), Duration.ofSeconds(1), 5).maxWait());

        NotificationRoute route = NotificationRoute.builder(OrderNotificationTopic.FILLED)
                .batchPolicy(NotificationRoute.BatchPolicy.immediate())
                .enableBus(NotificationBusType.CHAT)
                .build();

        StubSubject subject = new StubSubject(OrderNotificationTopic.FILLED, "p1", "filled-1");
        Optional<NotificationBatchBuffer.ReadyNotification> ready = buffer.submit(subject, route, STUB_RENDERER);

        assertTrue(ready.isPresent());
        assertEquals(NotificationBatchBuffer.FlushReason.IMMEDIATE, ready.get().reason());
        assertEquals(1, ready.get().artifact().batchSize());
        assertEquals(0, buffer.pendingWindowCount());
    }

    @Test
    void windowedPolicyDistinguishesWindowElapsedAndMaxWaitElapsed() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-13T10:00:00Z"));
        NotificationBatchBuffer buffer = new NotificationBatchBuffer(clock);

        // Single event with window == maxWait reports WINDOW_ELAPSED (not MAX_WAIT_ELAPSED).
        NotificationRoute equalRoute = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(2), Duration.ofSeconds(2), 5))
                .enableBus(NotificationBusType.CHAT)
                .build();
        assertTrue(buffer.submit(new StubSubject(OrderNotificationTopic.OUTBID, "k-eq", "a"), equalRoute, STUB_RENDERER).isEmpty());
        clock.advance(Duration.ofSeconds(2));
        List<NotificationBatchBuffer.ReadyNotification> eqFlushed = buffer.drainExpired();
        assertEquals(1, eqFlushed.size());
        assertEquals(NotificationBatchBuffer.FlushReason.WINDOW_ELAPSED, eqFlushed.getFirst().reason());

        // Continuous arrivals hit MAX_WAIT_ELAPSED.
        NotificationRoute route = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(2), Duration.ofSeconds(5), 10))
                .enableBus(NotificationBusType.CHAT)
                .build();

        assertTrue(buffer.submit(new StubSubject(OrderNotificationTopic.OUTBID, "k", "a"), route, STUB_RENDERER).isEmpty());
        clock.advance(Duration.ofMillis(1500));
        assertTrue(buffer.drainExpired().isEmpty());

        assertTrue(buffer.submit(new StubSubject(OrderNotificationTopic.OUTBID, "k", "b"), route, STUB_RENDERER).isEmpty());
        clock.advance(Duration.ofMillis(1500));
        assertTrue(buffer.drainExpired().isEmpty(), "debounce window should reset on second arrival");

        clock.advance(Duration.ofMillis(2100));
        List<NotificationBatchBuffer.ReadyNotification> flushed = buffer.drainExpired();
        assertEquals(1, flushed.size());
        assertEquals(2, flushed.getFirst().artifact().batchSize());
        assertEquals(NotificationBatchBuffer.FlushReason.MAX_WAIT_ELAPSED, flushed.getFirst().reason());
    }

    @Test
    void maxBatchSizeFlushAllAndClearBehaveCleanly() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-13T10:00:00Z"));
        NotificationBatchBuffer buffer = new NotificationBatchBuffer(clock);
        NotificationRoute route = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(5), Duration.ofSeconds(10), 2))
                .enableBus(NotificationBusType.CHAT)
                .build();

        assertTrue(buffer.submit(new StubSubject(OrderNotificationTopic.OUTBID, "k", "a"), route, STUB_RENDERER).isEmpty());
        Optional<NotificationBatchBuffer.ReadyNotification> second =
                buffer.submit(new StubSubject(OrderNotificationTopic.OUTBID, "k", "b"), route, STUB_RENDERER);

        assertTrue(second.isPresent());
        assertEquals(2, second.get().artifact().batchSize());
        assertEquals(NotificationBatchBuffer.FlushReason.MAX_BATCH_SIZE, second.get().reason());
        assertEquals(0, buffer.pendingWindowCount());

        // flushAll forces pending windows out; clear drops without rendering.
        buffer.submit(new StubSubject(OrderNotificationTopic.OUTBID, "k2", "c"), route, STUB_RENDERER);
        List<NotificationBatchBuffer.ReadyNotification> forced = buffer.flushAll();
        assertEquals(1, forced.size());
        assertEquals(NotificationBatchBuffer.FlushReason.FORCED, forced.getFirst().reason());

        buffer.submit(new StubSubject(OrderNotificationTopic.OUTBID, "k3", "d"), route, STUB_RENDERER);
        assertEquals(1, buffer.pendingWindowCount());
        buffer.clear();
        assertEquals(0, buffer.pendingWindowCount());
    }

    @Test
    void dispatcherEvaluatesConditionsAndIsolatesBusFailures() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-13T10:00:00Z"));
        NotificationDispatcher dispatcher = new NotificationDispatcher(clock);
        List<String> delivered = new ArrayList<>();
        AtomicBoolean windowUnfocused = new AtomicBoolean(false);

        dispatcher.register(new NotificationBus<BusPayload.Chat>() {
            @Override public @NotNull BusPayload.Key<BusPayload.Chat> payloadKey() { return BusPayload.Key.CHAT; }
            @Override public void deliver(@NotNull NotificationSubject subject, @NotNull BusPayload.Chat payload) {
                throw new IllegalStateException("boom");
            }
        });
        dispatcher.register(new NotificationBus<BusPayload.Os>() {
            @Override public @NotNull BusPayload.Key<BusPayload.Os> payloadKey() { return BusPayload.Key.OS; }
            @Override public void deliver(@NotNull NotificationSubject subject, @NotNull BusPayload.Os payload) {
                delivered.add("os:" + payload.title());
            }
        });
        dispatcher.register(new NotificationBus<BusPayload.Command>() {
            @Override public @NotNull BusPayload.Key<BusPayload.Command> payloadKey() { return BusPayload.Key.COMMAND; }
            @Override public void deliver(@NotNull NotificationSubject subject, @NotNull BusPayload.Command payload) {
                delivered.add("cmd:" + payload.normalizedCommand());
            }
        });

        NotificationRoute route = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .enableBus(NotificationBusType.CHAT)
                .enableBus(NotificationBusType.OS)
                .enableBus(NotificationBusType.COMMAND)
                .busCondition(BusPayload.Key.OS, NotificationCondition.of("WindowUnfocused", windowUnfocused::get))
                .build();

        StubSubject subject = new StubSubject(OrderNotificationTopic.OUTBID, "k", "outbid-1");
        NotificationArtifact artifact = STUB_RENDERER.render(List.of(subject), route);

        NotificationDispatcher.Trace trace = dispatcher.dispatch(artifact, route, NotificationBatchBuffer.FlushReason.IMMEDIATE);
        var error = playerChat.assertError(PlayerChatFixture.ErrorKind.ERROR, "notification-bus-deliver:chat");
        assertTrue(error.message().contains("chat"));
        assertInstanceOf(IllegalStateException.class, error.cause());
        assertNotNull(error.report());

        assertEquals(List.of("cmd:managebazaarorders"), delivered);
        assertEquals(1, dispatcher.totalDelivered());
        assertEquals(1, dispatcher.totalSkipped());
        assertEquals(1, dispatcher.totalFailed());
        assertTrue(trace.outcomes().stream().anyMatch(outcome ->
                outcome.busType() == NotificationBusType.OS
                        && outcome.status() == NotificationDispatcher.Trace.OutcomeStatus.SKIPPED_CONDITION
                        && outcome.detail() != null
                        && outcome.detail().contains("WindowUnfocused")));
    }

    @Test
    void routeBusConditionComposesInsteadOfOverwriting() {
        NotificationCondition<BusPayload.Os> c1 = NotificationCondition.of("C1", () -> true);
        NotificationCondition<BusPayload.Os> c2 = NotificationCondition.of("C2", () -> false);

        NotificationRoute route = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .enableBus(NotificationBusType.OS)
                .busCondition(BusPayload.Key.OS, c1)
                .busCondition(BusPayload.Key.OS, c2)
                .build();

        assertEquals("(C1 && C2)", route.busConditionFor(BusPayload.Key.OS).describe());
    }

    @Test
    void payloadContractCanonicalizesAndSkipsUndeliverable() {
        assertEquals("bz", new BusPayload.Command("  ///bz  ").normalizedCommand());
        assertEquals("bz", new BusPayload.Command("/ / bz").normalizedCommand());
        assertEquals("bz Hard Stone", new BusPayload.Command("/bz §fHard Stone\n").normalizedCommand());
        assertFalse(new BusPayload.Command("   /  ").isDeliverable());
        assertFalse(new BusPayload.Os("   ", "\t", BusPayload.Os.Urgency.LOW).isDeliverable());
        assertEquals("Alert", new BusPayload.Os("  Alert ", " body ", BusPayload.Os.Urgency.NORMAL).title());

        MutableClock clock = new MutableClock(Instant.parse("2026-12-13T10:00:00Z"));
        NotificationDispatcher dispatcher = new NotificationDispatcher(clock);
        List<String> delivered = new ArrayList<>();
        dispatcher.register(new NotificationBus<BusPayload.Chat>() {
            @Override public @NotNull BusPayload.Key<BusPayload.Chat> payloadKey() { return BusPayload.Key.CHAT; }
            @Override public void deliver(@NotNull NotificationSubject subject, @NotNull BusPayload.Chat payload) {
                delivered.add(payload.message().getString());
            }
        });

        StubSubject subject = new StubSubject(OrderNotificationTopic.OUTBID, "k1", "blank");
        NotificationRoute route = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .enableBus(NotificationBusType.CHAT)
                .build();
        NotificationArtifact artifact = NotificationArtifact.builder(subject, 1)
                .put(BusPayload.Key.CHAT, new BusPayload.Chat(Component.literal("   ")))
                .build();

        NotificationDispatcher.Trace trace = dispatcher.dispatch(artifact, route, NotificationBatchBuffer.FlushReason.IMMEDIATE);

        assertTrue(delivered.isEmpty());
        assertEquals(1, dispatcher.totalSkipped());
        assertEquals("PayloadNotDeliverable", trace.outcomes().getFirst().detail());
    }

    @Test
    void routeConditionGatesBothAdmissionAndDispatch() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-13T10:00:00Z"));
        NotificationBatchBuffer buffer = new NotificationBatchBuffer(clock);
        NotificationDispatcher dispatcher = new NotificationDispatcher(clock);
        List<String> delivered = new ArrayList<>();
        dispatcher.register(new NotificationBus<BusPayload.Chat>() {
            @Override public @NotNull BusPayload.Key<BusPayload.Chat> payloadKey() { return BusPayload.Key.CHAT; }
            @Override public void deliver(@NotNull NotificationSubject subject, @NotNull BusPayload.Chat payload) {
                delivered.add(payload.message().getString());
            }
        });

        AtomicBoolean allowed = new AtomicBoolean(false);
        NotificationRoute route = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(2), Duration.ofSeconds(5), 5))
                .enableBus(NotificationBusType.CHAT)
                .routeCondition(NotificationCondition.of("OrdersClosed", allowed::get))
                .build();

        // Blocked at admission: never opens a batch window.
        assertTrue(buffer.submit(new StubSubject(OrderNotificationTopic.OUTBID, "k", "a"), route, STUB_RENDERER).isEmpty());
        assertEquals(0, buffer.pendingWindowCount());
        assertEquals(1, buffer.totalAdmissionSkipped());

        // Admitted while open, then blocked before dispatch.
        allowed.set(true);
        assertTrue(buffer.submit(new StubSubject(OrderNotificationTopic.OUTBID, "k", "b"), route, STUB_RENDERER).isEmpty());
        assertEquals(1, buffer.pendingWindowCount());

        allowed.set(false);
        clock.advance(Duration.ofSeconds(3));
        List<NotificationBatchBuffer.ReadyNotification> flushed = buffer.drainExpired();
        assertEquals(1, flushed.size());

        NotificationDispatcher.Trace trace = dispatcher.dispatch(flushed.getFirst());
        assertTrue(delivered.isEmpty());
        assertEquals(NotificationDispatcher.Trace.OutcomeStatus.SKIPPED_CONDITION, trace.outcomes().getFirst().status());
        assertEquals("OrdersClosed", trace.outcomes().getFirst().detail());
        assertEquals("skipped_condition(OrdersClosed)", trace.outcomes().getFirst().describe());
        assertTrue(trace.describe().contains("chat=skipped_condition(OrdersClosed)"));
    }

    @Test
    void orderTopicsDefaultToAlwaysCondition() {
        for (OrderNotificationTopic topic : OrderNotificationTopic.values()) {
            assertEquals("Always", topic.condition().describe());
        }

        NotificationRoute filledRoute = NotificationRoute.builder(OrderNotificationTopic.FILLED)
                .enableBus(NotificationBusType.CHAT)
                .build();
        assertEquals("Always", filledRoute.routeCondition().describe());
    }

    @Test
    void artifactEnforcesBatchSizeAndKeyConsistency() {
        StubSubject subject = new StubSubject(OrderNotificationTopic.OUTBID, "k1", "outbid");
        assertThrows(IllegalArgumentException.class,
                () -> NotificationArtifact.builder(subject, 0).build());

        NotificationArtifact artifact = NotificationArtifact.builder(subject, 2)
                .put(BusPayload.Key.CHAT, new BusPayload.Chat(Component.literal("hello")))
                .build();
        assertTrue(artifact.isBatched());
        assertFalse(artifact.isEmpty());
        assertEquals(Set.of(BusPayload.Key.CHAT), artifact.presentKeys());
        assertTrue(artifact.payload(BusPayload.Key.OS).isEmpty());
    }

    @Test
    void dispatcherHandlesDuplicateRegistrationMissingBusMissingPayloadAndTraceEviction() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-13T10:00:00Z"));
        NotificationDispatcher dispatcher = new NotificationDispatcher(clock);
        List<String> delivered = new ArrayList<>();

        NotificationBus<BusPayload.Chat> first = new NotificationBus<>() {
            @Override public @NotNull BusPayload.Key<BusPayload.Chat> payloadKey() { return BusPayload.Key.CHAT; }
            @Override public void deliver(@NotNull NotificationSubject subject, @NotNull BusPayload.Chat payload) {
                delivered.add("first:" + payload.message().getString());
            }
        };
        NotificationBus<BusPayload.Chat> duplicate = new NotificationBus<>() {
            @Override public @NotNull BusPayload.Key<BusPayload.Chat> payloadKey() { return BusPayload.Key.CHAT; }
            @Override public void deliver(@NotNull NotificationSubject subject, @NotNull BusPayload.Chat payload) {
                delivered.add("dup:" + payload.message().getString());
            }
        };

        NotificationBus<BusPayload.Toast> toastBus = new NotificationBus<>() {
            @Override public @NotNull BusPayload.Key<BusPayload.Toast> payloadKey() { return BusPayload.Key.TOAST; }
            @Override public void deliver(@NotNull NotificationSubject subject, @NotNull BusPayload.Toast payload) {
                delivered.add("toast");
            }
        };

        dispatcher.register(first);
        dispatcher.register(duplicate);
        dispatcher.register(toastBus);

        var duplicateError = playerChat.assertError(
                PlayerChatFixture.ErrorKind.SILENT, "notification-bus-duplicate:chat");
        assertTrue(duplicateError.message().contains("Duplicate NotificationBus"));
        assertNull(duplicateError.cause());
        assertNotNull(duplicateError.report());

        StubSubject subject = new StubSubject(OrderNotificationTopic.OUTBID, "k1", "outbid");
        NotificationRoute route = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .enableBus(NotificationBusType.CHAT)
                .enableBus(NotificationBusType.OS)
                .enableBus(NotificationBusType.TOAST)
                .build();
        NotificationArtifact artifact = NotificationArtifact.builder(subject, 1)
                .put(new BusPayload.Chat(Component.literal("ok")))
                .build();

        NotificationDispatcher.Trace trace = dispatcher.dispatch(artifact, route, NotificationBatchBuffer.FlushReason.IMMEDIATE);
        assertEquals(List.of("first:ok"), delivered);
        assertTrue(trace.outcomes().stream().anyMatch(outcome ->
                outcome.busType() == NotificationBusType.TOAST
                        && outcome.status() == NotificationDispatcher.Trace.OutcomeStatus.SKIPPED_NO_PAYLOAD));
        assertTrue(trace.outcomes().stream().anyMatch(outcome ->
                outcome.busType() == NotificationBusType.OS
                        && outcome.status() == NotificationDispatcher.Trace.OutcomeStatus.SKIPPED_NO_BUS));

        for (int index = 0; index < NotificationDispatcher.TRACE_HISTORY_CAPACITY + 5; index++) {
            dispatcher.dispatch(artifact, route, NotificationBatchBuffer.FlushReason.IMMEDIATE);
        }
        assertEquals(NotificationDispatcher.TRACE_HISTORY_CAPACITY, dispatcher.recentTraces().size());
    }

    @Test
    void batchBufferIsolatesRendererFailureOnFlushAndReportsActiveWindows() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-13T10:00:00Z"));
        NotificationBatchBuffer buffer = new NotificationBatchBuffer(clock);
        NotificationRoute route = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(2), Duration.ofSeconds(5), 5))
                .enableBus(NotificationBusType.CHAT)
                .build();

        NotificationBatchBuffer.Renderer<StubSubject> failingRenderer = (subjects, targetRoute) -> {
            throw new IllegalStateException("render boom");
        };

        assertTrue(buffer.submit(new StubSubject(OrderNotificationTopic.OUTBID, "bad", "a"), route, failingRenderer).isEmpty());
        assertTrue(buffer.submit(new StubSubject(OrderNotificationTopic.OUTBID, "good", "b"), route, STUB_RENDERER).isEmpty());
        assertEquals(2, buffer.activeWindows().size());

        List<NotificationBatchBuffer.ReadyNotification> flushed = buffer.flushAll();

        var renderError = playerChat.assertError(
                PlayerChatFixture.ErrorKind.ERROR, "notification-render:order.outbid");
        assertTrue(renderError.message().contains("order.outbid"));
        assertInstanceOf(IllegalStateException.class, renderError.cause());
        assertNotNull(renderError.report());

        assertEquals(1, flushed.size());
        assertEquals("good", flushed.getFirst().artifact().subject().batchKey());
        assertTrue(buffer.activeWindows().isEmpty());
    }

    @Test
    void toastHolderCueProgressAndCoalescingBehaveCleanly() {
        ToastProgress countdown = ToastProgress.countdown(0xFF5555);
        assertEquals(0xFFFF5555, countdown.barColor());
        assertEquals(1.0f, countdown.sample(0L, 5000.0), 1e-4f);
        assertEquals(0.5f, countdown.sample(2500L, 5000.0), 1e-4f);
        assertEquals(0.0f, countdown.sample(6000L, 5000.0), 1e-4f);

        ToastProgress elapsed = ToastProgress.elapsed(0x55FF55);
        assertEquals(0.25f, elapsed.sample(1000L, 4000.0), 1e-4f);

        ToastProgress determinate = ToastProgress.determinate(1.5f, 0xFFFFAA00);
        assertEquals(1.0f, determinate.sample(0L, 1000.0), 1e-4f);
        assertEquals("100%", determinate.describe());

        assertEquals(0xFFFF5555, ToastTheme.argbOf(ChatFormatting.RED, 0));

        ToastCue first = ToastCue.builder(Component.literal("Outbid"))
                .body(Component.literal("Rough Amber Gemstone"))
                .duration(Duration.ofSeconds(4))
                .progress(countdown)
                .coalesce("tok-1", (prev, next) -> ToastCue.builder(Component.literal("Merged")).token("tok-1").build())
                .build();
        ToastCue second = ToastCue.builder(Component.literal("Outbid 2")).token("tok-1").build();
        ToastHolder merged = first.merge(second).orElseThrow();
        assertEquals("Merged", merged.getTitle().getString());

        BusPayload.Toast payload = new BusPayload.Toast(first);
        assertTrue(payload.isDeliverable());
        assertEquals("toast(\"Outbid\", 4000ms)", payload.describe());
        assertFalse(new BusPayload.Toast(ToastCue.of(Component.literal("   "), null)).isDeliverable());
    }

    @Test
    void soundDeliverySuppressesVanillaToastSoundWhileSkippedSoundKeepsIt() {
        MutableClock clock = new MutableClock(Instant.parse("2026-04-01T12:00:00Z"));
        NotificationDispatcher dispatcher = new NotificationDispatcher(clock);
        List<ToastHolder> deliveredToasts = new ArrayList<>();
        AtomicBoolean soundAllowed = new AtomicBoolean(true);

        dispatcher.register(new NotificationBus<BusPayload.Toast>() {
            @Override
            public @NotNull BusPayload.Key<BusPayload.Toast> payloadKey() {
                return BusPayload.Key.TOAST;
            }

            @Override
            public void deliver(@NotNull NotificationSubject subject, @NotNull BusPayload.Toast payload) {
                deliveredToasts.add(payload.toast());
            }
        });
        dispatcher.register(new NotificationBus<BusPayload.Sound>() {
            @Override
            public @NotNull BusPayload.Key<BusPayload.Sound> payloadKey() {
                return BusPayload.Key.SOUND;
            }

            @Override
            public @NotNull NotificationCondition<BusPayload.Sound> condition() {
                return NotificationCondition.of("SoundAllowed", (subject, payload) -> soundAllowed.get());
            }

            @Override
            public void deliver(@NotNull NotificationSubject subject, @NotNull BusPayload.Sound payload) {}
        });

        StubSubject subject = new StubSubject(OrderNotificationTopic.OUTBID, "k1", "outbid", true);
        NotificationRoute route = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .enableBus(NotificationBusType.TOAST)
                .enableBus(NotificationBusType.SOUND)
                .build();
        NotificationArtifact artifact = NotificationArtifact.builder(subject, 1)
                .put(new BusPayload.Toast(ToastCue.of(Component.literal("Outbid"), null)))
                .put(new BusPayload.Sound(SoundCue.ui(Identifier.withDefaultNamespace("ui.button.click"), 1.0f, 1.0f)))
                .build();

        NotificationDispatcher.Trace withSound = dispatcher.dispatch(artifact, route, NotificationBatchBuffer.FlushReason.IMMEDIATE);
        assertEquals(NotificationBusType.TOAST, withSound.outcomes().get(0).busType());
        assertEquals(NotificationBusType.SOUND, withSound.outcomes().get(1).busType());
        assertEquals(NotificationDispatcher.Trace.OutcomeStatus.DELIVERED, withSound.outcomes().get(1).status());
        assertFalse(deliveredToasts.getLast().playVanillaSound());

        soundAllowed.set(false);
        NotificationDispatcher.Trace withoutSound = dispatcher.dispatch(artifact, route, NotificationBatchBuffer.FlushReason.IMMEDIATE);
        assertEquals(NotificationDispatcher.Trace.OutcomeStatus.SKIPPED_CONDITION, withoutSound.outcomes().get(1).status());
        assertTrue(deliveredToasts.getLast().playVanillaSound());
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private static final class MutableClock extends Clock {
        private @NotNull Instant current;

        MutableClock(@NotNull Instant start) {
            this.current = start;
        }

        void advance(@NotNull Duration delta) {
            current = current.plus(delta);
        }

        @Override
        public @NotNull ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public @NotNull Clock withZone(@NotNull ZoneId zone) {
            return this;
        }

        @Override
        public @NotNull Instant instant() {
            return current;
        }
    }

    private record StubSubject(
            @NotNull OrderNotificationTopic topic,
            @NotNull Object batchKey,
            @NotNull String label,
            boolean current
    ) implements NotificationSubject {
        StubSubject(@NotNull OrderNotificationTopic topic, @NotNull Object batchKey, @NotNull String label) {
            this(topic, batchKey, label, true);
        }

        @Override
        public @NotNull ProfileKey getProfileKey() {
            return TEST_PROFILE;
        }

        @Override
        public boolean isCurrentProfile() {
            return current;
        }

        @Override
        public @NotNull String describe() {
            return label;
        }
    }
}
