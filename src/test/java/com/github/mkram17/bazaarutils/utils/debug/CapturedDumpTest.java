package com.github.mkram17.bazaarutils.utils.debug;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.file.Path;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("CapturedDump")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CapturedDumpTest {
    @Nested
    @DisplayName("Source key sanitization")
    class SourceKeySanitization {
        @ParameterizedTest(name = "sanitizeSourceKey({0}) -> {1}")
        @DisplayName("normalizes source keys and falls back to 'dump' when empty or prefix-only")
        @CsvSource(delimiter = '|', nullValues = {"<null>"}, value = {
                "<null>                          | dump",
                "'  '                            | dump",
                "bazaar-utils                    | dump",
                "bazaarutils                     | dump",
                "bazaar-utils-bazaarutils-Api_Snap | api_snap",
                "--FOO--Bar!                     | foo--bar",
                "--FOO!@#Bar--                    | foo-bar"
        })
        void sanitizesSourceKeys(String raw, String expected) {
            assertEquals(expected, CapturedDump.sanitizeSourceKey(raw));
        }
    }

    @Nested
    @DisplayName("Summary truncation")
    class SummaryTruncation {
        @ParameterizedTest(name = "collapses line breaks -> \"{1}\"")
        @DisplayName("collapses newlines and trims surrounding whitespace")
        @MethodSource("newlineSummaries")
        void collapsesNewlinesAndTrims(String raw, String expected) {
            assertEquals(expected, CapturedDump.truncateSummary(raw));
        }

        @Test
        @DisplayName("preserves 60-char summaries and truncates longer strings with ellipsis")
        void capsAtSixtyCharacters() {
            String exactlySixty = "a".repeat(60);
            assertEquals(exactlySixty, CapturedDump.truncateSummary(exactlySixty));

            String sixtyOne = "b".repeat(61);
            String truncated = CapturedDump.truncateSummary(sixtyOne);
            assertEquals(60, truncated.length());
            assertEquals("b".repeat(59) + "…", truncated);
        }

        static Stream<Arguments> newlineSummaries() {
            return Stream.of(
                    Arguments.of("  hello\nworld  ", "hello world"),
                    Arguments.of("  hello\r\nworld  ", "hello  world")
            );
        }
    }

    @Nested
    @DisplayName("Kind metadata and entry contract")
    class KindMetadata {
        @ParameterizedTest(name = "{0} -> label={1}, ext={2}, persistent={3}")
        @DisplayName("exposes label, extension, and persistence flag per Kind")
        @CsvSource(delimiter = '|', value = {
                "ERROR    | error    | md   | true",
                "DEBUG    | debug    | md   | false",
                "SNAPSHOT | snapshot | json | false"
        })
        void exposesKindMetadata(CapturedDump.Kind kind, String label, String extension, boolean persistent) {
            assertEquals(label, kind.label());
            assertEquals(extension, kind.extension());
            assertEquals(persistent, kind.isPersistent());
        }

        @Test
        @DisplayName("exposes createdAtMs as OffHeapFolderStorage storedAtMs")
        void matchesEntryTimestampContract() {
            var dump = new CapturedDump(
                    "err-1",
                    CapturedDump.Kind.ERROR,
                    "orders",
                    "summary",
                    987_654L,
                    120,
                    Path.of("err-1.md")
            );

            assertEquals(987_654L, dump.storedAtMs());
        }
    }
}
