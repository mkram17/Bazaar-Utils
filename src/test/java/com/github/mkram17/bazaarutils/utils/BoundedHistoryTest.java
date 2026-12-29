package com.github.mkram17.bazaarutils.utils;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("BoundedHistory")
class BoundedHistoryTest {
    @Nested
    @DisplayName("Capacity and eviction")
    class CapacityEviction {
        @ParameterizedTest(name = "capacity={0}")
        @DisplayName("rejects non-positive capacities")
        @ValueSource(ints = {0, -1, -10})
        void rejectsNonPositiveCapacity(int capacity) {
            assertThrows(IllegalArgumentException.class, () -> new BoundedHistory<>(capacity));
        }

        @Test
        @DisplayName("records newest first and evicts oldest beyond capacity")
        void recordsNewestFirstAndEvictsOldest() {
            var history = new BoundedHistory<String>(3);
            assertEquals(3, history.capacity());
            assertTrue(history.latest().isEmpty());
            assertTrue(history.isEmpty());
            assertEquals(0, history.size());

            history.record("a");
            history.record("b");
            history.record("c");
            history.record("d");

            assertFalse(history.isEmpty());
            assertEquals(3, history.size());
            assertEquals("d", history.latest().orElseThrow());
            assertEquals(List.of("d", "c", "b"), history.snapshot());
            assertEquals(List.of("d", "c", "b"), history.stream().toList());
        }
    }

    @Nested
    @DisplayName("In-place updates")
    class InPlaceUpdates {
        @Test
        @DisplayName("replaces newest match in place without reordering and ignores missing entries")
        void updatesNewestMatchInPlaceWithoutReordering() {
            var history = new BoundedHistory<Item>(4);
            history.record(new Item("dup", 1));
            history.record(new Item("mid", 2));
            history.record(new Item("dup", 3));

            assertTrue(history.updateFirst(item -> item.id().equals("dup"), item -> new Item(item.id(), 30)));
            assertEquals(List.of(
                    new Item("dup", 30),
                    new Item("mid", 2),
                    new Item("dup", 1)
            ), history.snapshot());

            assertFalse(history.updateFirst(item -> item.id().equals("missing"), item -> item));
        }
    }

    @Nested
    @DisplayName("Lookup and immutable snapshots")
    class LookupAndImmutableSnapshots {
        @Test
        @DisplayName("finds newest matching item, returns immutable snapshots, and clears cleanly")
        void findsNewestMatchAndPreservesSnapshotImmutability() {
            var history = new BoundedHistory<Item>(3);
            history.record(new Item("x", 1));
            history.record(new Item("y", 2));
            history.record(new Item("x", 3));

            assertEquals(new Item("x", 3), history.findFirst(item -> item.id().equals("x")).orElseThrow());
            assertTrue(history.findFirst(item -> item.id().equals("z")).isEmpty());

            List<Item> snap = history.snapshot();
            assertThrows(UnsupportedOperationException.class, () -> snap.add(new Item("w", 4)));

            history.clear();
            assertEquals(0, history.size());
            assertTrue(history.latest().isEmpty());
            assertEquals(3, snap.size());
        }
    }

    @Nested
    @DisplayName("Keyed history and read-only views")
    class KeyedHistory {
        @Test
        @DisplayName("records, finds, updates, evicts, and clears through keyed history and read-only view")
        void recordsFindsUpdatesAndEvictsInKeyedHistory() {
            BoundedHistory.Keyed<String, Item> history = BoundedHistory.keyed(3, Item::id);
            BoundedHistory.KeyedView<String, Item> view = history.readOnly();

            assertTrue(view.latest().isEmpty());
            assertTrue(view.isEmpty());
            assertTrue(history.isEmpty());
            assertTrue(view.snapshot().isEmpty());
            assertEquals(3, view.capacity());

            history.record(new Item("scr-1", 1));
            history.record(new Item("scr-2", 2));
            history.record(new Item("scr-3", 3));
            history.record(new Item("scr-4", 4));

            assertFalse(view.isEmpty());
            assertFalse(history.isEmpty());
            assertEquals(List.of("scr-4", "scr-3", "scr-2"), history.stream().map(Item::id).toList());
            assertEquals(List.of("scr-4", "scr-3", "scr-2"), view.stream().map(Item::id).toList());

            assertEquals(Optional.of(new Item("scr-4", 4)), view.latest());
            assertEquals(
                    List.of(
                            new Item("scr-4", 4),
                            new Item("scr-3", 3),
                            new Item("scr-2", 2)
                    ),
                    view.snapshot()
            );
            assertTrue(view.find("scr-1").isEmpty());
            assertEquals(Optional.of(new Item("scr-3", 3)), view.find("scr-3"));
            assertEquals("scr-4", view.keyOf(new Item("scr-4", 4)));

            assertTrue(history.update("scr-3", entry -> new Item(entry.id(), 30)));
            assertEquals(Optional.of(new Item("scr-3", 30)), view.find("scr-3"));
            assertFalse(history.update("missing", entry -> entry));

            history.clear();
            assertTrue(view.latest().isEmpty());
            assertTrue(view.snapshot().isEmpty());
            assertEquals(0, view.size());
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private record Item(String id, int value) {}
}
