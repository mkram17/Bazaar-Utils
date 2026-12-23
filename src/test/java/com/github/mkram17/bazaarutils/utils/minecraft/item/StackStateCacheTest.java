package com.github.mkram17.bazaarutils.utils.minecraft.item;

import com.github.mkram17.bazaarutils.utils.GenerationKeyed;
import com.google.common.base.Equivalence;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StackStateCacheTest {
    @Test
    void memoizesByStackReferenceIdentity() {
        var cache = StackStateCache.<Integer>of();
        var calls = new AtomicInteger();

        var first = nonEmptyStack();
        var second = nonEmptyStack();

        assertEquals(Optional.of(1), cache.get(first, stack -> Optional.of(calls.incrementAndGet())));
        assertEquals(Optional.of(1), cache.get(first, stack -> Optional.of(calls.incrementAndGet())));
        assertEquals(Optional.of(2), cache.get(second, stack -> Optional.of(calls.incrementAndGet())));
        assertEquals(Optional.of(1), cache.peek(first));
        assertEquals(Optional.of(2), cache.peek(second));
        assertEquals(2, calls.get());
    }

    @Test
    void negativeCachesEmptyResults() {
        var cache = StackStateCache.<String>of();
        var calls = new AtomicInteger();
        var stack = nonEmptyStack();

        assertEquals(Optional.empty(), cache.get(stack, itemStack -> {
            calls.incrementAndGet();
            return Optional.empty();
        }));
        assertTrue(cache.isCached(stack));
        assertEquals(Optional.empty(), cache.peek(stack));

        assertEquals(Optional.empty(), cache.get(stack, itemStack -> {
            calls.incrementAndGet();
            return Optional.of("should-not-run");
        }));
        assertEquals(1, calls.get());
    }

    @Test
    void ignoresNullAndEmptyStacks() {
        var cache = StackStateCache.<String>of();
        var calls = new AtomicInteger();

        assertEquals(Optional.empty(), cache.get(null, itemStack -> {
            calls.incrementAndGet();
            return Optional.of("value");
        }));
        assertEquals(Optional.empty(), cache.get(ItemStack.EMPTY, stack -> {
            calls.incrementAndGet();
            return Optional.of("value");
        }));
        assertFalse(cache.isCached(null));
        assertFalse(cache.isCached(ItemStack.EMPTY));
        assertEquals(Optional.empty(), cache.peek(null));
        assertEquals(Optional.empty(), cache.peek(ItemStack.EMPTY));
        assertDoesNotThrow(() -> cache.invalidate(null));
        assertDoesNotThrow(() -> cache.invalidate(ItemStack.EMPTY));
        assertEquals(0, calls.get());
    }

    @Test
    void supportsContextAndSupplierOverloads() {
        var cache = StackStateCache.<String>of();
        var calls = new AtomicInteger();
        var first = nonEmptyStack();
        var second = nonEmptyStack();

        assertEquals(Optional.of("ctx-1"), cache.get(first, "ctx", (stack, context) -> Optional.of(context + "-" + calls.incrementAndGet())));
        assertEquals(Optional.of("ctx-1"), cache.get(first, "other", (stack, context) -> Optional.of(context + "-" + calls.incrementAndGet())));

        assertEquals(Optional.of("sup-2"), cache.get(second, () -> Optional.of("sup-" + calls.incrementAndGet())));
        assertEquals(Optional.of("sup-2"), cache.get(second, () -> Optional.of("sup-" + calls.incrementAndGet())));
        assertEquals(2, calls.get());
    }

    @Test
    void tokenIdentityAndDiagnostics() {
        GenerationKeyed.Token firstInitial = GenerationKeyed.Token.initial();
        GenerationKeyed.Token secondInitial = GenerationKeyed.Token.initial();

        assertNotSame(firstInitial, secondInitial);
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
    void invalidatesWhenGenerationKeyedCounterBumps() {
        GenerationKeyed.Counter counter = GenerationKeyed.counter();
        var cache = StackStateCache.<Long>of(counter);
        var calls = new AtomicInteger();
        var stack = nonEmptyStack();

        assertEquals(Optional.of(1L), cache.get(stack, itemStack -> Optional.of((long) calls.incrementAndGet())));
        assertEquals(Optional.of(1L), cache.get(stack, itemStack -> Optional.of((long) calls.incrementAndGet())));

        counter.bump();
        assertFalse(cache.isCached(stack));
        assertEquals(Optional.empty(), cache.peek(stack));

        assertEquals(Optional.of(2L), cache.get(stack, itemStack -> Optional.of((long) calls.incrementAndGet())));
        assertTrue(cache.isCached(stack));
        assertEquals(2, calls.get());
    }

    @Test
    void constantGenerationShortCircuitsComposition() {
        var counter = GenerationKeyed.counter();
        var constant = StackStateCache.Generation.constant();
        var keyed = StackStateCache.Generation.of(counter);

        assertSame(keyed, constant.and(keyed));
        assertSame(keyed, keyed.and(constant));
        assertTrue(constant.isCurrent(constant.capture()));

        var cache = StackStateCache.<Integer>of(constant);
        var calls = new AtomicInteger();
        var stack = nonEmptyStack();

        assertEquals(Optional.of(1), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));
        assertEquals(Optional.of(1), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));
        assertEquals(1, calls.get());
    }

    @Test
    void booleanGenerationInvalidatesOnFlip() {
        var flag = new AtomicBoolean(false);
        var cache = StackStateCache.<Integer>of(StackStateCache.Generation.of(flag::get));
        var calls = new AtomicInteger();
        var stack = nonEmptyStack();

        assertEquals(Optional.of(1), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));
        assertEquals(Optional.of(1), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));

        flag.set(true);
        assertFalse(cache.isCached(stack));
        assertEquals(Optional.of(2), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));
        assertEquals(Optional.of(2), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));
        assertEquals(2, calls.get());
    }

    @Test
    void valueGenerationUsesEqualsAndHandlesNulls() {
        var token = new AtomicReference<>(new String("abc"));
        var cache = StackStateCache.<Integer>of(StackStateCache.Generation.ofValue(token::get));
        var calls = new AtomicInteger();
        var stack = nonEmptyStack();

        assertEquals(Optional.of(1), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));
        token.set(new String("abc"));
        assertEquals(Optional.of(1), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));

        token.set("def");
        assertEquals(Optional.of(2), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));

        token.set(null);
        assertEquals(Optional.of(3), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));
        assertEquals(Optional.of(3), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));

        token.set("abc");
        assertEquals(Optional.of(4), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));
        assertEquals(4, calls.get());
    }

    @Test
    void identityGenerationUsesReferenceEqualityAndHandlesNulls() {
        var firstRef = new String("abc");
        var secondRef = new String("abc");
        var token = new AtomicReference<>(firstRef);
        var cache = StackStateCache.<Integer>of(StackStateCache.Generation.ofIdentity(token::get));
        var calls = new AtomicInteger();
        var stack = nonEmptyStack();

        assertEquals(Optional.of(1), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));
        token.set(firstRef);
        assertEquals(Optional.of(1), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));

        token.set(secondRef);
        assertEquals(Optional.of(2), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));

        token.set(null);
        assertEquals(Optional.of(3), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));
        assertEquals(Optional.of(3), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));
        assertEquals(3, calls.get());
    }

    @Test
    void customEquivalenceGenerationWorks() {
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

        var token = new AtomicReference<>("Alpha");
        var cache = StackStateCache.<Integer>of(StackStateCache.Generation.of(token::get, caseInsensitive));
        var calls = new AtomicInteger();
        var stack = nonEmptyStack();

        assertEquals(Optional.of(1), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));
        token.set("ALPHA");
        assertEquals(Optional.of(1), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));

        token.set("Beta");
        assertEquals(Optional.of(2), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));
        assertEquals(2, calls.get());
    }

    @Test
    void compositeGenerationInvalidatesWhenAnyFactorChanges() {
        var counter = GenerationKeyed.counter();
        var flag = new AtomicBoolean(false);
        var label = new AtomicReference<>("v1");

        var generation = StackStateCache.Generation.of(counter)
                .and(flag::get)
                .and(StackStateCache.Generation.ofValue(label::get));

        var cache = StackStateCache.<Integer>of(generation);
        var calls = new AtomicInteger();
        var stack = nonEmptyStack();

        assertEquals(Optional.of(1), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));
        assertEquals(Optional.of(1), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));

        counter.bump();
        assertEquals(Optional.of(2), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));

        flag.set(true);
        assertEquals(Optional.of(3), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));

        label.set("v2");
        assertEquals(Optional.of(4), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));
        assertEquals(Optional.of(4), cache.get(stack, itemStack -> Optional.of(calls.incrementAndGet())));
        assertEquals(4, calls.get());
    }

    @Test
    void resolvePassesPreviousOnGenerationChangeAndEmptyAfterInvalidateOrClear() {
        var counter = GenerationKeyed.counter();
        var cache = StackStateCache.<String>of(counter);
        var stack = nonEmptyStack();
        List<Optional<String>> seen = new ArrayList<>();

        assertEquals(Optional.of("v1"), cache.resolve(stack, (itemStack, previous) -> {
            seen.add(previous);
            return Optional.of("v1");
        }));

        // Hit should not invoke resolver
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
                List.of(Optional.empty(), Optional.of("v1"), Optional.empty(), Optional.empty()),
                seen);
    }

    @Test
    void invalidateOnlyEvictsTargetAndClearEvictsAll() {
        var cache = StackStateCache.<String>of();
        var first = nonEmptyStack();
        var second = nonEmptyStack();

        cache.get(first, stack -> Optional.of("a"));
        cache.get(second, stack -> Optional.of("b"));

        cache.invalidate(first);
        assertFalse(cache.isCached(first));
        assertTrue(cache.isCached(second));
        assertEquals(Optional.of("b"), cache.peek(second));

        cache.clear();
        assertFalse(cache.isCached(first));
        assertFalse(cache.isCached(second));
    }

    @Test
    void nullReturningResolverIsNormalizedToEmptyAndCached() {
        var cache = StackStateCache.<String>of();
        var calls = new AtomicInteger();
        var stack = nonEmptyStack();

        assertEquals(Optional.empty(), cache.get(stack, itemStack -> {
            calls.incrementAndGet();
            return null;
        }));
        assertTrue(cache.isCached(stack));
        assertEquals(Optional.empty(), cache.peek(stack));

        assertEquals(Optional.empty(), cache.get(stack, itemStack -> {
            calls.incrementAndGet();
            return Optional.of("never");
        }));
        assertEquals(1, calls.get());
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static ItemStack nonEmptyStack() {
        ItemStack stack = mock(ItemStack.class);
        when(stack.isEmpty()).thenReturn(false);
        return stack;
    }
}
