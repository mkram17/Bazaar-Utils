package com.github.mkram17.bazaarutils.utils;

import org.jetbrains.annotations.NotNull;

import java.util.LinkedList;
import java.util.List;
import java.util.ListIterator;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * Thread-safe newest-first bounded history ring.
 */
public final class BoundedHistory<T> {
    private final int capacity;
    private final LinkedList<T> entries;

    public BoundedHistory(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("BoundedHistory capacity must be positive: " + capacity);
        }
        this.capacity = capacity;
        this.entries = new LinkedList<>();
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
        ListIterator<T> iterator = entries.listIterator();

        while (iterator.hasNext()) {
            T entry = iterator.next();

            if (predicate.test(entry)) {
                iterator.set(updater.apply(entry));

                return true;
            }
        }

        return false;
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

        @NotNull Optional<T> latest();

        @NotNull List<T> snapshot();

        @NotNull Optional<T> findFirst(@NotNull Predicate<T> predicate);
    }

    /** Read-only view of a {@link Keyed} bounded history. */
    public interface KeyedView<K, T> extends View<T> {
        @NotNull Optional<T> find(@NotNull K key);

        @NotNull K keyOf(@NotNull T entry);
    }

    /**
     * Key-indexed wrapper around {@link BoundedHistory} supporting lookup and in-place updates by key.
     */
    public static final class Keyed<K, T> {
        private final BoundedHistory<T> history;
        private final @NotNull Function<T, K> keyExtractor;

        public Keyed(int capacity, @NotNull Function<T, K> keyExtractor) {
            this.history = new BoundedHistory<>(capacity);
            this.keyExtractor = keyExtractor;
        }

        public int capacity() {
            return history.capacity();
        }

        public int size() {
            return history.size();
        }

        public void record(@NotNull T entry) {
            history.record(entry);
        }

        public boolean update(@NotNull K key, @NotNull UnaryOperator<T> updater) {
            return history.updateFirst(entry -> Objects.equals(keyOf(entry), key), updater);
        }

        public boolean updateFirst(@NotNull Predicate<T> predicate, @NotNull UnaryOperator<T> updater) {
            return history.updateFirst(predicate, updater);
        }

        public @NotNull Optional<T> find(@NotNull K key) {
            return history.findFirst(entry -> Objects.equals(keyOf(entry), key));
        }

        public @NotNull Optional<T> findFirst(@NotNull Predicate<T> predicate) {
            return history.findFirst(predicate);
        }

        public @NotNull K keyOf(@NotNull T entry) {
            return keyExtractor.apply(entry);
        }

        public @NotNull List<T> snapshot() {
            return history.snapshot();
        }

        public @NotNull Optional<T> latest() {
            return history.latest();
        }

        public void clear() {
            history.clear();
        }

        /** Returns a read-only keyed view backed by this history ring. */
        public @NotNull KeyedView<K, T> readOnly() {
            return new ReadOnlyKeyedView<>(this);
        }
    }

    private static final class ReadOnlyView<T> implements View<T> {
        private final BoundedHistory<T> delegate;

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
        private final Keyed<K, T> delegate;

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
