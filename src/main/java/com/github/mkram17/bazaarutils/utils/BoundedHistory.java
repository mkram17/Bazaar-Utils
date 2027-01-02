package com.github.mkram17.bazaarutils.utils;

import org.jspecify.annotations.NullMarked;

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
@NullMarked
public final class BoundedHistory<T> {
    private final int capacity;
    private final ArrayDeque<T> entries;

    public BoundedHistory(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("BoundedHistory capacity must be positive: " + capacity);
        }

        this.capacity = capacity;
        this.entries = new ArrayDeque<>(capacity);
    }

    public static <K, T> Keyed<K, T> keyed(int capacity, Function<T, K> keyExtractor) {
        return new Keyed<>(capacity, keyExtractor);
    }

    public int capacity() {
        return capacity;
    }

    /** Prepends {@code entry} as the newest entry, evicting the oldest if at capacity. */
    public synchronized void record(T entry) {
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
    public synchronized boolean updateFirst(Predicate<T> predicate, UnaryOperator<T> updater) {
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
    public synchronized Optional<T> findFirst(Predicate<T> predicate) {
        for (T entry : entries) {
            if (predicate.test(entry)) {
                return Optional.of(entry);
            }
        }

        return Optional.empty();
    }

    /** Returns an immutable newest-to-oldest snapshot of all recorded entries. */
    public synchronized List<T> snapshot() {
        return List.copyOf(entries);
    }

    /** Returns the most recently recorded entry, or empty if empty. */
    public synchronized Optional<T> latest() {
        return Optional.ofNullable(entries.peekFirst());
    }

    public synchronized int size() {
        return entries.size();
    }

    public synchronized boolean isEmpty() {
        return entries.isEmpty();
    }

    public Stream<T> stream() {
        return snapshot().stream();
    }

    public synchronized void clear() {
        entries.clear();
    }

    /** Returns a read-only view backed by this history ring. */
    public View<T> readOnly() {
        return new ReadOnlyView<>(this);
    }

    /** Read-only view of a {@link BoundedHistory}. */
    public interface View<T> {
        int capacity();

        int size();

        default boolean isEmpty() {
            return size() == 0;
        }

        Optional<T> latest();

        List<T> snapshot();

        default Stream<T> stream() {
            return snapshot().stream();
        }

        Optional<T> findFirst(Predicate<T> predicate);
    }

    /** Read-only view of a {@link Keyed} bounded history. */
    public interface KeyedView<K, T> extends View<T> {
        Optional<T> find(K key);

        K keyOf(T entry);
    }

    /**
     * Thread-safe, key-indexed bounded history backed by a {@link LinkedHashMap}
     * ({@link SequencedMap}) for O(1) lookup, update, latest, and eldest eviction.
     * Iteration order is oldest → newest internally; {@link #snapshot()} returns newest → oldest.
     */
    public static final class Keyed<K, T> {
        private final int capacity;
        private final Function<T, K> keyExtractor;
        private final LinkedHashMap<K, T> entries;

        public Keyed(int capacity, Function<T, K> keyExtractor) {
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

        public Stream<T> stream() {
            return snapshot().stream();
        }

        public synchronized void record(T entry) {
            K key = keyOf(entry);
            entries.remove(key);
            entries.putLast(key, entry);
            while (entries.size() > capacity) {
                entries.pollFirstEntry();
            }
        }

        public synchronized boolean update(K key, UnaryOperator<T> updater) {
            boolean[] updated = {false};
            entries.computeIfPresent(key, (ignoredKey, existing) -> {
                updated[0] = true;
                return updater.apply(existing);
            });

            return updated[0];
        }

        public synchronized boolean updateFirst(Predicate<T> predicate, UnaryOperator<T> updater) {
            for (Map.Entry<K, T> entry : entries.reversed().entrySet()) {
                T value = entry.getValue();
                if (predicate.test(value)) {
                    entries.put(entry.getKey(), updater.apply(value));
                    return true;
                }
            }

            return false;
        }

        public synchronized Optional<T> find(K key) {
            return Optional.ofNullable(entries.get(key));
        }

        public synchronized Optional<T> findFirst(Predicate<T> predicate) {
            for (T value : entries.reversed().values()) {
                if (predicate.test(value)) {
                    return Optional.of(value);
                }
            }

            return Optional.empty();
        }

        public K keyOf(T entry) {
            return keyExtractor.apply(entry);
        }

        public synchronized List<T> snapshot() {
            return List.copyOf(entries.reversed().values());
        }

        public synchronized Optional<T> latest() {
            var last = entries.lastEntry();
            return last == null ? Optional.empty() : Optional.of(last.getValue());
        }

        public synchronized void clear() {
            entries.clear();
        }

        /** Returns a read-only keyed view backed by this history ring. */
        public KeyedView<K, T> readOnly() {
            return new ReadOnlyKeyedView<>(this);
        }
    }

    private static final class ReadOnlyView<T> implements View<T> {
        private final BoundedHistory<T> delegate;

        private ReadOnlyView(BoundedHistory<T> delegate) {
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
        public Optional<T> latest() {
            return delegate.latest();
        }

        @Override
        public List<T> snapshot() {
            return delegate.snapshot();
        }

        @Override
        public Optional<T> findFirst(Predicate<T> predicate) {
            return delegate.findFirst(predicate);
        }
    }

    private static final class ReadOnlyKeyedView<K, T> implements KeyedView<K, T> {
        private final Keyed<K, T> delegate;

        private ReadOnlyKeyedView(Keyed<K, T> delegate) {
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
        public Optional<T> latest() {
            return delegate.latest();
        }

        @Override
        public List<T> snapshot() {
            return delegate.snapshot();
        }

        @Override
        public Optional<T> findFirst(Predicate<T> predicate) {
            return delegate.findFirst(predicate);
        }

        @Override
        public Optional<T> find(K key) {
            return delegate.find(key);
        }

        @Override
        public K keyOf(T entry) {
            return delegate.keyOf(entry);
        }
    }
}
