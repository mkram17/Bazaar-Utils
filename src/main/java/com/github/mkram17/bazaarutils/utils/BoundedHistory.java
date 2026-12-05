package com.github.mkram17.bazaarutils.utils;

import org.jetbrains.annotations.NotNull;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * Thread-safe newest-first bounded history ring backed by an {@link ArrayDeque}.
 */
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
        int index = 0;
        T match = null;
        for (T entry : entries) {
            if (predicate.test(entry)) {
                match = entry;
                break;
            }
            index++;
        }
        if (match == null) return false;

        T replacement = Objects.requireNonNull(updater.apply(match), "updater result");
        List<T> rebuilt = new ArrayList<>(entries);
        rebuilt.set(index, replacement);
        entries.clear();
        entries.addAll(rebuilt);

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

    public synchronized void clear() {
        entries.clear();
    }
}
