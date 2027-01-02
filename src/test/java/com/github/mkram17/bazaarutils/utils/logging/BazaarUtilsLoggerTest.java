package com.github.mkram17.bazaarutils.utils.logging;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.MutableClock;
import com.github.mkram17.bazaarutils.utils.FabricEnvironment;
import com.github.mkram17.bazaarutils.utils.TimeUtil;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.slf4j.Logger;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("unit")
@DisplayName("BazaarUtilsLogger")
class BazaarUtilsLoggerTest {
    private Logger delegate;
    private MutableClock clock;

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @BeforeEach
    void setUp() {
        delegate = mock(Logger.class);
        clock = MutableClock.at(Instant.ofEpochSecond(1L));
    }

    @AfterEach
    void tearDown() {
        DefaultBazaarUtilsLogger.PROMOTED_LEVELS.set(List.of());
        System.clearProperty(BazaarUtilsLogger.DEBUG_LOG_PROPERTY);
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Scope and environment prefixing")
    class Prefixing {
        @ParameterizedTest(name = "devEnv={0}, scope=\"{1}\" -> \"{2}\"")
        @CsvSource(delimiter = '|', value = {
                "true  | ''         | ''",
                "false | ''         | '[BazaarUtils] '",
                "true  | Book       | '<Book> '",
                "false | Book       | '[BazaarUtils/Book] '",
                "true  | '  Book  ' | '<Book> '"
        })
        @DisplayName("formats root and scoped prefixes for dev and prod")
        void formatsRootAndScopedPrefixes(boolean devEnv, String scope, String expectedPrefix) {
            when(delegate.isInfoEnabled()).thenReturn(true);
            var log = logger(scope, devEnv, new AtomicBoolean(false));

            log.info("ready");

            verify(delegate).info(expectedPrefix + "ready");
        }

        @Test
        @DisplayName("chains child scopes and ignores blank child segments")
        void chainsChildScopesAndIgnoresBlankChildScope() {
            when(delegate.isInfoEnabled()).thenReturn(true);
            var devRoot = logger("", true, new AtomicBoolean(false));
            var prodRoot = logger("", false, new AtomicBoolean(false));

            devRoot.child("a").child("  ").child("b").info("done");
            prodRoot.child("a").child("b").info("done");

            InOrder inOrder = Mockito.inOrder(delegate);
            inOrder.verify(delegate).info("<a/b> done");
            inOrder.verify(delegate).info("[BazaarUtils/a/b] done");
        }
    }

    @Nested
    @DisplayName("Live promotion")
    class LivePromotion {
        @Test
        @DisplayName("local and inherited promotion elevate DEBUG and TRACE to INFO")
        void localAndInheritedPromotionElevateDebugAndTraceToInfo() {
            when(delegate.isInfoEnabled()).thenReturn(true);
            when(delegate.isDebugEnabled()).thenReturn(false);
            when(delegate.isTraceEnabled()).thenReturn(false);

            var parentFlag = new AtomicBoolean(false);
            var childFlag = new AtomicBoolean(false);
            var parent = logger("Parent", true, parentFlag);
            var child = parent.child("Child", childFlag::get);

            assertFalse(parent.isDebugEnabled());
            assertFalse(child.isTraceEnabled());

            childFlag.set(true);
            assertFalse(parent.isDebugEnabled());
            assertTrue(child.isDebugEnabled());
            assertTrue(child.isTraceEnabled());
            child.debug("child-msg");
            child.trace("child-trace");

            childFlag.set(false);
            parentFlag.set(true);
            assertTrue(child.isDebugEnabled());
            child.debug("inherited-msg");

            InOrder inOrder = Mockito.inOrder(delegate);
            inOrder.verify(delegate).info("<Parent/Child> [DEBUG] child-msg");
            inOrder.verify(delegate).info("<Parent/Child> [TRACE] child-trace");
            inOrder.verify(delegate).info("<Parent/Child> [DEBUG] inherited-msg");
        }

        @Test
        @DisplayName("global PROMOTED_LEVELS selectively promotes DEBUG or TRACE")
        void promotedLevelsSelectivelyPromoteDebugOrTrace() {
            when(delegate.isInfoEnabled()).thenReturn(true);
            var log = logger("Orders", true, new AtomicBoolean(false));

            DefaultBazaarUtilsLogger.PROMOTED_LEVELS.set(List.of(BazaarUtilsLogger.PromotedLogLevel.DEBUG));
            assertTrue(log.isDebugEnabled());
            assertFalse(log.isTraceEnabled());
            log.debug("d1");
            log.trace("t1");
            verify(delegate).info("<Orders> [DEBUG] d1");
            verify(delegate, never()).info("<Orders> [TRACE] t1");

            clearInvocations(delegate);

            DefaultBazaarUtilsLogger.PROMOTED_LEVELS.set(List.of(BazaarUtilsLogger.PromotedLogLevel.TRACE));
            assertFalse(log.isDebugEnabled());
            assertTrue(log.isTraceEnabled());
            log.debug("d2");
            log.trace("t2");
            verify(delegate).info("<Orders> [TRACE] t2");
            verify(delegate, never()).info("<Orders> [DEBUG] d2");
        }

        @Test
        @DisplayName("system property promotes both DEBUG and TRACE")
        void systemPropertyPromotesBothDebugAndTrace() {
            when(delegate.isInfoEnabled()).thenReturn(true);
            System.setProperty(BazaarUtilsLogger.DEBUG_LOG_PROPERTY, "true");
            var log = logger("Sys", false, new AtomicBoolean(false));

            assertTrue(log.isDebugEnabled());
            assertTrue(log.isTraceEnabled());
            log.debug("d");
            log.trace("t");

            InOrder inOrder = Mockito.inOrder(delegate);
            inOrder.verify(delegate).info("[BazaarUtils/Sys] [DEBUG] d");
            inOrder.verify(delegate).info("[BazaarUtils/Sys] [TRACE] t");
        }

        @Test
        @DisplayName("disabled INFO blocks promotion and skips lazy message suppliers")
        void infoDisabledBlocksPromotionAndSkipsLazySuppliers() {
            when(delegate.isInfoEnabled()).thenReturn(false);
            when(delegate.isDebugEnabled()).thenReturn(false);
            when(delegate.isTraceEnabled()).thenReturn(false);

            var log = logger("Quiet", true, new AtomicBoolean(true));
            var invocations = new AtomicInteger();

            assertFalse(log.isDebugEnabled());
            assertFalse(log.isTraceEnabled());
            log.debug(() -> {
                invocations.incrementAndGet();
                return "expensive-debug";
            });
            log.trace(() -> {
                invocations.incrementAndGet();
                return "expensive-trace";
            });
            log.info(() -> {
                invocations.incrementAndGet();
                return "expensive-info";
            });

            assertEquals(0, invocations.get());
            verify(delegate, never()).info(anyString());
            verify(delegate, never()).debug(anyString());
            verify(delegate, never()).trace(anyString());
        }
    }

    @Nested
    @DisplayName("Warn deduplication and throttling")
    class WarnDedupAndThrottling {
        @Test
        @DisplayName("warnOnce emits first message per key and skips duplicate suppliers")
        void warnOnceEmitsFirstTimePerKeyAndSkipsRepeats() {
            when(delegate.isWarnEnabled()).thenReturn(true);
            var log = logger("Dedup", true, new AtomicBoolean(false));
            var supplierCalls = new AtomicInteger();

            log.warnOnce("k1", "first");
            log.warnOnce("k1", "second");
            log.warnOnce("k1", () -> {
                supplierCalls.incrementAndGet();
                return "third";
            });
            log.warnOnce("k2", "other key {}!", 42);

            assertEquals(0, supplierCalls.get());
            InOrder inOrder = Mockito.inOrder(delegate);
            inOrder.verify(delegate).warn("<Dedup> first");
            inOrder.verify(delegate).warn("<Dedup> other key {}!", new Object[] { 42 });
            verifyNoMoreInteractions(ignoreStubs(delegate));
        }

        @Test
        @DisplayName("warnThrottled preserves budget when disabled and reports suppressed count after interval")
        void warnThrottledTracksSuppressedCountInOrder() {
            when(delegate.isWarnEnabled()).thenReturn(false);
            var log = logger("Throttle", true, new AtomicBoolean(false));
            var interval = Duration.ofSeconds(10);

            // Disabled WARN must not consume the initial budget or accumulate suppression.
            log.warnThrottled("k", interval, "dropped-while-disabled");
            verify(delegate, never()).warn(anyString());
            clearInvocations(delegate);

            when(delegate.isWarnEnabled()).thenReturn(true);
            log.warnThrottled("k", interval, "first");

            clock.advance(Duration.ofSeconds(3));
            log.warnThrottled("k", interval, "suppressed-1");
            clock.advance(Duration.ofSeconds(3));
            log.warnThrottled("k", interval, "suppressed-2");
            clock.advance(Duration.ofSeconds(3));
            log.warnThrottled("k", interval, "suppressed-3");

            // Advance past the 10s boundary from initial emit (3+3+3+1 = 10s).
            clock.advance(Duration.ofSeconds(1));
            log.warnThrottled("k", interval, "resumed");

            // Another full 10s interval with zero interim calls emits cleanly without suffix.
            clock.advance(Duration.ofSeconds(10));
            log.warnThrottled("k", interval, "clean");

            ArgumentCaptor<String> messageCaptor = ArgumentCaptor.forClass(String.class);
            InOrder inOrder = Mockito.inOrder(delegate);
            inOrder.verify(delegate).warn(messageCaptor.capture());
            inOrder.verify(delegate).warn(messageCaptor.capture());
            inOrder.verify(delegate).warn(messageCaptor.capture());
            assertEquals(
                    List.of(
                            "<Throttle> first",
                            "<Throttle> resumed (+3 suppressed)",
                            "<Throttle> clean"),
                    messageCaptor.getAllValues());
            verify(delegate, times(3)).warn(anyString());
        }
    }

    @Nested
    @DisplayName("Argument normalization")
    class ArgumentNormalization {
        @Test
        @DisplayName("normalizes domain objects while preserving trailing Throwable")
        void normalizesDomainArgumentsWhileKeepingThrowableIntact() {
            when(delegate.isInfoEnabled()).thenReturn(true);
            var log = logger("Args", true, new AtomicBoolean(false));

            Describable orderDesc = () -> "order#42";
            Instant ts = Instant.ofEpochMilli(1_700_000_000_000L);
            Component styled = Component.literal("Bazaar").withStyle(ChatFormatting.GREEN);
            Path samplePath = Path.of("config/bazaarutils/data.json");
            Throwable inner = new IllegalArgumentException("bad input");
            Throwable cause = new IllegalStateException("timeout");

            log.info("d={} t={} c={} p={} x={} e={} o={} n={}",
                    orderDesc,
                    ts,
                    styled,
                    samplePath,
                    inner,
                    Optional.empty(),
                    Optional.of(orderDesc),
                    null,
                    cause);

            verify(delegate).info(
                    eq("<Args> d={} t={} c={} p={} x={} e={} o={} n={}"),
                    eq("order#42"),
                    eq(TimeUtil.formatLocalTime(1_700_000_000_000L)),
                    eq("Bazaar"),
                    eq(FabricEnvironment.sanitizePath(samplePath)),
                    eq("IllegalArgumentException: bad input"),
                    eq("<empty>"),
                    eq("order#42"),
                    isNull(),
                    same(cause));
        }

        @Test
        @DisplayName("defers Supplier arguments when disabled and recursively normalizes when enabled")
        void defersSupplierArgumentsAndNormalizesRecursively() {
            when(delegate.isDebugEnabled()).thenReturn(false);
            when(delegate.isInfoEnabled()).thenReturn(false);
            var log = logger("Lazy", true, new AtomicBoolean(false));
            var invocations = new AtomicInteger();

            log.debug("skipped {}", BazaarUtilsLogger.lazy(() -> {
                invocations.incrementAndGet();
                return (Describable) () -> "order#99";
            }));
            assertEquals(0, invocations.get());

            when(delegate.isDebugEnabled()).thenReturn(true);
            log.debug("resolved {}", BazaarUtilsLogger.lazy(() -> {
                invocations.incrementAndGet();
                return (Describable) () -> "order#99";
            }));

            assertEquals(1, invocations.get());
            verify(delegate).debug("<Lazy> resolved {}", new Object[] { "order#99" });
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private DefaultBazaarUtilsLogger logger(String scope, boolean devEnv, AtomicBoolean localPromotion) {
        return new DefaultBazaarUtilsLogger(delegate, scope, devEnv, localPromotion::get, clock.asTicker()::read);
    }
}
