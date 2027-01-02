package com.github.mkram17.bazaarutils.core;

import com.google.common.base.Equivalence;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Composable pull-only invalidation stamp captured on cache miss and checked with zero allocation
 * on cache hits.
 *
 * <p>Strictly pull-based for hot-loop render memoization; retained UI reconciliation runs on
 * {@code BazaarUtils.EVENT_BUS} and direct {@code refresh(...)} calls instead.
 */
@NullMarked
public interface Generation {
    /** Captures the current generation stamp. Invoked only on miss or recomputation. */
    @Nullable Object capture();

    /** Returns {@code true} if {@code captured} still matches the current generation. */
    boolean isCurrent(@Nullable Object captured);

    static Generation constant() {
        return ConstantGeneration.INSTANCE;
    }

    static Generation of(GenerationKeyed source) {
        return new Generation() {
            @Override
            public Object capture() {
                return source.getGeneration();
            }

            @Override
            public boolean isCurrent(@Nullable Object captured) {
                return captured == source.getGeneration();
            }
        };
    }

    static Generation of(BooleanSupplier source) {
        return new Generation() {
            @Override
            public Object capture() {
                return source.getAsBoolean();
            }

            @Override
            public boolean isCurrent(@Nullable Object captured) {
                return captured instanceof Boolean value && value == source.getAsBoolean();
            }
        };
    }

    static Generation of(LongSupplier source) {
        return new Generation() {
            @Override
            public Object capture() {
                return source.getAsLong();
            }

            @Override
            public boolean isCurrent(@Nullable Object captured) {
                return captured instanceof Long value && value == source.getAsLong();
            }
        };
    }

    static <V extends @Nullable Object> Generation of(Supplier<V> source, Equivalence<? super V> equivalence) {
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

    static Generation ofValue(Supplier<@Nullable ?> source) {
        return of(source, Equivalence.equals());
    }

    static Generation ofIdentity(Supplier<@Nullable ?> source) {
        return of(source, Equivalence.identity());
    }

    default Generation and(Generation other) {
        if (this == ConstantGeneration.INSTANCE) return other;
        if (other == ConstantGeneration.INSTANCE) return this;

        return CompositeGeneration.combine(this, other);
    }

    default Generation and(GenerationKeyed other) {
        return and(of(other));
    }

    default Generation and(BooleanSupplier other) {
        return and(of(other));
    }

    default Generation and(LongSupplier other) {
        return and(of(other));
    }

    /**
     * Returns a single-value memoizing {@link Supplier} backed by this generation.
     *
     * <p>Cache hits perform zero allocations and return the exact cached instance. Captures the
     * generation stamp <em>before</em> invoking {@code supplier} so a mid-compute bump forces
     * revalidation on the next call.
     */
    default <T extends @Nullable Object> Supplier<T> memoize(Supplier<T> supplier) {
        return new MemoizedSupplier<>(this, supplier);
    }
}

@NullMarked
final class ConstantGeneration implements Generation {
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

@NullMarked
final class CompositeGeneration implements Generation {
    private final Generation[] parts;

    private CompositeGeneration(Generation[] parts) {
        this.parts = parts;
    }

    static Generation combine(Generation first, Generation second) {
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
    public Object capture() {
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

@NullMarked
final class MemoizedSupplier<T extends @Nullable Object> implements Supplier<T> {
    private static final Object UNSET = new Object();

    private final Generation generation;
    private final Supplier<T> supplier;
    private @Nullable Object stamp = UNSET;
    private @Nullable T value;

    MemoizedSupplier(Generation generation, Supplier<T> supplier) {
        this.generation = generation;
        this.supplier = supplier;
    }

    @Override
    @SuppressWarnings({"unchecked", "NullAway"})
    public T get() {
        if (stamp != UNSET && generation.isCurrent(stamp)) {
            return (T) value;
        }

        Object nextStamp = generation.capture();
        T computed = supplier.get();
        this.stamp = nextStamp;
        this.value = computed;

        return computed;
    }
}
