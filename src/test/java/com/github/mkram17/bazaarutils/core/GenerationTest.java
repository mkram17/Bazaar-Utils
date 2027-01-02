package com.github.mkram17.bazaarutils.core;

import com.google.common.base.Equivalence;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("Generation pull-only invalidation")
class GenerationTest {
    @Nested
    @DisplayName("Factory generations")
    class FactoryGenerations {
        @Test
        @DisplayName("constant is always current and absorbs itself in compositions")
        void constantIsAlwaysCurrent() {
            Generation constant = Generation.constant();
            Object stamp = constant.capture();

            assertTrue(constant.isCurrent(stamp));
            assertTrue(constant.isCurrent(null));
            assertSame(constant, constant.and(constant));

            Generation other = Generation.of(GenerationKeyed.counter());
            assertSame(other, constant.and(other));
            assertSame(other, other.and(constant));

            AtomicInteger calls = new AtomicInteger();
            Supplier<String> constantMemo = constant.memoize(() -> "v" + calls.incrementAndGet());
            String first = constantMemo.get();
            assertSame(first, constantMemo.get());
            assertEquals(1, calls.get());
        }

        @Test
        @DisplayName("counter uses reference identity and monotonic diagnostic ids")
        void counterUsesIdentityAndMonotonicIds() {
            GenerationKeyed.Counter first = GenerationKeyed.counter();
            GenerationKeyed.Counter second = GenerationKeyed.counter();

            GenerationKeyed.Token initialFirst = first.getGeneration();
            GenerationKeyed.Token initialSecond = second.getGeneration();

            assertEquals(0L, initialFirst.id());
            assertEquals("Generation#0", initialFirst.toString());
            assertNotEquals(initialFirst, initialSecond);

            Generation gen = Generation.of(first);
            Object captured = gen.capture();
            assertTrue(gen.isCurrent(captured));
            assertFalse(gen.isCurrent(initialSecond));

            GenerationKeyed.Token next = first.bump();
            assertEquals(1L, next.id());
            assertFalse(gen.isCurrent(captured));
            assertTrue(gen.isCurrent(next));
        }

        @Test
        @DisplayName("boolean and long factories detect changes and reject wrong stamp types")
        void booleanAndLongFactoriesDetectChanges() {
            AtomicBoolean flag = new AtomicBoolean(false);
            AtomicLong version = new AtomicLong(10L);

            Generation boolGen = Generation.of(flag::get);
            Generation longGen = Generation.of(version::get);

            Object boolStamp = boolGen.capture();
            Object longStamp = longGen.capture();

            assertTrue(boolGen.isCurrent(boolStamp));
            assertTrue(longGen.isCurrent(longStamp));
            assertFalse(boolGen.isCurrent(null));
            assertFalse(longGen.isCurrent(null));
            assertFalse(boolGen.isCurrent("wrong"));
            assertFalse(longGen.isCurrent("wrong"));

            flag.set(true);
            assertFalse(boolGen.isCurrent(boolStamp));
            assertTrue(boolGen.isCurrent(boolGen.capture()));

            version.set(11L);
            assertFalse(longGen.isCurrent(longStamp));
            assertTrue(longGen.isCurrent(longGen.capture()));
        }

        @Test
        @DisplayName("value and identity factories honor configured equivalence including null transitions")
        void valueAndIdentityFactoriesUseConfiguredEquivalence() {
            AtomicReference<String> ref = new AtomicReference<>(null);
            Generation valueGen = Generation.ofValue(ref::get);
            Generation identityGen = Generation.ofIdentity(ref::get);

            Object nullValueStamp = valueGen.capture();
            Object nullIdentityStamp = identityGen.capture();
            assertTrue(valueGen.isCurrent(nullValueStamp));
            assertTrue(identityGen.isCurrent(nullIdentityStamp));

            ref.set(new String("same"));
            assertFalse(valueGen.isCurrent(nullValueStamp));
            assertFalse(identityGen.isCurrent(nullIdentityStamp));

            Object valueStamp = valueGen.capture();
            Object identityStamp = identityGen.capture();

            ref.set(new String("same"));
            assertTrue(valueGen.isCurrent(valueStamp));
            assertFalse(identityGen.isCurrent(identityStamp));

            ref.set(null);
            assertFalse(valueGen.isCurrent(valueStamp));
            assertFalse(identityGen.isCurrent(identityStamp));
            assertTrue(valueGen.isCurrent(nullValueStamp));
            assertTrue(identityGen.isCurrent(nullIdentityStamp));

            Equivalence<String> caseInsensitive = new Equivalence<>() {
                @Override
                protected boolean doEquivalent(String a, String b) {
                    return a.equalsIgnoreCase(b);
                }

                @Override
                protected int doHash(String s) {
                    return s.toLowerCase(Locale.ROOT).hashCode();
                }
            };
            ref.set("Mithril");
            Generation customGen = Generation.of(ref::get, caseInsensitive);
            Object customStamp = customGen.capture();
            ref.set("mithril");
            assertTrue(customGen.isCurrent(customStamp));
            ref.set("diamond");
            assertFalse(customGen.isCurrent(customStamp));
        }
    }

    @Nested
    @DisplayName("Composite generations")
    class CompositeGenerations {
        @Test
        @DisplayName("flattens nested parts, rejects invalid stamps, and invalidates when any part changes")
        void compositeFlattensAndChecksAllParts() {
            GenerationKeyed.Counter a = GenerationKeyed.counter();
            AtomicBoolean b = new AtomicBoolean(false);
            AtomicLong c = new AtomicLong(1L);

            Generation combined = Generation.constant()
                    .and(a)
                    .and(b::get)
                    .and(c::get)
                    .and(Generation.constant());

            Object stamp = combined.capture();
            assertTrue(combined.isCurrent(stamp));
            assertFalse(combined.isCurrent(null));
            assertFalse(combined.isCurrent("wrong"));
            assertFalse(combined.isCurrent(new Object[1]));

            c.set(2L);
            assertFalse(combined.isCurrent(stamp));

            Object stamp2 = combined.capture();
            assertTrue(combined.isCurrent(stamp2));

            a.bump();
            assertFalse(combined.isCurrent(stamp2));

            Object stamp3 = combined.capture();
            b.set(true);
            assertFalse(combined.isCurrent(stamp3));

            Generation balanced = Generation.of(a).and(b::get).and(Generation.of(c::get).and(GenerationKeyed.counter()));
            Object[] flatStamp = assertInstanceOf(Object[].class, balanced.capture());
            assertEquals(4, flatStamp.length);
        }
    }

    @Nested
    @DisplayName("Memoization")
    class Memoization {
        @Test
        @DisplayName("caches hits and revalidates when generation bumps mid-compute")
        void memoizeCachesHitsAndRevalidatesOnMidComputeBump() {
            GenerationKeyed.Counter counter = GenerationKeyed.counter();
            AtomicInteger calls = new AtomicInteger();

            Supplier<String> memoized = Generation.of(counter).memoize(() -> {
                int run = calls.incrementAndGet();
                if (run == 1) {
                    // Bump mid-compute: stamp captured before body must force revalidation next read.
                    counter.bump();
                }

                return "v" + run;
            });

            assertEquals("v1", memoized.get());
            assertEquals(1, calls.get());

            // Recomputes because counter bumped during run 1.
            String secondValue = memoized.get();
            assertEquals("v2", secondValue);
            assertEquals(2, calls.get());

            // Hit returns exact cached reference with zero recomputation.
            assertSame(secondValue, memoized.get());
            assertEquals(2, calls.get());

            counter.bump();
            assertEquals("v3", memoized.get());
            assertEquals(3, calls.get());
        }

        @Test
        @DisplayName("caches null results without recomputing until generation advances")
        void memoizeCachesNullUntilGenerationAdvances() {
            GenerationKeyed.Counter counter = GenerationKeyed.counter();
            AtomicInteger calls = new AtomicInteger();
            AtomicReference<String> next = new AtomicReference<>(null);

            Supplier<String> memoized = Generation.of(counter).memoize(() -> {
                calls.incrementAndGet();
                return next.get();
            });

            assertNull(memoized.get());
            assertNull(memoized.get());
            assertEquals(1, calls.get());

            next.set("loaded");
            counter.bump();
            assertEquals("loaded", memoized.get());
            assertEquals(2, calls.get());
        }
    }
}
