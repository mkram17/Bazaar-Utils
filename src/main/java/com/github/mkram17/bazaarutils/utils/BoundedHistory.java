package com.github.mkram17.bazaarutils.utils;

import org.jetbrains.annotations.NotNull;

import java.util.LinkedList;
import java.util.List;
import java.util.ListIterator;
import java.util.Objects;
import java.util.Optional;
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
                iterator.set(Objects.requireNonNull(updater.apply(entry), "updater result"));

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
}
