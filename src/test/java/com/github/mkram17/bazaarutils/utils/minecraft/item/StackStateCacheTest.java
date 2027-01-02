package com.github.mkram17.bazaarutils.utils.minecraft.item;

import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;

import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("StackStateCache — Generation-backed memoization")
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
    @DisplayName("Generation invalidation and carry-forward revalidation")
    class GenerationInvalidation {
        @Test
        @DisplayName("recomputes when Generation advances and stays cached while current")
        void invalidatesWhenGenerationChanges() {
            GenerationKeyed.Counter counter = GenerationKeyed.counter();
            var cache = StackStateCache.<String>of(counter);
            var calls = new AtomicInteger();
            ItemStack stack = realStack("Generated");

            assertEquals(Optional.of("v1"), cache.get(stack, itemStack -> Optional.of("v" + calls.incrementAndGet())));
            assertTrue(cache.isCached(stack));
            assertEquals(Optional.of("v1"), cache.get(stack, itemStack -> Optional.of("v" + calls.incrementAndGet())));
            assertEquals(1, calls.get());

            counter.bump();
            assertFalse(cache.isCached(stack));
            assertEquals(Optional.empty(), cache.peek(stack));
            assertEquals(Optional.of("v2"), cache.get(stack, itemStack -> Optional.of("v" + calls.incrementAndGet())));
            assertEquals(2, calls.get());
        }

        @Test
        @DisplayName("passes previous entry on generation change and empty on first miss, empty cache, invalidate, or clear")
        void carriesForwardPreviousEntriesCorrectly() {
            GenerationKeyed.Counter counter = GenerationKeyed.counter();
            var cache = StackStateCache.<String>of(Generation.of(counter));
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
        @DisplayName("revalidates on next lookup when Generation bumps during resolve")
        void revalidatesAfterMidResolveGenerationBump() {
            GenerationKeyed.Counter counter = GenerationKeyed.counter();
            var cache = StackStateCache.<String>of(counter);
            ItemStack stack = realStack("MidResolve");
            var calls = new AtomicInteger();

            assertEquals(Optional.of("v1"), cache.resolve(stack, (itemStack, previous) -> {
                int run = calls.incrementAndGet();
                if (run == 1) {
                    counter.bump();
                }

                return Optional.of("v" + run);
            }));
            assertEquals(1, calls.get());

            // Stamp captured before run 1 is stale after mid-resolve bump -> recomputes with previous="v1".
            List<Optional<String>> seenPrev = new ArrayList<>();
            assertEquals(Optional.of("v2"), cache.resolve(stack, (itemStack, previous) -> {
                seenPrev.add(previous);
                return Optional.of("v" + calls.incrementAndGet());
            }));
            assertEquals(List.of(Optional.of("v1")), seenPrev);
            assertEquals(2, calls.get());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static ItemStack realStack(String name) {
        return ItemInfoFixtures.itemStack(name);
    }
}
