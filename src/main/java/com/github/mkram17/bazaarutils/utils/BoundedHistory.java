package com.github.mkram17.bazaarutils.utils;

import org.jetbrains.annotations.NotNull;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SequencedMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

/**
 * Thread-safe newest-first bounded history ring backed by an {@link ArrayDeque}.
 * Use {@link #keyed(int, Function)} for O(1) keyed lookup, update, and eviction via {@link LinkedHashMap}.
 */
public final class BoundedHistory<T> {
    private final int capacity;
    private final @NotNull ArrayDeque<T> entries;

    public BoundedHistory(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("BoundedHistory capacity must be positive: " + capacity);
        }
        this.capacity = capacity;
        this.entries = new ArrayDeque<>(capacity);
    }

    public static <K, T> @NotNull Keyed<K, T> keyed(int capacity, @NotNull Function<T, K> keyExtractor) {
        return new Keyed<>(capacity, keyExtractor);
    }

    public int capacity() {
        return capacity;
    }

    /** Prepends {@code entry} as the newest entry, evicting the oldest if at capacity. */
    public synchronized void record(@NotNull T entry) {
        if (entries.size() >= capacity) {
            entries.removeLast();
        }

        entries.addFirst(entry);
    }

    /**
     * Replaces the newest entry matching {@code predicate} with the result of {@code updater}.
     *
     * @return {@code true} if a matching entry was found and updated
     */
    public synchronized boolean updateFirst(@NotNull Predicate<T> predicate, @NotNull UnaryOperator<T> updater) {
        List<T> snapshot = null;
        int index = 0;

        for (T entry : entries) {
            if (predicate.test(entry)) {
                snapshot = new ArrayList<>(entries);
                snapshot.set(index, updater.apply(entry));
                break;
            }
            index++;
        }

        if (snapshot == null) {
            return false;
        }

        entries.clear();
        entries.addAll(snapshot);
        return true;
    }

    /** Returns the newest entry matching {@code predicate}, or empty if none match. */
    public synchronized @NotNull Optional<T> findFirst(@NotNull Predicate<T> predicate) {
        for (T entry : entries) {
            if (predicate.test(entry)) {
                return Optional.of(entry);
            }
        }

        return Optional.empty();
    }

    /** Returns an immutable newest-to-oldest snapshot of all recorded entries. */
    public synchronized @NotNull List<T> snapshot() {
        return List.copyOf(entries);
    }

    /** Returns the most recently recorded entry, or empty if empty. */
    public synchronized @NotNull Optional<T> latest() {
        return Optional.ofNullable(entries.peekFirst());
    }

    public synchronized int size() {
        return entries.size();
    }

    public synchronized boolean isEmpty() {
        return entries.isEmpty();
    }

    public @NotNull Stream<T> stream() {
        return snapshot().stream();
    }

    public synchronized void clear() {
        entries.clear();
    }

    /** Returns a read-only view backed by this history ring. */
    public @NotNull View<T> readOnly() {
        return new ReadOnlyView<>(this);
    }

    /** Read-only view of a {@link BoundedHistory}. */
    public interface View<T> {
        int capacity();

        int size();

        default boolean isEmpty() {
            return size() == 0;
        }

        @NotNull Optional<T> latest();

        @NotNull List<T> snapshot();

        default @NotNull Stream<T> stream() {
            return snapshot().stream();
        }

        @NotNull Optional<T> findFirst(@NotNull Predicate<T> predicate);
    }

    /** Read-only view of a {@link Keyed} bounded history. */
    public interface KeyedView<K, T> extends View<T> {
        @NotNull Optional<T> find(@NotNull K key);

        @NotNull K keyOf(@NotNull T entry);
    }

    /**
     * Thread-safe, key-indexed bounded history backed by a {@link LinkedHashMap}
     * ({@link SequencedMap}) for O(1) lookup, update, latest, and eldest eviction.
     * Iteration order is oldest → newest internally; {@link #snapshot()} returns newest → oldest.
     */
    public static final class Keyed<K, T> {
        private final int capacity;
        private final @NotNull Function<T, K> keyExtractor;
        private final @NotNull LinkedHashMap<K, T> entries;

        public Keyed(int capacity, @NotNull Function<T, K> keyExtractor) {
            if (capacity <= 0) {
                throw new IllegalArgumentException("BoundedHistory capacity must be positive: " + capacity);
            }
            this.capacity = capacity;
            this.keyExtractor = keyExtractor;
            this.entries = new LinkedHashMap<>(capacity + 1, 0.75f, false);
        }

        public int capacity() {
            return capacity;
        }

        public synchronized int size() {
            return entries.size();
        }

        public synchronized boolean isEmpty() {
            return entries.isEmpty();
        }

        public @NotNull Stream<T> stream() {
            return snapshot().stream();
        }

        public synchronized void record(@NotNull T entry) {
            K key = keyOf(entry);
            entries.remove(key);
            entries.putLast(key, entry);
            while (entries.size() > capacity) {
                entries.pollFirstEntry();
            }
        }

        public synchronized boolean update(@NotNull K key, @NotNull UnaryOperator<T> updater) {
            boolean[] updated = {false};
            entries.computeIfPresent(key, (ignoredKey, existing) -> {
                updated[0] = true;
                return updater.apply(existing);
            });
            return updated[0];
        }

        public synchronized boolean updateFirst(@NotNull Predicate<T> predicate, @NotNull UnaryOperator<T> updater) {
            for (Map.Entry<K, T> entry : entries.reversed().entrySet()) {
                T value = entry.getValue();
                if (predicate.test(value)) {
                    entries.put(entry.getKey(), updater.apply(value));
                    return true;
                }
            }
            return false;
        }

        public synchronized @NotNull Optional<T> find(@NotNull K key) {
            return Optional.ofNullable(entries.get(key));
        }

        public synchronized @NotNull Optional<T> findFirst(@NotNull Predicate<T> predicate) {
            for (T value : entries.reversed().values()) {
                if (predicate.test(value)) {
                    return Optional.of(value);
                }
            }
            return Optional.empty();
        }

        public @NotNull K keyOf(@NotNull T entry) {
            return keyExtractor.apply(entry);
        }

        public synchronized @NotNull List<T> snapshot() {
            return List.copyOf(entries.reversed().values());
        }

        public synchronized @NotNull Optional<T> latest() {
            var last = entries.lastEntry();
            return last == null ? Optional.empty() : Optional.of(last.getValue());
        }

        public synchronized void clear() {
            entries.clear();
        }

        /** Returns a read-only keyed view backed by this history ring. */
        public @NotNull KeyedView<K, T> readOnly() {
            return new ReadOnlyKeyedView<>(this);
        }
    }

    private static final class ReadOnlyView<T> implements View<T> {
        private final @NotNull BoundedHistory<T> delegate;

        private ReadOnlyView(@NotNull BoundedHistory<T> delegate) {
            this.delegate = delegate;
        }

        @Override
        public int capacity() {
            return delegate.capacity();
        }

        @Override
        public int size() {
            return delegate.size();
        }

        @Override
        public @NotNull Optional<T> latest() {
            return delegate.latest();
        }

        @Override
        public @NotNull List<T> snapshot() {
            return delegate.snapshot();
        }

        @Override
        public @NotNull Optional<T> findFirst(@NotNull Predicate<T> predicate) {
            return delegate.findFirst(predicate);
        }
    }

    private static final class ReadOnlyKeyedView<K, T> implements KeyedView<K, T> {
        private final @NotNull Keyed<K, T> delegate;

        private ReadOnlyKeyedView(@NotNull Keyed<K, T> delegate) {
            this.delegate = delegate;
        }

        @Override
        public int capacity() {
            return delegate.capacity();
        }

        @Override
        public int size() {
            return delegate.size();
        }

        @Override
        public @NotNull Optional<T> latest() {
            return delegate.latest();
        }

        @Override
        public @NotNull List<T> snapshot() {
            return delegate.snapshot();
        }

        @Override
        public @NotNull Optional<T> findFirst(@NotNull Predicate<T> predicate) {
            return delegate.findFirst(predicate);
        }

        @Override
        public @NotNull Optional<T> find(@NotNull K key) {
            return delegate.find(key);
        }

        @Override
        public @NotNull K keyOf(@NotNull T entry) {
            return delegate.keyOf(entry);
        }
    }
}
