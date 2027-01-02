package com.github.mkram17.bazaarutils.utils;

import it.unimi.dsi.fastutil.doubles.Double2ObjectRBTreeMap;
import it.unimi.dsi.fastutil.doubles.DoubleComparators;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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
    }
}
