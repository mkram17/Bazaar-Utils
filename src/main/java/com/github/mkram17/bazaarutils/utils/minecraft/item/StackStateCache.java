package com.github.mkram17.bazaarutils.utils.minecraft.item;

import com.github.mkram17.bazaarutils.utils.GenerationKeyed;
import com.google.common.base.Equivalence;
import com.google.common.collect.MapMaker;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.concurrent.ConcurrentMap;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Weak-keyed, reference-identity per-{@link ItemStack} memoization cache with optional
 * generation-based invalidation and stale-entry carry-forward revalidation.
 *
 * <p>Caches both present and absent ({@link Optional#empty()}) resolutions so non-matching
 * stacks are not recomputed across repeated queries. {@code null} and empty stacks are never
 * cached and always resolve to {@link Optional#empty()}.
 */
public final class StackStateCache<T> {
    /**
     * Composable invalidation token captured on cache miss and checked with zero allocation
     * on cache hits.
     */
    public interface Generation {
        /** Captures the current generation stamp. Invoked only on miss or recomputation. */
        @Nullable Object capture();

        /** Returns {@code true} if {@code captured} still matches the current generation. */
        boolean isCurrent(@Nullable Object captured);

        static @NotNull Generation constant() {
            return ConstantGeneration.INSTANCE;
        }

        static @NotNull Generation of(@NotNull GenerationKeyed source) {
            return new Generation() {
                @Override
                public @NotNull Object capture() {
                    return source.getGeneration();
                }

                @Override
                public boolean isCurrent(@Nullable Object captured) {
                    return captured == source.getGeneration();
                }
            };
        }

        static @NotNull Generation of(@NotNull BooleanSupplier source) {
            return new Generation() {
                @Override
                public @NotNull Object capture() {
                    return source.getAsBoolean();
                }

                @Override
                public boolean isCurrent(@Nullable Object captured) {
                    return captured instanceof Boolean value && value.booleanValue() == source.getAsBoolean();
                }
            };
        }

        static <V> @NotNull Generation of(@NotNull Supplier<V> source, @NotNull Equivalence<? super V> equivalence) {
            return new Generation() {
                @Override
                public @Nullable Object capture() {
                    return source.get();
                }

                @Override
                @SuppressWarnings("unchecked")
                public boolean isCurrent(@Nullable Object captured) {
                    return equivalence.equivalent((V) captured, source.get());
                }
            };
        }

        static @NotNull Generation ofValue(@NotNull Supplier<?> source) {
            return of(source, Equivalence.equals());
        }

        static @NotNull Generation ofIdentity(@NotNull Supplier<?> source) {
            return of(source, Equivalence.identity());
        }

        default @NotNull Generation and(@NotNull Generation other) {
            if (this == ConstantGeneration.INSTANCE) return other;
            if (other == ConstantGeneration.INSTANCE) return this;
            return CompositeGeneration.combine(this, other);
        }

        default @NotNull Generation and(@NotNull GenerationKeyed other) {
            return and(of(other));
        }

        default @NotNull Generation and(@NotNull BooleanSupplier other) {
            return and(of(other));
        }
    }

    @FunctionalInterface
    public interface Revalidator<C, T> {
        Optional<T> resolve(@NotNull ItemStack stack, @NotNull C context, @NotNull Optional<T> previous);
    }

    private static final class ConstantGeneration implements Generation {
        static final ConstantGeneration INSTANCE = new ConstantGeneration();

        private ConstantGeneration() {}

        @Override
        public @Nullable Object capture() {
            return null;
        }

        @Override
        public boolean isCurrent(@Nullable Object captured) {
            return true;
        }
    }

    private static final class CompositeGeneration implements Generation {
        private final Generation[] parts;

        private CompositeGeneration(Generation[] parts) {
            this.parts = parts;
        }

        static @NotNull Generation combine(@NotNull Generation first, @NotNull Generation second) {
            int firstLen = first instanceof CompositeGeneration c ? c.parts.length : 1;
            int secondLen = second instanceof CompositeGeneration c ? c.parts.length : 1;
            Generation[] combined = new Generation[firstLen + secondLen];

            if (first instanceof CompositeGeneration c) {
                System.arraycopy(c.parts, 0, combined, 0, firstLen);
            } else {
                combined[0] = first;
            }

            if (second instanceof CompositeGeneration c) {
                System.arraycopy(c.parts, 0, combined, firstLen, secondLen);
            } else {
                combined[firstLen] = second;
            }

            return new CompositeGeneration(combined);
        }

        @Override
        public @NotNull Object capture() {
            Object[] stamps = new Object[parts.length];
            for (int i = 0; i < parts.length; i++) {
                stamps[i] = parts[i].capture();
            }
            return stamps;
        }

        @Override
        public boolean isCurrent(@Nullable Object captured) {
            if (!(captured instanceof Object[] stamps) || stamps.length != parts.length) {
                return false;
            }
            for (int i = 0; i < parts.length; i++) {
                if (!parts[i].isCurrent(stamps[i])) {
                    return false;
                }
            }
            return true;
        }
    }

    private record Entry<T>(@Nullable Object stamp, @NotNull Optional<T> value) {}

    private final Generation generation;
    private final ConcurrentMap<ItemStack, Entry<T>> cache = new MapMaker()
            .weakKeys()
            .concurrencyLevel(1)
            .makeMap();

    private StackStateCache(@NotNull Generation generation) {
        this.generation = generation;
    }

    public static <T> @NotNull StackStateCache<T> of() {
        return new StackStateCache<>(Generation.constant());
    }

    public static <T> @NotNull StackStateCache<T> of(@NotNull Generation generation) {
        return new StackStateCache<>(generation);
    }

    public static <T> @NotNull StackStateCache<T> of(@NotNull GenerationKeyed source) {
        return of(Generation.of(source));
    }

    public @NotNull Optional<T> get(@Nullable ItemStack stack, @NotNull Function<ItemStack, Optional<T>> resolver) {
        if (stack == null || stack.isEmpty()) return Optional.empty();

        Entry<T> cached = cache.get(stack);
        if (cached != null && generation.isCurrent(cached.stamp())) {
            return cached.value();
        }

        Object stamp = generation.capture();
        Optional<T> resolved = normalize(resolver.apply(stack));
        cache.put(stack, new Entry<>(stamp, resolved));
        return resolved;
    }

    public <C> @NotNull Optional<T> get(@Nullable ItemStack stack, @NotNull C context, @NotNull BiFunction<ItemStack, C, Optional<T>> resolver) {
        if (stack == null || stack.isEmpty()) return Optional.empty();

        Entry<T> cached = cache.get(stack);
        if (cached != null && generation.isCurrent(cached.stamp())) {
            return cached.value();
        }

        Object stamp = generation.capture();
        Optional<T> resolved = normalize(resolver.apply(stack, context));
        cache.put(stack, new Entry<>(stamp, resolved));
        return resolved;
    }

    public @NotNull Optional<T> get(@Nullable ItemStack stack, @NotNull Supplier<Optional<T>> resolver) {
        if (stack == null || stack.isEmpty()) return Optional.empty();

        Entry<T> cached = cache.get(stack);
        if (cached != null && generation.isCurrent(cached.stamp())) {
            return cached.value();
        }

        Object stamp = generation.capture();
        Optional<T> resolved = normalize(resolver.get());
        cache.put(stack, new Entry<>(stamp, resolved));
        return resolved;
    }

    public @NotNull Optional<T> resolve(@Nullable ItemStack stack, @NotNull BiFunction<ItemStack, Optional<T>, Optional<T>> resolver) {
        if (stack == null || stack.isEmpty()) return Optional.empty();

        Entry<T> cached = cache.get(stack);
        if (cached != null && generation.isCurrent(cached.stamp())) {
            return cached.value();
        }

        Optional<T> previous = cached != null ? cached.value() : Optional.empty();
        Object stamp = generation.capture();
        Optional<T> resolved = normalize(resolver.apply(stack, previous));
        cache.put(stack, new Entry<>(stamp, resolved));
        return resolved;
    }

    public <C> @NotNull Optional<T> resolve(@Nullable ItemStack stack, @NotNull C context, @NotNull Revalidator<C, T> resolver) {
        if (stack == null || stack.isEmpty()) return Optional.empty();

        Entry<T> cached = cache.get(stack);
        if (cached != null && generation.isCurrent(cached.stamp())) {
            return cached.value();
        }

        Optional<T> previous = cached != null ? cached.value() : Optional.empty();
        Object stamp = generation.capture();
        Optional<T> resolved = normalize(resolver.resolve(stack, context, previous));
        cache.put(stack, new Entry<>(stamp, resolved));
        return resolved;
    }

    public @NotNull Optional<T> peek(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) return Optional.empty();

        Entry<T> cached = cache.get(stack);
        return cached != null && generation.isCurrent(cached.stamp())
                ? cached.value()
                : Optional.empty();
    }

    public boolean isCached(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;

        Entry<T> cached = cache.get(stack);
        return cached != null && generation.isCurrent(cached.stamp());
    }

    public void invalidate(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) return;

        cache.remove(stack);
    }

    public void clear() {
        cache.clear();
    }

    private static <T> @NotNull Optional<T> normalize(@Nullable Optional<T> value) {
        return value != null ? value : Optional.empty();
    }
}
