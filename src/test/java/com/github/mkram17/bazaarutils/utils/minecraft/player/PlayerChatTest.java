package com.github.mkram17.bazaarutils.utils.minecraft.player;

import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ErrorReportStorageFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.MutableClock;
import com.github.mkram17.bazaarutils.testsupport.utils.logging.RecordingBazaarUtilsLogger;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.TickSchedulerFixture;
import com.github.mkram17.bazaarutils.utils.debug.DiagnosticKey;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import net.minecraft.ChatFormatting;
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
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mockito;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("PlayerChat")
class PlayerChatTest {
    private static final DiagnosticKey.Of<DiagnosticKey.Role.Error> SOURCE_KEY =
            ErrorSource.of("data/book/remote/fetcher/fetch");
    private static final DiagnosticKey.Of<DiagnosticKey.Role.Error> OTHER_SOURCE_KEY =
            ErrorSource.of("storage/data/save");

    @Order(1)
    @RegisterExtension
    final FabricRuntimeFixture fabricRuntime = FabricRuntimeFixture.extension();

    @Order(2)
    @RegisterExtension
    final ErrorReportStorageFixture errorReports = ErrorReportStorageFixture.extension();

    @Order(3)
    @RegisterExtension
    final MinecraftClientFixture minecraft = MinecraftClientFixture.extension();

    @Order(4)
    @RegisterExtension
    final TickSchedulerFixture tickScheduler = TickSchedulerFixture.extension();

    private LocalPlayer player;
    private RecordingBazaarUtilsLogger recordingLogger;
    private MutableClock clock;
    private PlayerChat.Dispatcher chat;

    @BeforeEach
    void setUp() {
        player = mock(LocalPlayer.class);
        recordingLogger = new RecordingBazaarUtilsLogger();
        clock = MutableClock.at(Instant.ofEpochSecond(1));
        errorReports.setDirectory(fabricRuntime.tempConfigDir());
        chat = new PlayerChat.Dispatcher(clock.asTicker());
        resetNotificationsToggle();
        minecraft.runTasksImmediately(false);
    }

    @AfterEach
    void tearDown() {
        try {
            minecraft.withLocalPlayer(player);
            minecraft.drainTasks();
            while (tickScheduler.pendingCount() > 0) {
                tickScheduler.runNext();
                minecraft.drainTasks();
            }
        } finally {
            resetNotificationsToggle();
        }
    }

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
            minecraft.drainTasks();
            assertEquals(1, tickScheduler.pendingCount());
            verifyNoInteractions(player);

            minecraft.withLocalPlayer(player);
            tickScheduler.runNext();
            verify(player).sendSystemMessage(latest);
            verifyNoMoreInteractions(player);
            assertEquals(0, tickScheduler.pendingCount());
        }

        @Test
        @DisplayName("retains separate pending messages per source key")
        void separateSourcesKeepOwnPendingMessages() {
            var marketError = Component.literal("Market data unavailable");
            var configError = Component.literal("Config could not be saved");
            chat.sendErrorMessage(SOURCE_KEY, marketError);
            chat.sendErrorMessage(OTHER_SOURCE_KEY, configError);
            minecraft.drainTasks();
            assertEquals(1, tickScheduler.pendingCount());

            minecraft.withLocalPlayer(player);
            tickScheduler.runNext();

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
            minecraft.drainTasks();
            assertEquals(100, tickScheduler.pending().getFirst().remainingTicks());
            for (int retry = 0; retry < 3; retry++) {
                tickScheduler.runNext();
                chat.sendErrorMessage(SOURCE_KEY, message);
                minecraft.drainTasks();
                assertEquals(1, tickScheduler.pendingCount());
                assertEquals(100, tickScheduler.pending().getFirst().remainingTicks());
            }
            verifyNoInteractions(player);

            minecraft.withLocalPlayer(player);
            tickScheduler.runNext();
            verify(player).sendSystemMessage(message);
            verifyNoMoreInteractions(player);
        }

        @Test
        @DisplayName("does not suppress new errors during a later disconnect")
        void deliveredErrorsDoNotSuppressLaterDisconnect() {
            var first = Component.literal("First failure");
            chat.sendErrorMessage(SOURCE_KEY, first);
            minecraft.drainTasks();
            minecraft.withLocalPlayer(player);
            tickScheduler.runNext();

            minecraft.withLocalPlayer(null);
            var second = Component.literal("Later failure");
            chat.sendErrorMessage(SOURCE_KEY, second);
            minecraft.drainTasks();
            assertEquals(1, tickScheduler.pendingCount());
            minecraft.withLocalPlayer(player);
            tickScheduler.runNext();

            InOrder inOrder = Mockito.inOrder(player);
            inOrder.verify(player).sendSystemMessage(first);
            inOrder.verify(player).sendSystemMessage(second);
            verifyNoMoreInteractions(player);
        }

        @Test
        @DisplayName("replaces older pending message when a newer error arrives after joining")
        void errorDeliveredAfterJoiningReplacesOlderPending() {
            chat.sendErrorMessage(SOURCE_KEY, Component.literal("Old failure"));
            minecraft.drainTasks();
            minecraft.withLocalPlayer(player);
            var latest = Component.literal("Latest failure");
            chat.sendErrorMessage(SOURCE_KEY, latest);
            minecraft.drainTasks();
            tickScheduler.runNext();

            verify(player).sendSystemMessage(latest);
            verifyNoMoreInteractions(player);
            assertEquals(0, tickScheduler.pendingCount());
        }

        @Test
        @DisplayName("delivers each error directly on the client thread when player is available")
        void availablePlayerReceivesEachErrorOnClientThread() {
            minecraft.setSameThread(false).withLocalPlayer(player);
            var first = Component.literal("First failure");
            var second = Component.literal("Second failure");
            chat.sendErrorMessage(SOURCE_KEY, first);
            chat.sendErrorMessage(SOURCE_KEY, second);
            verifyNoInteractions(player);

            minecraft.drainTasks();

            InOrder inOrder = Mockito.inOrder(player);
            inOrder.verify(player).sendSystemMessage(first);
            inOrder.verify(player).sendSystemMessage(second);
            verifyNoMoreInteractions(player);
            assertEquals(0, tickScheduler.pendingCount());
        }

        @Test
        @DisplayName("queues at most 64 distinct pending sources and evicts the eldest")
        void queuesAtMostSixtyFourSourcesAndEvictsEldest() {
            for (int index = 1; index <= 65; index++) {
                chat.sendErrorMessage(ErrorSource.of("runtime/tick_scheduler").with("source-" + index), Component.literal("err-" + index));
            }
            minecraft.drainTasks();
            assertEquals(1, tickScheduler.pendingCount());

            minecraft.withLocalPlayer(player);
            tickScheduler.runNext();

            ArgumentCaptor<Component> captor = ArgumentCaptor.forClass(Component.class);
            verify(player, times(64)).sendSystemMessage(captor.capture());
            List<String> texts = captor.getAllValues().stream().map(Component::getString).toList();
            assertFalse(texts.contains("err-1"), "Eldest pending error should be evicted");
            assertEquals("err-2", texts.getFirst());
            assertEquals("err-65", texts.getLast());
        }

        @Test
        @DisplayName("stops retrying chat messages after six total attempts when player remains absent")
        void chatRetryStopsAfterSixTotalAttempts() {
            chat.info("Waiting for player");
            minecraft.drainTasks();

            int scheduledRetries = 0;
            while (tickScheduler.pendingCount() > 0) {
                assertEquals(100, tickScheduler.pending().getFirst().remainingTicks());
                scheduledRetries++;
                tickScheduler.runNext();
                minecraft.drainTasks();
            }

            assertEquals(5, scheduledRetries);
            verifyNoInteractions(player);
        }
    }

    @Nested
    @DisplayName("Error cooldown and suppression")
    class ErrorCooldownAndSuppression {
        private final Throwable cause = new IllegalStateException("Connection reset");

        @BeforeEach
        void attachClientThreadPlayer() {
            minecraft.setSameThread(true).withLocalPlayer(player);
        }

        @Test
        @DisplayName("decouples bounded distinct disk captures from the 10s chat banner cooldown")
        void logsAllErrorsWithinCooldownAndNotifiesOncePerInterval() {
            var messages = IntStream.rangeClosed(1, 20)
                    .mapToObj(attempt -> "Fetch failure (failures=" + attempt + ")")
                    .toList();
            for (String msg : messages) {
                chat.error(recordingLogger.logger(), SOURCE_KEY, msg, cause);
            }

            assertEquals(20, recordingLogger.errors().size());
            for (int i = 0; i < messages.size(); i++) {
                assertTrue(recordingLogger.errors().get(i).message().contains(messages.get(i)));
                assertSame(cause, recordingLogger.errors().get(i).throwable());
            }
            assertEquals(4, storedCount(SOURCE_KEY));
            verify(player, times(1)).sendSystemMessage(
                    argThat(component -> component.getString().contains("Fetch failure (failures=1)")));

            recordingLogger.clear();
            clearInvocations(player);

            chat.error(recordingLogger.logger(), OTHER_SOURCE_KEY, "Separate failure", cause);
            assertEquals(1, storedCount(OTHER_SOURCE_KEY));
            verify(player).sendSystemMessage(argThat(component -> component.getString().contains("Separate failure")));

            recordingLogger.clear();
            clearInvocations(player);

            clock.advance(Duration.ofSeconds(10));
            chat.error(recordingLogger.logger(), SOURCE_KEY, "Still failing after 10s", cause);

            recordingLogger.assertErrorContaining("Still failing after 10s");
            verify(player).sendSystemMessage(argThat(component ->
                    component.getString().contains("Still failing after 10s")
                            && component.getString().contains("[Copy report]")));
            assertEquals(4, storedCount(SOURCE_KEY));

            recordingLogger.clear();
            clearInvocations(player);

            clock.advance(Duration.ofSeconds(20));
            chat.error(recordingLogger.logger(), SOURCE_KEY, "Recovered then failed", cause);

            recordingLogger.assertErrorContaining("Recovered then failed");
            verify(player).sendSystemMessage(
                    argThat(component -> component.getString().contains("Recovered then failed")));
            assertEquals(5, storedCount(SOURCE_KEY));
        }

        @Test
        @DisplayName("deduplicates identical error message and cause within the 30s report window")
        void deduplicatesIdenticalErrorsWithinReportWindow() {
            for (int i = 0; i < 20; i++) {
                chat.error(recordingLogger.logger(), SOURCE_KEY, "Repeated boom", cause);
            }

            assertEquals(20, recordingLogger.errors().size());
            assertEquals(1, storedCount(SOURCE_KEY));
            verify(player, times(1)).sendSystemMessage(any(Component.class));
        }

        @Test
        @DisplayName("errorSilent bursts capture up to 4 distinct reports without consuming banner cooldown")
        void errorSilentBurstDoesNotConsumeBannerCooldown() {
            for (int i = 1; i <= 6; i++) {
                chat.errorSilent(recordingLogger.logger(), SOURCE_KEY, "Silent failure " + i, cause);
            }

            assertEquals(6, recordingLogger.errors().size());
            assertEquals(4, storedCount(SOURCE_KEY));
            verifyNoInteractions(player);

            chat.error(recordingLogger.logger(), SOURCE_KEY, "Visible failure", cause);
            verify(player, times(1)).sendSystemMessage(argThat(c -> c.getString().contains("Visible failure")));
        }

        @Test
        @DisplayName("errorThrottled suppresses inside interval and reports suppressed count after interval")
        void errorThrottledSuppressesAndReportsCountAfterInterval() {
            Duration interval = Duration.ofSeconds(30);

            chat.errorThrottled(recordingLogger.logger(), SOURCE_KEY, interval, "Throttle hit", cause);
            clock.advance(Duration.ofSeconds(10));
            chat.errorThrottled(recordingLogger.logger(), SOURCE_KEY, interval, "Throttle hit", cause);
            clock.advance(Duration.ofSeconds(10));
            chat.errorThrottled(recordingLogger.logger(), SOURCE_KEY, interval, "Throttle hit", cause);

            assertEquals(1, recordingLogger.errors().size());
            recordingLogger.assertErrorContaining("Throttle hit");
            verify(player, times(1)).sendSystemMessage(
                    argThat(component -> component.getString().contains("Throttle hit")));
            assertEquals(1, storedCount(SOURCE_KEY));

            recordingLogger.clear();
            clearInvocations(player);

            clock.advance(Duration.ofSeconds(10));
            chat.errorThrottled(recordingLogger.logger(), SOURCE_KEY, interval, "Throttle hit", cause);

            recordingLogger.assertErrorContaining("Throttle hit (+2 suppressed)");
            verify(player, times(1)).sendSystemMessage(
                    argThat(component -> component.getString().contains("Throttle hit")));
            assertEquals(2, storedCount(SOURCE_KEY));
        }

        @Test
        @DisplayName("DISABLE_ERRORS_NOTIFICATIONS suppresses chat while still logging and storing reports")
        void disableErrorsToggleSuppressesChatOnly() {
            PlayerChat.DISABLE_ERRORS_NOTIFICATIONS.toggle();
            assertTrue(PlayerChat.areErrorNotificationsDisabled());

            chat.error(recordingLogger.logger(), SOURCE_KEY, "First failure", cause);
            clock.advance(Duration.ofSeconds(10));
            chat.error(recordingLogger.logger(), SOURCE_KEY, "Second failure", cause);

            assertEquals(2, recordingLogger.errors().size());
            assertTrue(recordingLogger.errors().get(0).message().contains("First failure"));
            assertTrue(recordingLogger.errors().get(1).message().contains("Second failure"));
            assertEquals(2, storedCount(SOURCE_KEY));
            verifyNoInteractions(player);
        }

        @Test
        @DisplayName("failed chat dispatch still leaves the original error logged before failing")
        void failedChatDispatchLeavesOriginalErrorInLog() {
            doThrow(new IllegalStateException("Client unavailable"))
                    .when(player).sendSystemMessage(any(Component.class));

            assertThrows(IllegalStateException.class,
                    () -> chat.error(recordingLogger.logger(), SOURCE_KEY, "Fetch failure", cause));

            recordingLogger.assertErrorContaining("Fetch failure");
            verify(player).sendSystemMessage(any(Component.class));
        }

        private long storedCount(DiagnosticKey key) {
            return errorReports.captured().stream()
                    .filter(call -> call.sourceKey().equals(key))
                    .count();
        }
    }

    @Nested
    @DisplayName("Warn and command throttling")
    class WarnAndCommandThrottling {
        @BeforeEach
        void attachPlayer() {
            minecraft.withLocalPlayer(player);
        }

        @Test
        @DisplayName("warnThrottled logs before chat, tracks suppressed count, and resets cleanly")
        void warnThrottledEmitsSuppressedCountAndResetClearsState() {
            Duration interval = Duration.ofSeconds(15);
            String key = "tax-warn";

            assertEquals(0L, chat.lastThrottledAtMs(key));

            chat.warnThrottled(recordingLogger.logger(), key, interval, "Check tax tier");
            minecraft.drainTasks();
            assertTrue(chat.lastThrottledAtMs(key) > 0L);

            clock.advance(Duration.ofSeconds(5));
            chat.warnThrottled(recordingLogger.logger(), key, interval, "Check tax tier");
            clock.advance(Duration.ofSeconds(5));
            chat.warnThrottled(recordingLogger.logger(), key, interval, "Check tax tier");
            minecraft.drainTasks();

            clock.advance(Duration.ofSeconds(5));
            chat.warnThrottled(recordingLogger.logger(), key, interval, "Check tax tier");
            minecraft.drainTasks();

            assertEquals(2, recordingLogger.warnings().size());
            assertTrue(recordingLogger.warnings().get(0).message().contains("Check tax tier"));
            assertTrue(recordingLogger.warnings().get(1).message().contains("Check tax tier (+2 suppressed)"));
            verify(player, times(2)).sendSystemMessage(
                    argThat(component -> component.getString().contains("Check tax tier")));

            recordingLogger.clear();
            clearInvocations(player);

            chat.resetThrottle(key);
            assertEquals(0L, chat.lastThrottledAtMs(key));

            chat.warnThrottled(recordingLogger.logger(), key, interval, "Check tax tier");
            minecraft.drainTasks();

            recordingLogger.assertWarningContaining("Check tax tier");
            verify(player).sendSystemMessage(argThat(component -> component.getString().contains("Check tax tier")));
        }

        @Test
        @DisplayName("commandThrottled normalizes leading slash and attaches RunCommand click events")
        void commandThrottledAttachesNormalizedRunCommandClickEvent() {
            Duration interval = Duration.ofSeconds(20);
            chat.commandThrottled("update-cmd", interval, Component.literal("Update now"), "bu updateresources");
            chat.commandThrottled("update-cmd", interval, Component.literal("Update now"), "bu updateresources");
            minecraft.drainTasks();

            clock.advance(Duration.ofSeconds(20));
            chat.commandThrottled("update-cmd", interval, Component.literal("Update again"), "/bu updateresources");
            minecraft.drainTasks();

            ArgumentCaptor<Component> captor = ArgumentCaptor.forClass(Component.class);
            verify(player, times(2)).sendSystemMessage(captor.capture());

            List<ClickEvent> events = new ArrayList<>();
            for (Component root : captor.getAllValues()) {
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

    private static void resetNotificationsToggle() {
        if (PlayerChat.DISABLE_ERRORS_NOTIFICATIONS.get()) {
            PlayerChat.DISABLE_ERRORS_NOTIFICATIONS.toggle();
        }
    }
}
