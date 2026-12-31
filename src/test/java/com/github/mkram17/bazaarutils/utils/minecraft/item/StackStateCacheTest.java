package com.github.mkram17.bazaarutils.utils.minecraft.item;

import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.google.common.base.Equivalence;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("StackStateCache & GenerationKeyed")
class StackStateCacheTest {
    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Reference identity and negative caching")
    class IdentityAndNegativeCaching {
        @Test
        @DisplayName("memoizes strictly by ItemStack reference identity rather than structural equality")
        void memoizesByReferenceIdentityIncludingCopies() {
            var cache = StackStateCache.<Integer>of();
            var calls = new AtomicInteger();

            ItemStack original = realStack("Mithril");
            ItemStack equalCopy = original.copy();

            assertEquals(Optional.of(1), cache.get(original, stack -> Optional.of(calls.incrementAndGet())));
            assertEquals(Optional.of(1), cache.get(original, stack -> Optional.of(calls.incrementAndGet())));
            assertEquals(Optional.of(2), cache.get(equalCopy, stack -> Optional.of(calls.incrementAndGet())));
            assertEquals(Optional.of(1), cache.peek(original));
            assertEquals(Optional.of(2), cache.peek(equalCopy));
            assertEquals(2, calls.get());
        }

        @Test
        @DisplayName("negative-caches Optional.empty and null resolver outputs across get and resolve")
        void negativeCachesEmptyAndNullResults() {
            var cache = StackStateCache.<String>of();
            var calls = new AtomicInteger();
            ItemStack emptyResultStack = realStack("Empty");
            ItemStack nullResultStack = realStack("Null");

            assertEquals(Optional.empty(), cache.get(emptyResultStack, stack -> {
                calls.incrementAndGet();
                return Optional.empty();
            }));
            assertTrue(cache.isCached(emptyResultStack));
            assertEquals(Optional.empty(), cache.peek(emptyResultStack));
            assertEquals(Optional.empty(), cache.resolve(emptyResultStack, (stack, previous) -> {
                calls.incrementAndGet();
                return Optional.of("should-not-run");
            }));

            assertEquals(Optional.empty(), cache.get(nullResultStack, stack -> {
                calls.incrementAndGet();
                return null;
            }));
            assertTrue(cache.isCached(nullResultStack));
            assertEquals(Optional.empty(), cache.get(nullResultStack, stack -> {
                calls.incrementAndGet();
                return Optional.of("never");
            }));

            assertEquals(2, calls.get());
        }

        @Test
        @DisplayName("ignores null and ItemStack.EMPTY across all five lookup overloads")
        void ignoresNullAndEmptyStacksAcrossAllOverloads() {
            var cache = StackStateCache.<String>of();
            var calls = new AtomicInteger();

            for (ItemStack candidate : new ItemStack[]{null, ItemStack.EMPTY}) {
                assertEquals(Optional.empty(), cache.get(candidate, stack -> {
                    calls.incrementAndGet();
                    return Optional.of("v");
                }));
                assertEquals(Optional.empty(), cache.get(candidate, "ctx", (stack, context) -> {
                    calls.incrementAndGet();
                    return Optional.of("v");
                }));
                assertEquals(Optional.empty(), cache.get(candidate, () -> {
                    calls.incrementAndGet();
                    return Optional.of("v");
                }));
                assertEquals(Optional.empty(), cache.resolve(candidate, (stack, previous) -> {
                    calls.incrementAndGet();
                    return Optional.of("v");
                }));
                assertEquals(Optional.empty(), cache.resolve(candidate, "ctx", (stack, context, previous) -> {
                    calls.incrementAndGet();
                    return Optional.of("v");
                }));
                assertFalse(cache.isCached(candidate));
                assertEquals(Optional.empty(), cache.peek(candidate));
                assertDoesNotThrow(() -> cache.invalidate(candidate));
            }
            assertEquals(0, calls.get());
        }

        @Test
        @DisplayName("supports context and supplier overloads and scoped invalidation/clear")
        void supportsOverloadsAndInvalidation() {
            var cache = StackStateCache.<String>of();
            var calls = new AtomicInteger();
            ItemStack first = realStack("First");
            ItemStack second = realStack("Second");

            assertEquals(Optional.of("ctx-1"), cache.get(first, "ctx", (stack, context) -> Optional.of(context + "-" + calls.incrementAndGet())));
            assertEquals(Optional.of("ctx-1"), cache.get(first, "other", (stack, context) -> Optional.of(context + "-" + calls.incrementAndGet())));
            assertEquals(Optional.of("sup-2"), cache.get(second, () -> Optional.of("sup-" + calls.incrementAndGet())));
            assertEquals(Optional.of("sup-2"), cache.get(second, () -> Optional.of("sup-" + calls.incrementAndGet())));
            assertEquals(2, calls.get());

            cache.invalidate(first);
            assertFalse(cache.isCached(first));
            assertTrue(cache.isCached(second));
            assertEquals(Optional.of("sup-2"), cache.peek(second));

            cache.clear();
            assertFalse(cache.isCached(first));
            assertFalse(cache.isCached(second));
        }
    }

    @Nested
    @DisplayName("Generation strategies")
    class GenerationStrategies {
        @Test
        @DisplayName("produces identity-distinct Tokens with monotonic diagnostic ids")
        void tokenIdentityAndDiagnostics() {
            GenerationKeyed.Token firstInitial = GenerationKeyed.Token.initial();
            GenerationKeyed.Token secondInitial = GenerationKeyed.Token.initial();

            assertNotSame(firstInitial, secondInitial);
            assertNotEquals(firstInitial, secondInitial);
            assertEquals(0L, firstInitial.id());
            assertEquals("Generation#0", firstInitial.toString());

            GenerationKeyed.Token next = firstInitial.next();
            assertNotSame(firstInitial, next);
            assertEquals(1L, next.id());
            assertEquals("Generation#1", next.toString());

            GenerationKeyed.Counter counter = GenerationKeyed.counter();
            GenerationKeyed.Token initial = counter.getGeneration();
            GenerationKeyed.Token bumped = counter.bump();
            assertNotSame(initial, bumped);
            assertSame(bumped, counter.getGeneration());
            assertEquals(1L, bumped.id());
        }

        @Test
        @DisplayName("invalidates when GenerationKeyed counter bumps and short-circuits constant()")
        void counterAndConstantGenerations() {
            var counter = GenerationKeyed.counter();
            var constant = Generation.constant();
            var keyed = Generation.of(counter);

            assertSame(keyed, constant.and(keyed));
            assertSame(keyed, keyed.and(constant));
            assertTrue(constant.isCurrent(constant.capture()));

            var cache = StackStateCache.<Integer>of(counter);
            var calls = new AtomicInteger();
            ItemStack stack = realStack("Item");

            assertEquals(Optional.of(1), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));
            assertEquals(Optional.of(1), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));

            counter.bump();
            assertFalse(cache.isCached(stack));
            assertEquals(Optional.empty(), cache.peek(stack));
            assertEquals(Optional.of(2), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));
            assertEquals(2, calls.get());
        }

        @Test
        @DisplayName("tracks BooleanSupplier, equals-based value, identity-based ref, and custom Equivalence")
        void supportsBooleanValueIdentityAndCustomEquivalence() {
            var flag = new AtomicBoolean(false);
            var boolCache = StackStateCache.<Integer>of(Generation.of(flag::get));
            var boolCalls = new AtomicInteger();
            ItemStack stack = realStack("Item");
            assertEquals(Optional.of(1), boolCache.get(stack, itemStack -> Optional.of(boolCalls.incrementAndGet())));
            flag.set(true);
            assertEquals(Optional.of(2), boolCache.get(stack, itemStack -> Optional.of(boolCalls.incrementAndGet())));

            var valueRef = new AtomicReference<>(new String("abc"));
            var valueCache = StackStateCache.<Integer>of(Generation.ofValue(valueRef::get));
            var valueCalls = new AtomicInteger();
            assertEquals(Optional.of(1), valueCache.get(stack, itemStack -> Optional.of(valueCalls.incrementAndGet())));
            valueRef.set(new String("abc"));
            assertEquals(Optional.of(1), valueCache.get(stack, itemStack -> Optional.of(valueCalls.incrementAndGet())));
            valueRef.set(null);
            assertEquals(Optional.of(2), valueCache.get(stack, itemStack -> Optional.of(valueCalls.incrementAndGet())));
            valueRef.set("abc");
            assertEquals(Optional.of(3), valueCache.get(stack, itemStack -> Optional.of(valueCalls.incrementAndGet())));

            String refA = new String("abc");
            String refB = new String("abc");
            var idRef = new AtomicReference<>(refA);
            var idCache = StackStateCache.<Integer>of(Generation.ofIdentity(idRef::get));
            var idCalls = new AtomicInteger();
            assertEquals(Optional.of(1), idCache.get(stack, itemStack -> Optional.of(idCalls.incrementAndGet())));
            idRef.set(refB);
            assertEquals(Optional.of(2), idCache.get(stack, itemStack -> Optional.of(idCalls.incrementAndGet())));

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
            var eqRef = new AtomicReference<>("Alpha");
            var eqCache = StackStateCache.<Integer>of(Generation.of(eqRef::get, caseInsensitive));
            var eqCalls = new AtomicInteger();
            assertEquals(Optional.of(1), eqCache.get(stack, itemStack -> Optional.of(eqCalls.incrementAndGet())));
            eqRef.set("ALPHA");
            assertEquals(Optional.of(1), eqCache.get(stack, itemStack -> Optional.of(eqCalls.incrementAndGet())));
            eqRef.set("Beta");
            assertEquals(Optional.of(2), eqCache.get(stack, itemStack -> Optional.of(eqCalls.incrementAndGet())));
        }
    }

    @Nested
    @DisplayName("Composite generation flattening")
    class CompositeFlattening {
        @Test
        @DisplayName("flattens chained and balanced composites and rejects malformed stamps")
        void flattensChainedAndBalancedComposites() {
            var counterA = GenerationKeyed.counter();
            var counterB = GenerationKeyed.counter();
            var flag = new AtomicBoolean(false);
            var label = new AtomicReference<>("v1");

            // Balanced (a.and(b)).and(c.and(d)) exercises both first- and second-operand flattening branches.
            var left = Generation.of(counterA).and(counterB);
            var right = Generation.of(flag::get).and(Generation.ofValue(label::get));
            var balanced = left.and(right);

            Object captured = balanced.capture();
            assertInstanceOf(Object[].class, captured);
            assertEquals(4, ((Object[]) captured).length);
            assertTrue(balanced.isCurrent(captured));
            assertFalse(balanced.isCurrent("not-an-array"));
            assertFalse(balanced.isCurrent(new Object[3]));

            var cache = StackStateCache.<Integer>of(balanced);
            var calls = new AtomicInteger();
            ItemStack stack = realStack("Composite");

            assertEquals(Optional.of(1), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));
            assertEquals(Optional.of(1), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));

            counterA.bump();
            assertEquals(Optional.of(2), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));

            counterB.bump();
            assertEquals(Optional.of(3), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));

            flag.set(true);
            assertEquals(Optional.of(4), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));

            label.set("v2");
            assertEquals(Optional.of(5), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));
            assertEquals(5, calls.get());
        }
    }

    @Nested
    @DisplayName("Carry-forward revalidation and mid-resolve invalidation")
    class CarryForwardRevalidation {
        @Test
        @DisplayName("passes previous entry on generation bump and empty on first miss, empty cache, invalidate, or clear")
        void carriesForwardPreviousEntriesCorrectly() {
            var counter = GenerationKeyed.counter();
            var cache = StackStateCache.<String>of(counter);
            ItemStack stack = realStack("Order");
            List<Optional<String>> seen = new ArrayList<>();

            assertEquals(Optional.empty(), cache.resolve(stack, (itemStack, previous) -> {
                seen.add(previous);
                return Optional.empty();
            }));

            counter.bump();
            assertEquals(Optional.of("v1"), cache.resolve(stack, (itemStack, previous) -> {
                seen.add(previous);
                return Optional.of("v1");
            }));

            // Hit must not invoke resolver.
            assertEquals(Optional.of("v1"), cache.resolve(stack, (itemStack, previous) -> {
                seen.add(previous);
                return Optional.of("should-not-run");
            }));

            counter.bump();
            assertEquals(Optional.of("v2"), cache.resolve(stack, "ctx", (itemStack, context, previous) -> {
                seen.add(previous);
                return Optional.of("v2");
            }));

            cache.invalidate(stack);
            assertEquals(Optional.of("v3"), cache.resolve(stack, (itemStack, previous) -> {
                seen.add(previous);
                return Optional.of("v3");
            }));

            cache.clear();
            assertEquals(Optional.of("v4"), cache.resolve(stack, "ctx", (itemStack, context, previous) -> {
                seen.add(previous);
                return Optional.of("v4");
            }));

            assertEquals(
                    List.of(Optional.empty(), Optional.empty(), Optional.of("v1"), Optional.empty(), Optional.empty()),
                    seen);
        }

        @Test
        @DisplayName("captures stamp before resolver runs so a mid-resolve generation bump forces recomputation")
        void midResolveGenerationBumpRevalidatesNextCall() {
            var counter = GenerationKeyed.counter();
            var cache = StackStateCache.<String>of(counter);
            ItemStack stack = realStack("Race");
            var calls = new AtomicInteger();

            assertEquals(Optional.of("stale"), cache.resolve(stack, (itemStack, previous) -> {
                calls.incrementAndGet();
                counter.bump();
                return Optional.of("stale");
            }));

            assertFalse(cache.isCached(stack));
            assertEquals(Optional.of("fresh"), cache.resolve(stack, (itemStack, previous) -> {
                calls.incrementAndGet();
                assertEquals(Optional.of("stale"), previous);
                return Optional.of("fresh");
            }));
            assertEquals(2, calls.get());
        }
    }

    @Nested
    @DisplayName("Generation.memoize")
    class MemoizedSuppliers {
        @Test
        @DisplayName("returns exact cached instance on hits and recomputes when any composite generation advances")
        void memoizesAndInvalidatesOnCompositeChange() {
            var orders = GenerationKeyed.counter();
            var positions = GenerationKeyed.counter();
            var toggle = new AtomicBoolean(false);
            var calls = new AtomicInteger();

            var memoized = Generation.of(orders)
                    .and(positions)
                    .and(toggle::get)
                    .memoize(() -> List.of("v" + calls.incrementAndGet()));

            List<String> first = memoized.get();
            assertEquals(List.of("v1"), first);
            assertSame(first, memoized.get());
            assertEquals(1, calls.get());

            orders.bump();
            List<String> second = memoized.get();
            assertEquals(List.of("v2"), second);
            assertSame(second, memoized.get());

            positions.bump();
            assertEquals(List.of("v3"), memoized.get());

            toggle.set(true);
            assertEquals(List.of("v4"), memoized.get());
            assertEquals(4, calls.get());
        }

        @Test
        @DisplayName("captures stamp before compute so mid-compute bump revalidates next call and constant() runs once")
        void midComputeBumpAndConstantMemoize() {
            var counter = GenerationKeyed.counter();
            var calls = new AtomicInteger();
            var racing = Generation.of(counter).memoize(() -> {
                int n = calls.incrementAndGet();
                if (n == 1) counter.bump();
                return "run-" + n;
            });

            assertEquals("run-1", racing.get());
            assertEquals("run-2", racing.get());
            assertEquals("run-2", racing.get());
            assertEquals(2, calls.get());

            var constCalls = new AtomicInteger();
            var constantMemo = Generation.constant().memoize(() -> "once-" + constCalls.incrementAndGet());
            assertEquals("once-1", constantMemo.get());
            assertEquals("once-1", constantMemo.get());
            assertEquals(1, constCalls.get());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static ItemStack realStack(String name) {
        return ItemInfoFixtures.itemStack(name);
    }
}
