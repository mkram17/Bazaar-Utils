package com.github.mkram17.bazaarutils.utils.minecraft.item;

import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.core.GenerationKeyed;

import com.google.common.collect.MapMaker;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Optional;
import java.util.concurrent.ConcurrentMap;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Weak-keyed, reference-identity per-{@link ItemStack} memoization cache with optional
 * pull-only {@link Generation} invalidation and stale-entry carry-forward revalidation.
 *
 * <p>Caches both present and absent ({@link Optional#empty()}) resolutions so non-matching
 * stacks are not recomputed across repeated queries. {@code null} and empty stacks are never
 * cached and always resolve to {@link Optional#empty()}.
 */
@NullMarked
public final class StackStateCache<T> {
    @FunctionalInterface
    public interface Revalidator<C, T> {
        Optional<T> resolve(ItemStack stack, C context, Optional<T> previous);
    }

    private record Entry<T>(@Nullable Object stamp, Optional<T> value) {}

    private final Generation generation;
    private final ConcurrentMap<ItemStack, Entry<T>> cache = new MapMaker()
            .weakKeys()
            .concurrencyLevel(1)
            .makeMap();

    private StackStateCache(Generation generation) {
        this.generation = generation;
    }

    public static <T> StackStateCache<T> of() {
        return new StackStateCache<>(Generation.constant());
    }

    public static <T> StackStateCache<T> of(Generation generation) {
        return new StackStateCache<>(generation);
    }

    public static <T> StackStateCache<T> of(GenerationKeyed source) {
        return of(Generation.of(source));
    }

    public Optional<T> get(@Nullable ItemStack stack, Function<ItemStack, Optional<T>> resolver) {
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

    public <C> Optional<T> get(@Nullable ItemStack stack, C context, BiFunction<ItemStack, C, Optional<T>> resolver) {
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

    public Optional<T> get(@Nullable ItemStack stack, Supplier<Optional<T>> resolver) {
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

    public Optional<T> resolve(@Nullable ItemStack stack, BiFunction<ItemStack, Optional<T>, Optional<T>> resolver) {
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

    public <C> Optional<T> resolve(@Nullable ItemStack stack, C context, Revalidator<C, T> resolver) {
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

    public Optional<T> peek(@Nullable ItemStack stack) {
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

    private static <T> Optional<T> normalize(@Nullable Optional<T> value) {
        return value != null ? value : Optional.empty();
    }
}
