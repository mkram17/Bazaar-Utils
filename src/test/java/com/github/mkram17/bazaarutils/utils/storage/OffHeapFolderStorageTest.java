package com.github.mkram17.bazaarutils.utils.storage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("OffHeapFolderStorage")
class OffHeapFolderStorageTest {
    @Nested
    @DisplayName("Ephemeral eviction and synchronization")
    class EphemeralEvictionAndSync {
        @Test
        @DisplayName("evicts oldest entry from index and disk when capacity is exceeded")
        void evictsOldestWhenCapacityExceeded(@TempDir Path dir) {
            var storage = OffHeapFolderStorage.<TestEntry>ephemeral("test", dir, 3);

            TestEntry e1 = storage.store(entry(dir, "e1", 100L), "content-1");
            TestEntry e2 = storage.store(entry(dir, "e2", 200L), "content-2");
            TestEntry e3 = storage.store(entry(dir, "e3", 300L), "content-3");
            TestEntry e4 = storage.store(entry(dir, "e4", 400L), "content-4");

            assertEquals(List.of(e4, e3, e2), storage.recentNewestFirst());
            assertFalse(storage.containsId("e1"));
            assertEquals(e4, storage.latest().orElseThrow());

            storage.flush();

            assertFalse(Files.exists(e1.filePath()), "Evicted entry file must be deleted from disk");
            assertTrue(Files.exists(e2.filePath()));
            assertTrue(Files.exists(e3.filePath()));
            assertTrue(Files.exists(e4.filePath()));
        }

        @Test
        @DisplayName("synchronizes immediate get and readContent with pending writes")
        void immediateGetAndReadContentSyncsPendingWrites(@TempDir Path dir) {
            var storage = OffHeapFolderStorage.<TestEntry>ephemeral("test", dir, 4);

            storage.store(entry(dir, "immediate", 100L), "freshly-written-body");
            TestEntry retrieved = storage.get("immediate").orElseThrow();

            assertEquals("freshly-written-body", storage.readContent(retrieved).orElseThrow());
        }

        @Test
        @DisplayName("aborts stale pending write when entry ID is overwritten")
        void overwrittenEntryAbortsStaleWrite(@TempDir Path dir) {
            var storage = OffHeapFolderStorage.<TestEntry>ephemeral("test", dir, 3);

            TestEntry stalePathEntry = new TestEntry("same-id", 100L, dir.resolve("same-id-old.md"));
            TestEntry freshPathEntry = new TestEntry("same-id", 200L, dir.resolve("same-id-new.md"));

            storage.store(stalePathEntry, "stale-content");
            storage.store(freshPathEntry, "fresh-content");
            storage.flush();

            assertFalse(Files.exists(stalePathEntry.filePath()),
                    "Superseded entry should not leave stale file behind");
            assertEquals("fresh-content", storage.readContent(freshPathEntry).orElseThrow());
        }
    }

    @Nested
    @DisplayName("Ephemeral initialization and clear")
    class EphemeralInitializationAndClear {
        @Test
        @DisplayName("sweeps pre-existing stale files, preserves live writes, and removes all on clear")
        void sweepsStaleFilesPreservesLiveAndClearsAll(@TempDir Path dir) throws IOException {
            Path stale = dir.resolve("stale-from-previous-run.md");
            Files.writeString(stale, "stale", StandardCharsets.UTF_8);

            var storage = OffHeapFolderStorage.<TestEntry>ephemeral("test", dir, 4);
            TestEntry live = storage.store(entry(dir, "live", 100L), "live-content");
            storage.flush();

            assertFalse(Files.exists(stale), "Pre-existing stale file must be swept on initialize");
            assertTrue(Files.exists(live.filePath()));
            assertEquals("live-content", storage.readContent(live).orElseThrow());

            storage.clear();
            assertTrue(storage.recentNewestFirst().isEmpty());
            assertFalse(storage.containsId("live"));
            assertFalse(Files.exists(live.filePath()));
        }
    }

    @Nested
    @DisplayName("Persistent initialization")
    class PersistentInitialization {
        @Test
        @DisplayName("parses existing files, sorts with ID tie-break, merges live entry, and evicts overflow")
        void initializesParsesSortsAndEvictsOverflow(@TempDir Path dir) throws IOException {
            Path p1 = dir.resolve("p1.md");
            Path p2 = dir.resolve("p2.md");
            Path p3 = dir.resolve("p3.md");
            Files.writeString(p1, "old-1", StandardCharsets.UTF_8);
            Files.writeString(p2, "mid-2", StandardCharsets.UTF_8);
            Files.writeString(p3, "new-3", StandardCharsets.UTF_8);

            OffHeapFolderStorage.PersistedFileParser<TestEntry> parser = path -> {
                String name = path.getFileName().toString();
                if (!name.endsWith(".md")) return null;
                String id = name.substring(0, name.length() - 3);
                long ts = switch (id) {
                    case "p1" -> 200L; // Equal timestamp with p2 tests tie-break by id ("p1" < "p2")
                    case "p2" -> 200L;
                    case "p3" -> 300L;
                    default -> 50L;
                };
                return new TestEntry(id, ts, path);
            };

            var storage = OffHeapFolderStorage.persistent("test", dir, 3, parser);
            TestEntry live = storage.store(entry(dir, "live", 400L), "live-content");
            storage.flush();

            // Total 4 entries (p1@200, p2@200, p3@300, live@400) into capacity 3 -> p1@200 evicted first.
            assertEquals(List.of("live", "p3", "p2"),
                    storage.recentNewestFirst().stream().map(TestEntry::id).toList());
            assertFalse(storage.containsId("p1"));
            assertFalse(Files.exists(p1), "Oldest persisted file must be evicted from disk");
            assertEquals("mid-2", storage.readContent(storage.get("p2").orElseThrow()).orElseThrow());
            assertEquals("new-3", storage.readContent(storage.get("p3").orElseThrow()).orElseThrow());
            assertEquals("live-content", storage.readContent(live).orElseThrow());
        }
    }

    @Nested
    @DisplayName("Filename sanitization")
    class FilenameSanitization {
        @ParameterizedTest(name = "sanitizeFilenameSegment({0}) -> {1}")
        @DisplayName("normalizes raw segment or returns fallback when blank or punctuation-only")
        @CsvSource(delimiter = '|', nullValues = {"<null>"}, value = {
                "<null>         | fallback",
                "'   '          | fallback",
                "'---'          | fallback",
                "'!!!'          | fallback",
                "'My File!@#'   | my-file",
                "'--ABC_1.2--'  | abc_1.2"
        })
        void sanitizesFilenameSegments(String raw, String expected) {
            assertEquals(expected, OffHeapFolderStorage.sanitizeFilenameSegment(raw, "fallback"));
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static TestEntry entry(Path dir, String id, long storedAtMs) {
        return new TestEntry(id, storedAtMs, dir.resolve(id + ".md"));
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private record TestEntry(String id, long storedAtMs, Path filePath) implements OffHeapFolderStorage.Entry {}
}
