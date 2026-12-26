package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.core.module.BazaarUtilsWorkerExecutor;
import com.github.mkram17.bazaarutils.features.notification.order.OrderNotificationTopic;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.notifications.NotificationFixtures;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.util.tinyfd.TinyFileDialogs;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.stubbing.Answer;

import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@Tag("headless-runtime")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("NotificationBus.OsBus native delivery")
class OsBusIntegrationTest {
    private static final NotificationSubject SUBJECT = NotificationFixtures.subject(OrderNotificationTopic.OUTBID)
            .batchKey("os-bus")
            .label("os-bus-subject")
            .build();

    @Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @Order(2)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @ParameterizedTest(name = "{0}")
    @MethodSource("sanitizationCases")
    @DisplayName("sanitizes quotes, backticks, and title newlines and maps urgency to TinyFileDialogs icon type")
    void sanitizesAndMapsUrgency(SanitizationCase testCase) throws Exception {
        NotificationBus.OsBus bus = newSynchronousOsBus();
        AtomicReference<String[]> capturedArgs = new AtomicReference<>();

        withTinyFdMock(invocation -> {
            capturedArgs.set(new String[]{
                    invocation.getArgument(0, String.class),
                    invocation.getArgument(1, String.class),
                    invocation.getArgument(2, String.class)
            });
            return 0;
        }, () -> bus.deliver(SUBJECT, new BusPayload.Os(testCase.rawTitle(), testCase.rawBody(), testCase.urgency())));

        assertArrayEquals(
                new String[]{testCase.expectedTitle(), testCase.expectedBody(), testCase.expectedIcon()},
                capturedArgs.get()
        );
    }

    @Test
    @DisplayName("catches native TinyFileDialogs errors without propagating off the executor")
    void catchesNativeErrorsSafely() throws Exception {
        NotificationBus.OsBus bus = newSynchronousOsBus();
        AtomicBoolean invoked = new AtomicBoolean();

        withTinyFdMock(invocation -> {
            invoked.set(true);
            throw new UnsatisfiedLinkError("headless");
        }, () -> assertDoesNotThrow(() -> bus.deliver(SUBJECT, new BusPayload.Os("Title", "Body", BusPayload.Os.Urgency.LOW))));
        assertTrue(invoked.get(), "Expected OsBus task to run on executor");
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    Stream<SanitizationCase> sanitizationCases() {
        return Stream.of(
                new SanitizationCase(
                        "LOW strips quotes and backticks -> info",
                        BusPayload.Os.Urgency.LOW,
                        "Bazaar \"Utils\" `Alert`",
                        "\"Quoted\" `Order`",
                        "info",
                        "Bazaar Utils Alert",
                        "Quoted Order"
                ),
                new SanitizationCase(
                        "NORMAL flattens title newlines but keeps body newlines -> info",
                        BusPayload.Os.Urgency.NORMAL,
                        "Bazaar \"Utils\"\n`Alert`",
                        "Line 1\n\"Quoted\" `Order`",
                        "info",
                        "Bazaar Utils Alert",
                        "Line 1\nQuoted Order"
                ),
                new SanitizationCase(
                        "CRITICAL flattens CRLF title -> warning",
                        BusPayload.Os.Urgency.CRITICAL,
                        "Critical\r\nTitle",
                        "Body",
                        "warning",
                        "Critical  Title",
                        "Body"
                )
        );
    }

    private static NotificationBus.OsBus newSynchronousOsBus() {
        try (MockedStatic<BazaarUtilsWorkerExecutor> worker = Mockito.mockStatic(BazaarUtilsWorkerExecutor.class)) {
            worker.when(BazaarUtilsWorkerExecutor::newSequentialIo).thenReturn((Executor) Runnable::run);
            return new NotificationBus.OsBus();
        }
    }

    private static void withTinyFdMock(Answer<Integer> answer, ThrowingRunnable action) throws Exception {
        try (MockedStatic<TinyFileDialogs> tinyfd = Mockito.mockStatic(TinyFileDialogs.class)) {
            tinyfd.when(() -> TinyFileDialogs.tinyfd_notifyPopup(
                    Mockito.anyString(), Mockito.anyString(), Mockito.anyString()))
                    .thenAnswer(answer);
            action.run();
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    record SanitizationCase(
            String label,
            BusPayload.Os.Urgency urgency,
            String rawTitle,
            String rawBody,
            String expectedIcon,
            String expectedTitle,
            String expectedBody
    ) {
        @Override
        public String toString() {
            return label;
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }
}
