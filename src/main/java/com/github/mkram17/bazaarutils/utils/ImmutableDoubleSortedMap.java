package com.github.mkram17.bazaarutils.utils;

import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSortedMap;
import it.unimi.dsi.fastutil.doubles.AbstractDouble2ObjectSortedMap;
import it.unimi.dsi.fastutil.doubles.Double2ObjectMap;
import it.unimi.dsi.fastutil.doubles.Double2ObjectRBTreeMap;
import it.unimi.dsi.fastutil.doubles.Double2ObjectSortedMap;
import it.unimi.dsi.fastutil.doubles.Double2ObjectSortedMaps;
import it.unimi.dsi.fastutil.doubles.DoubleComparator;
import it.unimi.dsi.fastutil.doubles.DoubleComparators;
import it.unimi.dsi.fastutil.objects.AbstractObjectSortedSet;
import it.unimi.dsi.fastutil.objects.ObjectBidirectionalIterator;
import it.unimi.dsi.fastutil.objects.ObjectSortedSet;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Comparator;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * Immutable flat-array primitive {@code double}-keyed sorted map modeled 1:1 on Guava's
 * {@link ImmutableSortedMap} / {@code RegularImmutableSortedSet} and implementing Fastutil's
 * {@link Double2ObjectSortedMap}.
 *
 * <p>Backed by a sorted {@code double[]} key slice {@code [from, to)} paired with an
 * {@link ImmutableList} of values:
 * <ul>
 *   <li>{@link #get(double)}, {@link #containsKey(double)}, {@link #headIndex(double, boolean)},
 *       and {@link #tailIndex(double, boolean)} run in {@code O(log n)} primitive binary search
 *       with zero {@link Double} boxing.</li>
 *   <li>{@link #firstValue()}, {@link #lastValue()}, {@link #valuesList()}, and all range views
 *       ({@link #headMap}, {@link #tailMap}, {@link #subMap}) are {@code O(1)} zero-copy slices
 *       over the same backing arrays.</li>
 *   <li>All {@code -0.0} keys are canonicalized to {@code 0.0} on construction and lookup.</li>
 * </ul>
 */
@NullMarked
public final class ImmutableDoubleSortedMap<V> extends AbstractDouble2ObjectSortedMap<V> {
    private static final double[] EMPTY_KEYS = new double[0];

    private static final ImmutableDoubleSortedMap<?> EMPTY_ASC = new ImmutableDoubleSortedMap<>(
            EMPTY_KEYS, 0, 0, ImmutableList.of(), DoubleComparators.NATURAL_COMPARATOR);
    private static final ImmutableDoubleSortedMap<?> EMPTY_DESC = new ImmutableDoubleSortedMap<>(
            EMPTY_KEYS, 0, 0, ImmutableList.of(), DoubleComparators.OPPOSITE_COMPARATOR);

    private final double[] keys;
    private final int from;
    private final int to;
    private final ImmutableList<V> values;
    private final DoubleComparator comparator;

    private ImmutableDoubleSortedMap(
            double[] keys,
            int from,
            int to,
            ImmutableList<V> values,
            DoubleComparator comparator) {
        this.keys = keys;
        this.from = from;
        this.to = to;
        this.values = values;
        this.comparator = comparator;
    }

    /** Canonicalizes {@code -0.0} to {@code 0.0} so binary search and equality remain consistent. */
    public static double normalizeKey(double key) {
        return key == 0.0 ? 0.0 : key;
    }

    @SuppressWarnings("unchecked")
    public static <V> ImmutableDoubleSortedMap<V> empty() {
        return (ImmutableDoubleSortedMap<V>) EMPTY_ASC;
    }

    @SuppressWarnings("unchecked")
    public static <V> ImmutableDoubleSortedMap<V> empty(DoubleComparator comparator) {
        if (comparator == DoubleComparators.NATURAL_COMPARATOR) return (ImmutableDoubleSortedMap<V>) EMPTY_ASC;
        if (comparator == DoubleComparators.OPPOSITE_COMPARATOR) return (ImmutableDoubleSortedMap<V>) EMPTY_DESC;

        return new ImmutableDoubleSortedMap<>(EMPTY_KEYS, 0, 0, ImmutableList.of(), comparator);
    }

    public static <V> ImmutableDoubleSortedMap<V> of(DoubleComparator comparator, double key, V value) {
        return new ImmutableDoubleSortedMap<>(new double[]{normalizeKey(key)}, 0, 1, ImmutableList.of(value), comparator);
    }

    /**
     * Copies a {@link Double2ObjectSortedMap} in a single {@code O(n)} pass with zero boxing,
     * preserving its comparator (or natural order when {@code null}). Returns {@code sorted}
     * directly when it is already a full-view {@link ImmutableDoubleSortedMap}.
     */
    @SuppressWarnings("unchecked")
    public static <V> ImmutableDoubleSortedMap<V> copyOfSorted(Double2ObjectSortedMap<? extends V> sorted) {
        if (sorted instanceof ImmutableDoubleSortedMap<?> existing && !existing.isPartialView()) {
            return (ImmutableDoubleSortedMap<V>) existing;
        }

        DoubleComparator cmp = sorted.comparator();
        if (cmp == null) {
            cmp = DoubleComparators.NATURAL_COMPARATOR;
        }

        int len = sorted.size();
        if (len == 0) return empty(cmp);

        double[] keys = new double[len];
        var valuesBuilder = ImmutableList.<V>builderWithExpectedSize(len);

        var it = Double2ObjectSortedMaps.fastIterator(sorted);

        int i = 0;
        while (it.hasNext()) {
            var entry = it.next();
            keys[i++] = normalizeKey(entry.getDoubleKey());

            valuesBuilder.add(entry.getValue());
        }

        return new ImmutableDoubleSortedMap<>(keys, 0, len, valuesBuilder.build(), cmp);
    }

    private boolean isPartialView() {
        return from != 0 || to != keys.length;
    }

    // ── Core Primitive Reads ─────────────────────────────────────────────────

    @Override
    public int size() {
        return to - from;
    }

    @Override
    public boolean isEmpty() {
        return from == to;
    }

    @Override
    public DoubleComparator comparator() {
        return comparator;
    }

    private int binarySearch(double key) {
        double normalized = normalizeKey(key);

        int low = from;
        int high = to - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            int cmp = comparator.compare(keys[mid], normalized);
            if (cmp < 0) {
                low = mid + 1;
            } else if (cmp > 0) {
                high = mid - 1;
            } else {
                return mid - from;
            }
        }

        return -((low - from) + 1);
    }

    @Override
    public @Nullable V get(double key) {
        int index = binarySearch(key);

        return index >= 0 ? values.get(index) : null;
    }

    @Override
    public boolean containsKey(double key) {
        return binarySearch(key) >= 0;
    }

    @Override
    public boolean containsValue(@Nullable Object value) {
        return value != null && values.contains(value);
    }

    @Override
    public void defaultReturnValue(V rv) {
        throw new UnsupportedOperationException();
    }

    @Override
    public double firstDoubleKey() {
        if (isEmpty()) throw new NoSuchElementException();

        return keys[from];
    }

    @Override
    public double lastDoubleKey() {
        if (isEmpty()) throw new NoSuchElementException();

        return keys[to - 1];
    }

    /** Returns the value at the best/first key in {@code O(1)}, or {@code null} when empty. */
    public @Nullable V firstValue() {
        return isEmpty() ? null : values.getFirst();
    }

    /** Returns the value at the last key in {@code O(1)}, or {@code null} when empty. */
    public @Nullable V lastValue() {
        return isEmpty() ? null : values.getLast();
    }

    public double keyAt(int index) {
        Preconditions.checkElementIndex(index, size());

        return keys[from + index];
    }

    public V valueAt(int index) {
        return values.get(index);
    }

    /** {@code O(1)} zero-copy immutable list of values in key order. */
    public ImmutableList<V> valuesList() {
        return values;
    }

    // ── Guava-Style Index & Zero-Copy Range Views ────────────────────────────

    /**
     * Number of entries whose key precedes {@code toKey} (or equals it when {@code inclusive}),
     * computed via {@code O(log n)} binary search — 1:1 with Guava's {@code RegularImmutableSortedSet#headIndex}.
     */
    public int headIndex(double toKey, boolean inclusive) {
        int index = binarySearch(toKey);

        return index >= 0 ? (inclusive ? index + 1 : index) : ~index;
    }

    /**
     * Starting index of entries whose key follows {@code fromKey} (or equals it when {@code inclusive}),
     * computed via {@code O(log n)} binary search — 1:1 with Guava's {@code RegularImmutableSortedSet#tailIndex}.
     */
    public int tailIndex(double fromKey, boolean inclusive) {
        int index = binarySearch(fromKey);

        return index >= 0 ? (inclusive ? index : index + 1) : ~index;
    }

    private Double2ObjectMap.Entry<V> entryAtIndex(int index) {
        return new BasicEntry<>(keys[from + index], values.get(index));
    }

    public Double2ObjectMap.@Nullable Entry<V> firstEntry() {
        return isEmpty() ? null : entryAtIndex(0);
    }

    public Double2ObjectMap.@Nullable Entry<V> lastEntry() {
        return isEmpty() ? null : entryAtIndex(size() - 1);
    }

    public Double2ObjectMap.@Nullable Entry<V> lowerEntry(double key) {
        int index = headIndex(key, false) - 1;

        return index < 0 ? null : entryAtIndex(index);
    }

    public Double2ObjectMap.@Nullable Entry<V> floorEntry(double key) {
        int index = headIndex(key, true) - 1;

        return index < 0 ? null : entryAtIndex(index);
    }

    public Double2ObjectMap.@Nullable Entry<V> ceilingEntry(double key) {
        int index = tailIndex(key, true);

        return index == size() ? null : entryAtIndex(index);
    }

    public Double2ObjectMap.@Nullable Entry<V> higherEntry(double key) {
        int index = tailIndex(key, false);

        return index == size() ? null : entryAtIndex(index);
    }

    private ImmutableDoubleSortedMap<V> getSubMap(int fromIndex, int toIndex) {
        int len = to - from;
        if (fromIndex == 0 && toIndex == len) return this;
        if (fromIndex >= toIndex) return empty(comparator);

        return new ImmutableDoubleSortedMap<>(keys, from + fromIndex, from + toIndex, values.subList(fromIndex, toIndex), comparator);
    }

    @Override
    public ImmutableDoubleSortedMap<V> headMap(double toKey) {
        return headMap(toKey, false);
    }

    public ImmutableDoubleSortedMap<V> headMap(double toKey, boolean inclusive) {
        return getSubMap(0, headIndex(toKey, inclusive));
    }

    @Override
    public ImmutableDoubleSortedMap<V> tailMap(double fromKey) {
        return tailMap(fromKey, true);
    }

    public ImmutableDoubleSortedMap<V> tailMap(double fromKey, boolean inclusive) {
        return getSubMap(tailIndex(fromKey, inclusive), size());
    }

    @Override
    public ImmutableDoubleSortedMap<V> subMap(double fromKey, double toKey) {
        return subMap(fromKey, true, toKey, false);
    }

    public ImmutableDoubleSortedMap<V> subMap(double fromKey, boolean fromInclusive, double toKey, boolean toInclusive) {
        Preconditions.checkArgument(
                comparator.compare(normalizeKey(fromKey), normalizeKey(toKey)) <= 0,
                "expected fromKey <= toKey but %s > %s", fromKey, toKey);

        return headMap(toKey, toInclusive).tailMap(fromKey, fromInclusive);
    }

    // ── Conversions ──────────────────────────────────────────────────────────

    /** Copies this map into a mutable Fastutil {@link Double2ObjectRBTreeMap} with zero boxing. */
    public Double2ObjectRBTreeMap<V> toMutable() {
        return new Double2ObjectRBTreeMap<>(this);
    }

    /** Materializes a boxed Guava {@link ImmutableSortedMap} for legacy or diagnostic callers. */
    public ImmutableSortedMap<Double, V> toImmutableSortedMap() {
        Comparator<Double> boxedOrder = comparator == DoubleComparators.OPPOSITE_COMPARATOR
                ? Comparator.reverseOrder()
                : comparator == DoubleComparators.NATURAL_COMPARATOR
                        ? Comparator.naturalOrder()
                        : comparator;
        if (isEmpty()) return ImmutableSortedMap.<Double, V>orderedBy(boxedOrder).build();

        var builder = new ImmutableSortedMap.Builder<Double, V>(boxedOrder);
        for (int i = 0, len = size(); i < len; i++) {
            builder.put(keys[from + i], values.get(i));
        }

        return builder.buildOrThrow();
    }

    // ── Fastutil Sorted Entry Set ────────────────────────────────────────────

    @Override
    public FastSortedEntrySet<V> double2ObjectEntrySet() {
        return new EntrySet();
    }

    private final class EntrySet extends AbstractObjectSortedSet<Double2ObjectMap.Entry<V>>
            implements FastSortedEntrySet<V> {

        @Override
        public int size() {
            return ImmutableDoubleSortedMap.this.size();
        }

        @Override
        public boolean contains(@Nullable Object o) {
            if (o instanceof Double2ObjectMap.Entry<?> entry) {
                int idx = binarySearch(entry.getDoubleKey());
                return idx >= 0 && values.get(idx).equals(entry.getValue());
            }

            if (o instanceof Map.Entry<?, ?> entry && entry.getKey() instanceof Double key) {
                int idx = binarySearch(key);
                return idx >= 0 && values.get(idx).equals(entry.getValue());
            }

            return false;
        }

        @Override
        public Comparator<? super Double2ObjectMap.Entry<V>> comparator() {
            return (left, right) -> comparator.compare(left.getDoubleKey(), right.getDoubleKey());
        }

        @Override
        public Double2ObjectMap.Entry<V> first() {
            if (isEmpty()) throw new NoSuchElementException();
            return new BasicEntry<>(keys[from], values.getFirst());
        }

        @Override
        public Double2ObjectMap.Entry<V> last() {
            if (isEmpty()) throw new NoSuchElementException();
            return new BasicEntry<>(keys[to - 1], values.getLast());
        }

        @Override
        public ObjectSortedSet<Double2ObjectMap.Entry<V>> subSet(
                Double2ObjectMap.Entry<V> fromElement, Double2ObjectMap.Entry<V> toElement) {
            return subMap(fromElement.getDoubleKey(), toElement.getDoubleKey()).double2ObjectEntrySet();
        }

        @Override
        public ObjectSortedSet<Double2ObjectMap.Entry<V>> headSet(Double2ObjectMap.Entry<V> toElement) {
            return headMap(toElement.getDoubleKey()).double2ObjectEntrySet();
        }

        @Override
        public ObjectSortedSet<Double2ObjectMap.Entry<V>> tailSet(Double2ObjectMap.Entry<V> fromElement) {
            return tailMap(fromElement.getDoubleKey()).double2ObjectEntrySet();
        }

        @Override
        public ObjectBidirectionalIterator<Double2ObjectMap.Entry<V>> iterator() {
            return new EntryIterator(0, false);
        }

        @Override
        public ObjectBidirectionalIterator<Double2ObjectMap.Entry<V>> iterator(Double2ObjectMap.Entry<V> fromElement) {
            return new EntryIterator(tailIndex(fromElement.getDoubleKey(), false), false);
        }

        @Override
        public ObjectBidirectionalIterator<Double2ObjectMap.Entry<V>> fastIterator() {
            return new EntryIterator(0, true);
        }

        @Override
        public ObjectBidirectionalIterator<Double2ObjectMap.Entry<V>> fastIterator(Double2ObjectMap.Entry<V> fromElement) {
            return new EntryIterator(tailIndex(fromElement.getDoubleKey(), false), true);
        }
    }

    private final class EntryIterator implements ObjectBidirectionalIterator<Double2ObjectMap.Entry<V>> {
        private final @Nullable ReusableEntry<V> reusable;
        private int cursor;

        EntryIterator(int startIndex, boolean fast) {
            this.cursor = startIndex;
            this.reusable = fast ? new ReusableEntry<>() : null;
        }

        @Override
        public boolean hasNext() {
            return cursor < size();
        }

        @Override
        public boolean hasPrevious() {
            return cursor > 0;
        }

        @Override
        public Double2ObjectMap.Entry<V> next() {
            if (!hasNext()) throw new NoSuchElementException();
            int idx = cursor++;

            return entryAt(idx);
        }

        @Override
        public Double2ObjectMap.Entry<V> previous() {
            if (!hasPrevious()) throw new NoSuchElementException();
            int idx = --cursor;

            return entryAt(idx);
        }

        private Double2ObjectMap.Entry<V> entryAt(int idx) {
            double k = keys[from + idx];

            V v = values.get(idx);
            if (reusable != null) {
                reusable.set(k, v);

                return reusable;
            }

            return new BasicEntry<>(k, v);
        }
    }

    private static final class ReusableEntry<V> extends BasicEntry<V> {
        @SuppressWarnings("NullAway")
        ReusableEntry() {
            super(0.0, null);
        }

        void set(double key, V value) {
            this.key = key;
            this.value = value;
        }
    }
}
