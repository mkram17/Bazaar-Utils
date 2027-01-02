package com.github.mkram17.bazaarutils.data.bazaar.book.remote;

import com.github.mkram17.bazaarutils.data.bazaar.book.remote.BazaarApiFetcherSettings.Settings;
import com.github.mkram17.bazaarutils.data.bazaar.book.remote.PollState.SnapshotOrder;
import com.github.mkram17.bazaarutils.mixins.accessors.SkyBlockBazaarReplyAccessor;

import net.hypixel.api.reply.skyblock.SkyBlockBazaarReply;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mockito;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("BazaarApiFetcher poll policy")
class BazaarApiFetcherPolicyTest {
    /** base=20_000, postOffset=500, staleBackoff=750, failureErrorThreshold=4. */
    private static final Settings SETTINGS = Settings.DEFAULTS;
    private static final long SNAPSHOT_TS = 100_000L;
    private static final long EXPECTED_REFRESH_AT = SNAPSHOT_TS + 20_500L;

    @Nested
    @DisplayName("PollCadence")
    class Cadence {
        @ParameterizedTest(name = "now={0} → {1}ms")
        @CsvSource(delimiter = '|', value = {
                "105000 | 15500",
                "120400 | 750",
                "90000  | 20500"
        })
        @DisplayName("on schedule: waits for Hypixel's expected refresh, clamped to [staleBackoff, base + postOffset]")
        void onScheduleWaitsForExpectedRefresh(long nowMs, long expectedDelayMs) {
            assertEquals(expectedDelayMs, PollCadence.delayAfterSnapshot(SNAPSHOT_TS, nowMs, 0, SETTINGS));
        }

        @ParameterizedTest(name = "identicalStreak={0} → {1}ms")
        @CsvSource(delimiter = '|', value = {
                "0  | 750",
                "1  | 1500",
                "3  | 6000",
                "4  | 12000",
                "5  | 20000",
                "50 | 20000"
        })
        @DisplayName("overdue: backs off exponentially per identical reply, capped at base interval")
        void overdueBacksOffExponentially(int identicalStreak, long expectedDelayMs) {
            assertEquals(expectedDelayMs, PollCadence.delayAfterSnapshot(SNAPSHOT_TS, EXPECTED_REFRESH_AT, identicalStreak, SETTINGS));
        }

        @Test
        @DisplayName("clamps on-schedule ceiling when staleBackoff exceeds refreshDelay and handles strictly overdue nowMs")
        void clampsStaleBackoffAboveRefreshDelayAndStrictlyOverdue() {
            Settings highBackoff = new Settings(false, 1_000L, 0L, 5_000L, 1_000L, 10_000L, 4L, 5);
            assertEquals(5_000L, PollCadence.delayAfterSnapshot(SNAPSHOT_TS, SNAPSHOT_TS, 0, highBackoff));
            assertEquals(1_000L, PollCadence.delayAfterSnapshot(SNAPSHOT_TS, SNAPSHOT_TS + 2_000L, 0, highBackoff));
        }
    }

    @Nested
    @DisplayName("PollState")
    class State {
        private static final FetchOutcome.Failure TIMEOUT =
                new FetchOutcome.Failure(FetchOutcome.Kind.TRANSIENT, "TimeoutException", new TimeoutException());
        private static final FetchOutcome.Failure NO_TIMESTAMP =
                new FetchOutcome.Failure(FetchOutcome.Kind.INVALID, "lastUpdated <= 0", new IllegalStateException());

        @Test
        @DisplayName("classifies snapshots relative to the newest seen timestamp")
        void classifiesSnapshots() {
            PollState state = PollState.INITIAL.onSnapshot(SNAPSHOT_TS, 1L);
            assertEquals(SnapshotOrder.NEW, PollState.INITIAL.classify(SNAPSHOT_TS));
            assertEquals(SnapshotOrder.NEW, state.classify(SNAPSHOT_TS + 1));
            assertEquals(SnapshotOrder.UNCHANGED, state.classify(SNAPSHOT_TS));
            assertEquals(SnapshotOrder.OUT_OF_ORDER, state.classify(SNAPSHOT_TS - 1));
        }

        @Test
        @DisplayName("unchanged replies extend the identical streak; out-of-order replies never move the timestamp back")
        void unchangedAndOutOfOrderKeepTimestamp() {
            PollState state = PollState.INITIAL.onSnapshot(SNAPSHOT_TS, 1L)
                    .onSnapshot(SNAPSHOT_TS, 2L)
                    .onSnapshot(SNAPSHOT_TS, 3L);
            assertEquals(SNAPSHOT_TS, state.lastSnapshotTs());
            assertEquals(2, state.identicalStreak());
            assertEquals(3L, state.lastConvertNanos());

            PollState afterStale = state.onSnapshot(SNAPSHOT_TS - 5_000L, 4L);
            assertEquals(SNAPSHOT_TS, afterStale.lastSnapshotTs());
            assertEquals(2, afterStale.identicalStreak());

            PollState afterNew = afterStale.onSnapshot(SNAPSHOT_TS + 20_000L, 5L);
            assertEquals(SNAPSHOT_TS + 20_000L, afterNew.lastSnapshotTs());
            assertEquals(0, afterNew.identicalStreak());
        }

        @Test
        @DisplayName("transient failures escalate once at the threshold and stay escalated until a valid reply")
        void transientFailuresEscalateAtThreshold() {
            PollState state = PollState.INITIAL;
            for (int attempt = 1; attempt < 4; attempt++) {
                state = state.onFailure(TIMEOUT, attempt, SETTINGS.failureErrorThreshold());
                assertEquals(attempt, state.consecutiveFailures());
                assertFalse(state.failureEscalated());
            }

            PollState escalated = state.onFailure(TIMEOUT, 4L, SETTINGS.failureErrorThreshold());
            assertTrue(escalated.failureEscalated());
            assertEquals(new PollState.LastFailure("TimeoutException", 4L), escalated.lastFailure());

            PollState ongoing = escalated.onFailure(TIMEOUT, 5L, SETTINGS.failureErrorThreshold());
            assertEquals(5, ongoing.consecutiveFailures());
            assertTrue(ongoing.failureEscalated());

            PollState recovered = ongoing.onSnapshot(SNAPSHOT_TS, 1L);
            assertEquals(0, recovered.consecutiveFailures());
            assertFalse(recovered.failureEscalated());
            assertNull(recovered.lastFailure());

            assertFalse(PollState.INITIAL.hasSnapshot());
            assertTrue(recovered.hasSnapshot());

            PollState failingAfterSnap = recovered.onFailure(TIMEOUT, 10L, SETTINGS.failureErrorThreshold());
            PollState unchangedAfterFail = failingAfterSnap.onSnapshot(SNAPSHOT_TS, 2L);
            assertEquals(0, unchangedAfterFail.consecutiveFailures());
            assertFalse(unchangedAfterFail.failureEscalated());
            assertEquals(new PollState.LastFailure("TimeoutException", 10L), unchangedAfterFail.lastFailure());

            PollState outOfOrderAfterFail = failingAfterSnap.onSnapshot(SNAPSHOT_TS - 1_000L, 3L);
            assertEquals(0, outOfOrderAfterFail.consecutiveFailures());
            assertFalse(outOfOrderAfterFail.failureEscalated());
            assertEquals(new PollState.LastFailure("TimeoutException", 10L), outOfOrderAfterFail.lastFailure());
        }

        @Test
        @DisplayName("invalid replies are recorded but neither count nor escalate")
        void invalidRepliesDoNotCount() {
            PollState state = PollState.INITIAL;
            for (int attempt = 0; attempt < 10; attempt++) {
                state = state.onFailure(NO_TIMESTAMP, attempt, 1L);
            }

            assertEquals(0, state.consecutiveFailures());
            assertFalse(state.failureEscalated());
            assertEquals("lastUpdated <= 0", state.lastFailure().reason());
        }
    }

    @Nested
    @DisplayName("FetchOutcome")
    class Outcome {
        @Test
        @DisplayName("request errors are transient and unwrap CompletionException")
        void requestErrorsAreTransient() {
            IOException io = new IOException("connection reset");
            var failure = assertInstanceOf(FetchOutcome.Failure.class, FetchOutcome.of(null, new CompletionException(io)));
            assertEquals(FetchOutcome.Kind.TRANSIENT, failure.kind());
            assertEquals("IOException", failure.reason());
            assertSame(io, failure.cause());
        }

        @Test
        @DisplayName("missing reply is a transient failure")
        void missingReplyIsTransient() {
            var failure = assertInstanceOf(FetchOutcome.Failure.class, FetchOutcome.of(null, null));
            assertEquals(FetchOutcome.Kind.TRANSIENT, failure.kind());
            assertEquals("unsuccessful reply", failure.reason());
        }

        @Test
        @DisplayName("direct throwable and null-cause CompletionException stay transient")
        void directAndNullCauseThrowablesAreTransient() {
            TimeoutException timeout = new TimeoutException("late");
            var direct = assertInstanceOf(FetchOutcome.Failure.class, FetchOutcome.of(null, timeout));
            assertSame(timeout, direct.cause());
            assertEquals("TimeoutException", direct.reason());

            CompletionException nullCause = new CompletionException(null);
            var wrapped = assertInstanceOf(FetchOutcome.Failure.class, FetchOutcome.of(null, nullCause));
            assertSame(nullCause, wrapped.cause());
            assertEquals("CompletionException", wrapped.reason());
        }

        @Test
        @DisplayName("classifies unsuccessful, non-positive timestamp, and valid replies")
        void classifiesUnsuccessfulInvalidAndSuccessReplies() {
            SkyBlockBazaarReply unsuccessful = Mockito.mock(SkyBlockBazaarReply.class);
            Mockito.when(unsuccessful.isSuccess()).thenReturn(false);
            var badReply = assertInstanceOf(FetchOutcome.Failure.class, FetchOutcome.of(unsuccessful, null));
            assertEquals(FetchOutcome.Kind.TRANSIENT, badReply.kind());

            SkyBlockBazaarReply invalidTs = mockReply(true, 0L);
            var invalid = assertInstanceOf(FetchOutcome.Failure.class, FetchOutcome.of(invalidTs, null));
            assertEquals(FetchOutcome.Kind.INVALID, invalid.kind());
            assertEquals("lastUpdated <= 0", invalid.reason());

            SkyBlockBazaarReply okReply = mockReply(true, SNAPSHOT_TS);
            var success = assertInstanceOf(FetchOutcome.Success.class, FetchOutcome.of(okReply, null));
            assertEquals(SNAPSHOT_TS, success.event().getTimestamp());
            assertTrue(success.convertNanos() >= 0L);
        }

        private static SkyBlockBazaarReply mockReply(boolean success, long lastUpdated) {
            SkyBlockBazaarReply reply = Mockito.mock(
                    SkyBlockBazaarReply.class,
                    Mockito.withSettings().extraInterfaces(SkyBlockBazaarReplyAccessor.class));
            Mockito.when(reply.isSuccess()).thenReturn(success);
            Mockito.when(((SkyBlockBazaarReplyAccessor) reply).bazaarutils$getLastUpdated()).thenReturn(lastUpdated);
            Mockito.when(reply.getProducts()).thenReturn(Map.of());

            return reply;
        }
    }
}
