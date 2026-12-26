package com.github.mkram17.bazaarutils.utils;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BoundedHistoryTest {

    private record Entry(String id, int value) {}

    @Test
    void recordsFindsUpdatesAndEvictsInKeyedHistory() {
        BoundedHistory.Keyed<String, Entry> history = BoundedHistory.keyed(3, Entry::id);
        BoundedHistory.KeyedView<String, Entry> view = history.readOnly();

        assertTrue(view.latest().isEmpty());
        assertTrue(view.snapshot().isEmpty());
        assertEquals(3, view.capacity());

        history.record(new Entry("scr-1", 1));
        history.record(new Entry("scr-2", 2));
        history.record(new Entry("scr-3", 3));
        history.record(new Entry("scr-4", 4));

        assertEquals(Optional.of(new Entry("scr-4", 4)), view.latest());
        assertEquals(
                List.of(
                        new Entry("scr-4", 4),
                        new Entry("scr-3", 3),
                        new Entry("scr-2", 2)
                ),
                view.snapshot()
        );
        assertTrue(view.find("scr-1").isEmpty());
        assertEquals(Optional.of(new Entry("scr-3", 3)), view.find("scr-3"));
        assertEquals("scr-4", view.keyOf(new Entry("scr-4", 4)));

        assertTrue(history.update("scr-3", entry -> new Entry(entry.id(), 30)));
        assertEquals(Optional.of(new Entry("scr-3", 30)), view.find("scr-3"));
        assertFalse(history.update("missing", entry -> entry));

        history.clear();
        assertTrue(view.latest().isEmpty());
        assertTrue(view.snapshot().isEmpty());
        assertEquals(0, view.size());
    }
}
