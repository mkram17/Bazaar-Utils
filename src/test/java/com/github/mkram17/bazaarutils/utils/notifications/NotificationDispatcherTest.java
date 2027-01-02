package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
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
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("NotificationDispatcher routing and isolation")
class NotificationDispatcherTest {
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

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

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

    @Test
    @DisplayName("re-evaluates routeCondition on deferred dispatch after window flush")
    void routeConditionGatesDeferredDispatch() {
        MutableClock clock = MutableClock.utc(START_ISO);
        NotificationBatchBuffer buffer = new NotificationBatchBuffer(clock);
        NotificationDispatcher dispatcher = new NotificationDispatcher(clock);
        var chatBus = RecordingNotificationBus.of(BusPayload.Key.CHAT);
        dispatcher.register(chatBus);

        AtomicBoolean allowed = new AtomicBoolean(true);
        NotificationRoute route = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(2), Duration.ofSeconds(5), 5))
                .enableBus(NotificationBusType.CHAT)
                .routeCondition(NotificationCondition.of("OrdersClosed", allowed::get))
                .build();

        buffer.submit(subject(OrderNotificationTopic.OUTBID, "k", "b"), route, STUB_RENDERER);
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

    static Stream<SoundSuppressionCase> soundSuppressionCases() {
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

    private static NotificationSubject subject(OrderNotificationTopic topic, String batchKey, String label) {
        return NotificationFixtures.subject(topic)
                .batchKey(batchKey)
                .profile(TEST_PROFILE)
                .label(label)
                .build();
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
