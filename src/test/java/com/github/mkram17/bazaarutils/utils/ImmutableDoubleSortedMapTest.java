package com.github.mkram17.bazaarutils.utils;

import it.unimi.dsi.fastutil.doubles.Double2ObjectRBTreeMap;
import it.unimi.dsi.fastutil.doubles.DoubleComparators;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("ImmutableDoubleSortedMap")
class ImmutableDoubleSortedMapTest {

    @Nested
    @DisplayName("Ascending order")
    class AscendingOrder {
        private final ImmutableDoubleSortedMap<String> map = ascendingSample();

        @Test
        @DisplayName("supports endpoints, lookup, and zero-copy range views")
        void supportsLookupAndZeroCopyRangeViews() {
            assertEquals(3, map.size());
            assertEquals(10.0, map.firstDoubleKey());
            assertEquals(30.0, map.lastDoubleKey());
            assertEquals("a", map.firstValue());
            assertEquals("c", map.lastValue());
            assertEquals("b", map.get(20.0));
            assertNull(map.get(15.0));

            assertEquals(List.of("a"), map.headMap(20.0, false).valuesList());
            assertEquals(List.of("a", "b"), map.headMap(20.0, true).valuesList());
            assertEquals(List.of("b", "c"), map.tailMap(20.0, true).valuesList());
            assertEquals(List.of("c"), map.tailMap(20.0, false).valuesList());
            assertEquals(List.of("b"), map.subMap(10.0, false, 30.0, false).valuesList());
            assertEquals("b", map.subMap(10.0, false, 30.0, false).get(20.0));
            assertNull(map.subMap(10.0, false, 30.0, false).get(10.0));
        }

        @ParameterizedTest(name = "key={0}, inclusive={1} -> headIndex={2}")
        @CsvSource(delimiter = '|', value = {
                "5.0  | false | 0",
                "10.0 | false | 0",
                "10.0 | true  | 1",
                "15.0 | false | 1",
                "30.0 | false | 2",
                "30.0 | true  | 3"
        })
        @DisplayName("computes headIndex boundaries across ascending keys")
        void computesHeadIndexBoundaries(double key, boolean inclusive, int expectedIndex) {
            assertEquals(expectedIndex, map.headIndex(key, inclusive));
        }

        @ParameterizedTest(name = "key={0}, inclusive={1} -> tailIndex={2}")
        @CsvSource(delimiter = '|', value = {
                "5.0  | true  | 0",
                "10.0 | true  | 0",
                "10.0 | false | 1",
                "15.0 | true  | 1",
                "30.0 | true  | 2",
                "30.0 | false | 3"
        })
        @DisplayName("computes tailIndex boundaries across ascending keys")
        void computesTailIndexBoundaries(double key, boolean inclusive, int expectedIndex) {
            assertEquals(expectedIndex, map.tailIndex(key, inclusive));
        }

        @Test
        @DisplayName("supports navigable entry lookups, sliced keyAt/valueAt, invalid subMap, and entrySet iteration")
        void supportsNavigableEntriesSlicingAndEntrySetIteration() {
            assertEquals(10.0, map.firstEntry().getDoubleKey());
            assertEquals(30.0, map.lastEntry().getDoubleKey());
            assertNull(map.lowerEntry(10.0));
            assertEquals(10.0, map.lowerEntry(20.0).getDoubleKey());
            assertEquals(20.0, map.floorEntry(20.0).getDoubleKey());
            assertEquals(10.0, map.floorEntry(15.0).getDoubleKey());
            assertEquals(20.0, map.ceilingEntry(15.0).getDoubleKey());
            assertEquals(20.0, map.ceilingEntry(20.0).getDoubleKey());
            assertEquals(30.0, map.higherEntry(20.0).getDoubleKey());
            assertNull(map.higherEntry(30.0));

            ImmutableDoubleSortedMap<String> empty = ImmutableDoubleSortedMap.empty();
            assertNull(empty.firstEntry());
            assertNull(empty.lastEntry());
            assertNull(empty.lowerEntry(10.0));
            assertNull(empty.higherEntry(10.0));

            var sliced = map.subMap(10.0, false, 30.0, true);
            assertEquals(20.0, sliced.keyAt(0));
            assertEquals("b", sliced.valueAt(0));
            assertEquals(30.0, sliced.keyAt(1));
            assertThrows(IndexOutOfBoundsException.class, () -> sliced.keyAt(2));
            assertThrows(IllegalArgumentException.class, () -> map.subMap(30.0, true, 10.0, true));

            assertSame(map, ImmutableDoubleSortedMap.copyOfSorted(map));
            var copiedSlice = ImmutableDoubleSortedMap.copyOfSorted(sliced);
            assertEquals(List.of("b", "c"), copiedSlice.valuesList());

            var entrySet = map.double2ObjectEntrySet();
            assertEquals(10.0, entrySet.first().getDoubleKey());
            assertEquals(30.0, entrySet.last().getDoubleKey());
            assertTrue(entrySet.contains(map.firstEntry()));
            assertFalse(entrySet.contains("not-an-entry"));

            var it = entrySet.iterator();
            List<Double> forward = new ArrayList<>();
            while (it.hasNext()) {
                forward.add(it.next().getDoubleKey());
            }

            assertEquals(List.of(10.0, 20.0, 30.0), forward);

            List<Double> backward = new ArrayList<>();
            while (it.hasPrevious()) {
                backward.add(it.previous().getDoubleKey());
            }

            assertEquals(List.of(30.0, 20.0, 10.0), backward);
        }

        private static ImmutableDoubleSortedMap<String> ascendingSample() {
            var mutable = new Double2ObjectRBTreeMap<String>(DoubleComparators.NATURAL_COMPARATOR);
            mutable.put(10.0, "a");
            mutable.put(20.0, "b");
            mutable.put(30.0, "c");

            return ImmutableDoubleSortedMap.copyOfSorted(mutable);
        }
    }

    @Nested
    @DisplayName("Descending order")
    class DescendingOrder {
        @Test
        @DisplayName("sorts bids high-to-low with headIndex and range views")
        void sortsHighToLowWithHeadIndexAndRangeViews() {
            var mutable = new Double2ObjectRBTreeMap<String>(DoubleComparators.OPPOSITE_COMPARATOR);
            mutable.put(10.0, "low");
            mutable.put(30.0, "high");
            mutable.put(20.0, "mid");

            var map = ImmutableDoubleSortedMap.copyOfSorted(mutable);

            assertEquals(30.0, map.firstDoubleKey());
            assertEquals(10.0, map.lastDoubleKey());
            assertEquals(List.of("high", "mid", "low"), map.valuesList());
            assertEquals(0, map.headIndex(35.0, false));
            assertEquals(0, map.headIndex(30.0, false));
            assertEquals(1, map.headIndex(25.0, false));
            assertEquals(2, map.headIndex(10.0, false));
            assertEquals(List.of("high", "mid"), map.headMap(20.0, true).valuesList());
            assertNull(map.floorEntry(35.0));
            assertEquals(30.0, map.ceilingEntry(35.0).getDoubleKey());
            assertEquals(30.0, map.floorEntry(25.0).getDoubleKey());
            assertEquals(20.0, map.higherEntry(25.0).getDoubleKey());
            assertEquals(30.0, map.lowerEntry(20.0).getDoubleKey());
            assertEquals(10.0, map.ceilingEntry(15.0).getDoubleKey());
            assertThrows(IllegalArgumentException.class, () -> map.subMap(10.0, true, 30.0, true));
        }
    }

    @Nested
    @DisplayName("Normalization and immutability")
    class NormalizationAndImmutability {
        @Test
        @DisplayName("canonicalizes -0.0 to 0.0 and rejects mutation")
        void normalizesNegativeZeroAndIsImmutable() {
            var map = ImmutableDoubleSortedMap.of(DoubleComparators.NATURAL_COMPARATOR, -0.0, "zero");

            assertEquals(0L, Double.doubleToRawLongBits(map.firstDoubleKey()));
            assertEquals("zero", map.get(-0.0));
            assertEquals("zero", map.get(0.0));
            assertTrue(map.containsKey(-0.0));
            assertTrue(map.containsValue("zero"));
            assertEquals(Map.of(0.0, "zero"), map);
            assertThrows(UnsupportedOperationException.class, () -> map.put(1.0, "one"));
            assertThrows(UnsupportedOperationException.class, () -> map.remove(0.0));
            assertThrows(UnsupportedOperationException.class, () -> map.defaultReturnValue("mutated"));
            assertThrows(NoSuchElementException.class, () -> ImmutableDoubleSortedMap.empty().firstDoubleKey());
        }
    }

    @Nested
    @DisplayName("Mutable round-trip")
    class MutableRoundTrip {
        @Test
        @DisplayName("toMutable preserves comparator and entries without mutating snapshot")
        void toMutableRoundTrip() {
            var mutable = new Double2ObjectRBTreeMap<String>(DoubleComparators.OPPOSITE_COMPARATOR);
            mutable.put(5.0, "five");
            mutable.put(15.0, "fifteen");

            var snapshot = ImmutableDoubleSortedMap.copyOfSorted(mutable);
            var copy = snapshot.toMutable();
            copy.put(10.0, "ten");

            assertEquals(List.of("fifteen", "five"), snapshot.valuesList());
            assertEquals(List.of("fifteen", "ten", "five"), ImmutableDoubleSortedMap.copyOfSorted(copy).valuesList());
        }

        @Test
        @DisplayName("toImmutableSortedMap preserves ascending, descending, and empty comparator order")
        void toImmutableSortedMapPreservesOrder() {
            var asc = new Double2ObjectRBTreeMap<String>(DoubleComparators.NATURAL_COMPARATOR);
            asc.put(30.0, "c");
            asc.put(10.0, "a");
            asc.put(20.0, "b");
            assertEquals(List.of("a", "b", "c"),
                    List.copyOf(ImmutableDoubleSortedMap.copyOfSorted(asc).toImmutableSortedMap().values()));

            var desc = new Double2ObjectRBTreeMap<String>(DoubleComparators.OPPOSITE_COMPARATOR);
            desc.put(10.0, "low");
            desc.put(30.0, "high");
            desc.put(20.0, "mid");
            assertEquals(List.of("high", "mid", "low"),
                    List.copyOf(ImmutableDoubleSortedMap.copyOfSorted(desc).toImmutableSortedMap().values()));

            assertTrue(ImmutableDoubleSortedMap.<String>empty(DoubleComparators.OPPOSITE_COMPARATOR)
                    .toImmutableSortedMap().isEmpty());
        }
    }
}
