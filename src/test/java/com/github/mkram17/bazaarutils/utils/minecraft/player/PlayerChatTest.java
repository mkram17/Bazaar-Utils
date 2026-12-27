package com.github.mkram17.bazaarutils.utils.minecraft.player;

import com.github.mkram17.bazaarutils.data.stored.ErrorReportStorage;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.utils.debug.CapturedDump;
import com.github.mkram17.bazaarutils.utils.logging.DefaultBazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.TickScheduler;
import com.google.common.base.Ticker;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.quality.Strictness;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("PlayerChat")
@ExtendWith(MockitoExtension.class)
class PlayerChatTest {
    private static final String SOURCE_KEY = "BazaarDataManager";

    @Order(1)
    @RegisterExtension
    final FabricRuntimeFixture fabricRuntime = FabricRuntimeFixture.extension();

    private final ArrayDeque<Runnable> clientTasks = new ArrayDeque<>();
    private final ArrayDeque<Runnable> retryTasks = new ArrayDeque<>();

    @Mock
    private Minecraft client;

    @Mock
    private LocalPlayer player;

    @Mock
    private DefaultBazaarUtilsLogger logger;

    @Captor
    private ArgumentCaptor<Component> componentCaptor;

    @Captor
    private ArgumentCaptor<String> messageCaptor;

    private AtomicLong nanos;
    private PlayerChat.Dispatcher chat;

    private MockedStatic<Minecraft> minecraft;
    private MockedStatic<TickScheduler> tickScheduler;
    private MockedStatic<ErrorReportStorage> errorReports;

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void setUp() {
        nanos = new AtomicLong(1_000_000_000L);
        chat = new PlayerChat.Dispatcher(new Ticker() {
            @Override
            public long read() {
                return nanos.get();
            }
        });
        resetNotificationsToggle();

        lenient().doAnswer(invocation -> {
            clientTasks.add(invocation.getArgument(0));
            return null;
        }).when(client).execute(any(Runnable.class));

        try {
            minecraft = mockStatic(Minecraft.class, Mockito.withSettings().strictness(Strictness.LENIENT));
            minecraft.when(Minecraft::getInstance).thenReturn(client);

            tickScheduler = mockStatic(TickScheduler.class, Mockito.withSettings().strictness(Strictness.LENIENT));
            tickScheduler.when(() -> TickScheduler.schedule(anyInt(), any(Runnable.class)))
                    .thenAnswer(invocation -> {
                        retryTasks.add(invocation.getArgument(1));
                        return null;
                    });

            errorReports = mockStatic(ErrorReportStorage.class, Mockito.withSettings().strictness(Strictness.LENIENT));
            errorReports.when(() -> ErrorReportStorage.store(anyString(), anyString(), anyString()))
                    .thenAnswer(invocation -> new CapturedDump(
                            "report-1",
                            CapturedDump.Kind.ERROR,
                            invocation.getArgument(0),
                            invocation.getArgument(1),
                            1_000L,
                            64,
                            fabricRuntime.tempConfigDir().resolve("report-1.md")));
        } catch (Throwable failure) {
            closeStatics();
            throw failure;
        }
    }

    @AfterEach
    void tearDown() {
        try {
            if (client != null && player != null) {
                client.player = player;
                runClientTasks();
                while (!retryTasks.isEmpty()) {
                    retryTasks.removeFirst().run();
                    runClientTasks();
                }
            }
        } finally {
            resetNotificationsToggle();
            closeStatics();
        }
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Pending error delivery")
    class PendingErrorDelivery {
        @Test
        @DisplayName("delivers only the latest message when repeated errors share a source key")
        void repeatedErrorsDeliverOnlyLatestMessage() {
            Component latest = null;
            for (int attempt = 1; attempt <= 20; attempt++) {
                latest = Component.literal("Fetch failure (failures=" + attempt + ")").withStyle(ChatFormatting.RED);
                chat.sendErrorMessage(SOURCE_KEY, latest);
            }
            runClientTasks();
            assertEquals(1, retryTasks.size());
            verifyNoInteractions(player);

            client.player = player;
            retryTasks.removeFirst().run();
            verify(player).sendSystemMessage(latest);
            verifyNoMoreInteractions(player);
            assertTrue(retryTasks.isEmpty());
        }

        @Test
        @DisplayName("retains separate pending messages per source key")
        void separateSourcesKeepOwnPendingMessages() {
            var marketError = Component.literal("Market data unavailable");
            var configError = Component.literal("Config could not be saved");
            chat.sendErrorMessage("BazaarDataManager", marketError);
            chat.sendErrorMessage("ConfigUtil", configError);
            runClientTasks();
            assertEquals(1, retryTasks.size());

            client.player = player;
            retryTasks.removeFirst().run();

            InOrder inOrder = Mockito.inOrder(player);
            inOrder.verify(player).sendSystemMessage(marketError);
            inOrder.verify(player).sendSystemMessage(configError);
            verifyNoMoreInteractions(player);
        }

        @Test
        @DisplayName("keeps only one scheduled retry while waiting for a player")
        void waitingForPlayerKeepsSingleScheduledRetry() {
            var message = Component.literal("Fetch failure");
            chat.sendErrorMessage(SOURCE_KEY, message);
            runClientTasks();
            for (int retry = 0; retry < 3; retry++) {
                retryTasks.removeFirst().run();
                chat.sendErrorMessage(SOURCE_KEY, message);
                runClientTasks();
                assertEquals(1, retryTasks.size());
            }
            verifyNoInteractions(player);
            tickScheduler.verify(() -> TickScheduler.schedule(eq(100), any(Runnable.class)), times(4));

            client.player = player;
            retryTasks.removeFirst().run();
            verify(player).sendSystemMessage(message);
            verifyNoMoreInteractions(player);
        }

        @Test
        @DisplayName("does not suppress new errors during a later disconnect")
        void deliveredErrorsDoNotSuppressLaterDisconnect() {
            var first = Component.literal("First failure");
            chat.sendErrorMessage(SOURCE_KEY, first);
            runClientTasks();
            client.player = player;
            retryTasks.removeFirst().run();

            client.player = null;
            var second = Component.literal("Later failure");
            chat.sendErrorMessage(SOURCE_KEY, second);
            runClientTasks();
            assertEquals(1, retryTasks.size());
            client.player = player;
            retryTasks.removeFirst().run();

            InOrder inOrder = Mockito.inOrder(player);
            inOrder.verify(player).sendSystemMessage(first);
            inOrder.verify(player).sendSystemMessage(second);
            verifyNoMoreInteractions(player);
        }

        @Test
        @DisplayName("replaces older pending message when a newer error arrives after joining")
        void errorDeliveredAfterJoiningReplacesOlderPending() {
            chat.sendErrorMessage(SOURCE_KEY, Component.literal("Old failure"));
            runClientTasks();
            client.player = player;
            var latest = Component.literal("Latest failure");
            chat.sendErrorMessage(SOURCE_KEY, latest);
            runClientTasks();
            retryTasks.removeFirst().run();

            verify(player).sendSystemMessage(latest);
            verifyNoMoreInteractions(player);
            assertTrue(retryTasks.isEmpty());
        }

        @Test
        @DisplayName("delivers each error directly on the client thread when player is available")
        void availablePlayerReceivesEachErrorOnClientThread() {
            client.player = player;
            var first = Component.literal("First failure");
            var second = Component.literal("Second failure");
            chat.sendErrorMessage(SOURCE_KEY, first);
            chat.sendErrorMessage(SOURCE_KEY, second);
            verifyNoInteractions(player);

            runClientTasks();

            InOrder inOrder = Mockito.inOrder(player);
            inOrder.verify(player).sendSystemMessage(first);
            inOrder.verify(player).sendSystemMessage(second);
            verifyNoMoreInteractions(player);
            assertTrue(retryTasks.isEmpty());
        }

        @Test
        @DisplayName("queues at most 64 distinct pending sources and evicts the eldest")
        void queuesAtMostSixtyFourSourcesAndEvictsEldest() {
            for (int index = 1; index <= 65; index++) {
                chat.sendErrorMessage("source-" + index, Component.literal("err-" + index));
            }
            runClientTasks();
            assertEquals(1, retryTasks.size());

            client.player = player;
            retryTasks.removeFirst().run();

            verify(player, times(64)).sendSystemMessage(componentCaptor.capture());
            List<String> texts = componentCaptor.getAllValues().stream().map(Component::getString).toList();
            assertFalse(texts.contains("err-1"), "Eldest pending error should be evicted");
            assertEquals("err-2", texts.getFirst());
            assertEquals("err-65", texts.getLast());
        }

        @Test
        @DisplayName("stops retrying chat messages after six total attempts when player remains absent")
        void chatRetryStopsAfterSixTotalAttempts() {
            chat.info("Waiting for player");
            runClientTasks();

            while (!retryTasks.isEmpty()) {
                retryTasks.removeFirst().run();
                runClientTasks();
            }

            tickScheduler.verify(() -> TickScheduler.schedule(eq(100), any(Runnable.class)), times(5));
            verifyNoInteractions(player);
        }
    }

    @Nested
    @DisplayName("Error cooldown and suppression")
    class ErrorCooldownAndSuppression {
        private final Throwable cause = new IllegalStateException("Connection reset");

        @BeforeEach
        void attachClientThreadPlayer() {
            when(client.isSameThread()).thenReturn(true);
            client.player = player;
        }

        @Test
        @DisplayName("decouples bounded distinct disk captures from the 10s chat banner cooldown")
        void logsAllErrorsWithinCooldownAndNotifiesOncePerInterval() {
            AtomicInteger dumpSeq = new AtomicInteger();
            errorReports.when(() -> ErrorReportStorage.store(anyString(), anyString(), anyString()))
                    .thenAnswer(invocation -> new CapturedDump(
                            "dump-" + dumpSeq.incrementAndGet(),
                            CapturedDump.Kind.ERROR,
                            invocation.getArgument(0),
                            invocation.getArgument(1),
                            0L,
                            0,
                            Path.of("dump.md")));

            var messages = IntStream.rangeClosed(1, 20)
                    .mapToObj(attempt -> "Fetch failure (failures=" + attempt + ")")
                    .toList();
            for (String msg : messages) {
                chat.error(logger, SOURCE_KEY, msg, cause);
            }

            InOrder firstWindowOrder = Mockito.inOrder(logger, player);
            firstWindowOrder.verify(logger).error(eq("Fetch failure (failures=1)"), eq(cause));
            firstWindowOrder.verify(player).sendSystemMessage(
                    argThat(component -> component.getString().contains("Fetch failure (failures=1)")));

            verify(logger, times(20)).error(messageCaptor.capture(), eq(cause));
            assertEquals(messages, messageCaptor.getAllValues());
            // Up to 4 distinct reports saved inside the 30s window while only 1 chat banner fires inside 10s.
            errorReports.verify(() -> ErrorReportStorage.store(eq(SOURCE_KEY), anyString(), anyString()), times(4));
            verify(player, times(1)).sendSystemMessage(any(Component.class));

            clearInvocations(logger, player);

            // Different source key has an independent banner cooldown and report window.
            chat.error(logger, "OtherSource", "Separate failure", cause);
            errorReports.verify(() -> ErrorReportStorage.store(eq("OtherSource"), eq("Separate failure"), anyString()), times(1));
            verify(player).sendSystemMessage(argThat(component -> component.getString().contains("Separate failure")));

            clearInvocations(logger, player);

            // Advance 10s -> banner cooldown expires, but 30s report window is still capped at 4 (reuses last dump id).
            nanos.addAndGet(Duration.ofSeconds(10).toNanos());
            chat.error(logger, SOURCE_KEY, "Still failing after 10s", cause);

            verify(logger).error("Still failing after 10s", cause);
            verify(player).sendSystemMessage(argThat(component ->
                    component.getString().contains("Still failing after 10s")
                            && component.getString().contains("[Copy report]")));
            errorReports.verify(() -> ErrorReportStorage.store(eq(SOURCE_KEY), anyString(), anyString()), times(4));

            clearInvocations(logger, player);

            // Advance another 20s (30s total) -> report window resets and captures again.
            nanos.addAndGet(Duration.ofSeconds(20).toNanos());
            chat.error(logger, SOURCE_KEY, "Recovered then failed", cause);

            InOrder postCooldownOrder = Mockito.inOrder(logger, player);
            postCooldownOrder.verify(logger).error("Recovered then failed", cause);
            postCooldownOrder.verify(player).sendSystemMessage(
                    argThat(component -> component.getString().contains("Recovered then failed")));
            errorReports.verify(() -> ErrorReportStorage.store(eq(SOURCE_KEY), anyString(), anyString()), times(5));
        }

        @Test
        @DisplayName("deduplicates identical error message and cause within the 30s report window")
        void deduplicatesIdenticalErrorsWithinReportWindow() {
            for (int i = 0; i < 20; i++) {
                chat.error(logger, SOURCE_KEY, "Repeated boom", cause);
            }

            verify(logger, times(20)).error("Repeated boom", cause);
            errorReports.verify(() -> ErrorReportStorage.store(eq(SOURCE_KEY), eq("Repeated boom"), anyString()), times(1));
            verify(player, times(1)).sendSystemMessage(any(Component.class));
        }

        @Test
        @DisplayName("errorSilent bursts capture up to 4 distinct reports without consuming banner cooldown")
        void errorSilentBurstDoesNotConsumeBannerCooldown() {
            for (int i = 1; i <= 6; i++) {
                chat.errorSilent(logger, SOURCE_KEY, "Silent failure " + i, cause);
            }

            verify(logger, times(6)).error(anyString(), eq(cause));
            errorReports.verify(() -> ErrorReportStorage.store(eq(SOURCE_KEY), anyString(), anyString()), times(4));
            verifyNoInteractions(player);

            // A subsequent visible error under the same key still gets its immediate chat banner.
            chat.error(logger, SOURCE_KEY, "Visible failure", cause);
            verify(player, times(1)).sendSystemMessage(argThat(c -> c.getString().contains("Visible failure")));
        }

        @Test
        @DisplayName("errorSilent logs and stores report without sending a chat banner")
        void errorSilentLogsAndStoresReportWithoutChat() {
            chat.errorSilent(logger, SOURCE_KEY, "Silent failure", cause);

            verify(logger).error("Silent failure", cause);
            errorReports.verify(() -> ErrorReportStorage.store(eq(SOURCE_KEY), eq("Silent failure"), anyString()), times(1));
            verifyNoInteractions(player);
        }

        @Test
        @DisplayName("errorThrottled suppresses inside interval and reports suppressed count after interval")
        void errorThrottledSuppressesAndReportsCountAfterInterval() {
            Duration interval = Duration.ofSeconds(30);

            chat.errorThrottled(logger, SOURCE_KEY, interval, "Throttle hit", cause);
            nanos.addAndGet(Duration.ofSeconds(10).toNanos());
            chat.errorThrottled(logger, SOURCE_KEY, interval, "Throttle hit", cause);
            nanos.addAndGet(Duration.ofSeconds(10).toNanos());
            chat.errorThrottled(logger, SOURCE_KEY, interval, "Throttle hit", cause);

            InOrder initialOrder = Mockito.inOrder(logger, player);
            initialOrder.verify(logger, times(1)).error("Throttle hit", cause);
            initialOrder.verify(player, times(1)).sendSystemMessage(
                    argThat(component -> component.getString().contains("Throttle hit")));
            errorReports.verify(() -> ErrorReportStorage.store(eq(SOURCE_KEY), anyString(), anyString()), times(1));

            clearInvocations(logger, player);

            nanos.addAndGet(Duration.ofSeconds(10).toNanos());
            chat.errorThrottled(logger, SOURCE_KEY, interval, "Throttle hit", cause);

            InOrder resumedOrder = Mockito.inOrder(logger, player);
            resumedOrder.verify(logger).error("Throttle hit (+2 suppressed)", cause);
            resumedOrder.verify(player, times(1)).sendSystemMessage(
                    argThat(component -> component.getString().contains("Throttle hit")));
            errorReports.verify(() -> ErrorReportStorage.store(eq(SOURCE_KEY), eq("Throttle hit"), anyString()), times(2));
        }

        @Test
        @DisplayName("DISABLE_ERRORS_NOTIFICATIONS suppresses chat while still logging and storing reports")
        void disableErrorsToggleSuppressesChatOnly() {
            PlayerChat.DISABLE_ERRORS_NOTIFICATIONS.toggle();
            assertTrue(PlayerChat.areErrorNotificationsDisabled());

            chat.error(logger, SOURCE_KEY, "First failure", cause);
            nanos.addAndGet(Duration.ofSeconds(10).toNanos());
            chat.error(logger, SOURCE_KEY, "Second failure", cause);

            InOrder inOrder = Mockito.inOrder(logger);
            inOrder.verify(logger).error("First failure", cause);
            inOrder.verify(logger).error("Second failure", cause);
            errorReports.verify(() -> ErrorReportStorage.store(eq(SOURCE_KEY), anyString(), anyString()), times(2));
            verifyNoInteractions(player);
        }

        @Test
        @DisplayName("failed chat dispatch still leaves the original error logged before failing")
        void failedChatDispatchLeavesOriginalErrorInLog() {
            doThrow(new IllegalStateException("Client unavailable"))
                    .when(player).sendSystemMessage(any(Component.class));

            assertThrows(IllegalStateException.class,
                    () -> chat.error(logger, SOURCE_KEY, "Fetch failure", cause));

            InOrder inOrder = Mockito.inOrder(logger, player);
            inOrder.verify(logger).error("Fetch failure", cause);
            inOrder.verify(player).sendSystemMessage(any(Component.class));
        }
    }

    @Nested
    @DisplayName("Warn and command throttling")
    class WarnAndCommandThrottling {
        @BeforeEach
        void attachPlayer() {
            client.player = player;
        }

        @Test
        @DisplayName("warnThrottled logs before chat, tracks suppressed count, and resets cleanly")
        void warnThrottledEmitsSuppressedCountAndResetClearsState() {
            Duration interval = Duration.ofSeconds(15);
            String key = "tax-warn";

            assertEquals(0L, chat.lastThrottledAtMs(key));

            chat.warnThrottled(logger, key, interval, "Check tax tier");
            runClientTasks();
            assertTrue(chat.lastThrottledAtMs(key) > 0L);

            nanos.addAndGet(Duration.ofSeconds(5).toNanos());
            chat.warnThrottled(logger, key, interval, "Check tax tier");
            nanos.addAndGet(Duration.ofSeconds(5).toNanos());
            chat.warnThrottled(logger, key, interval, "Check tax tier");
            runClientTasks();

            nanos.addAndGet(Duration.ofSeconds(5).toNanos());
            chat.warnThrottled(logger, key, interval, "Check tax tier");
            runClientTasks();

            InOrder inOrder = Mockito.inOrder(logger, player);
            inOrder.verify(logger).warn("Check tax tier");
            inOrder.verify(player).sendSystemMessage(argThat(component -> component.getString().contains("Check tax tier")));
            inOrder.verify(logger).warn("Check tax tier (+2 suppressed)");
            inOrder.verify(player).sendSystemMessage(argThat(component -> component.getString().contains("Check tax tier")));

            clearInvocations(logger, player);

            chat.resetThrottle(key);
            assertEquals(0L, chat.lastThrottledAtMs(key));

            chat.warnThrottled(logger, key, interval, "Check tax tier");
            runClientTasks();

            InOrder resetOrder = Mockito.inOrder(logger, player);
            resetOrder.verify(logger).warn("Check tax tier");
            resetOrder.verify(player).sendSystemMessage(argThat(component -> component.getString().contains("Check tax tier")));
        }

        @Test
        @DisplayName("commandThrottled normalizes leading slash and attaches RunCommand click events")
        void commandThrottledAttachesNormalizedRunCommandClickEvent() {
            Duration interval = Duration.ofSeconds(20);
            chat.commandThrottled("update-cmd", interval, Component.literal("Update now"), "bu updateresources");
            chat.commandThrottled("update-cmd", interval, Component.literal("Update now"), "bu updateresources");
            runClientTasks();

            nanos.addAndGet(Duration.ofSeconds(20).toNanos());
            chat.commandThrottled("update-cmd", interval, Component.literal("Update again"), "/bu updateresources");
            runClientTasks();

            verify(player, times(2)).sendSystemMessage(componentCaptor.capture());

            List<ClickEvent> events = new ArrayList<>();
            for (Component root : componentCaptor.getAllValues()) {
                collectClickEvents(root, events);
            }
            assertEquals(List.of(
                    new ClickEvent.RunCommand("/bu updateresources"),
                    new ClickEvent.RunCommand("/bu updateresources")
            ), events);
        }

        private static void collectClickEvents(Component component, List<ClickEvent> out) {
            if (component.getStyle().getClickEvent() != null) {
                out.add(component.getStyle().getClickEvent());
            }
            for (Component sibling : component.getSiblings()) {
                collectClickEvents(sibling, out);
            }
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private void closeStatics() {
        closeSafely(errorReports);
        errorReports = null;
        closeSafely(tickScheduler);
        tickScheduler = null;
        closeSafely(minecraft);
        minecraft = null;
    }

    private void runClientTasks() {
        while (!clientTasks.isEmpty()) {
            clientTasks.removeFirst().run();
        }
    }

    private static void closeSafely(MockedStatic<?> mock) {
        if (mock != null && !mock.isClosed()) {
            mock.close();
        }
    }

    private static void resetNotificationsToggle() {
        if (PlayerChat.DISABLE_ERRORS_NOTIFICATIONS.get()) {
            PlayerChat.DISABLE_ERRORS_NOTIFICATIONS.toggle();
        }
    }
}
