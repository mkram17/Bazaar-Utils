package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.utils.io.FileIO;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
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
    @DisplayName("Compact constructor summary normalization")
    class SummaryNormalization {
        @ParameterizedTest(name = "collapses whitespace -> \"{1}\"")
        @DisplayName("collapses newlines (including CRLF) and trims surrounding whitespace")
        @MethodSource("newlineSummaries")
        void collapsesNewlinesAndTrims(String raw, String expected) {
            assertEquals(expected, dumpWithSummary(raw).summary());
        }

        @Test
        @DisplayName("preserves 60-char summaries and truncates longer strings with ellipsis")
        void capsAtSixtyCharacters() {
            String exactlySixty = "a".repeat(60);
            assertEquals(exactlySixty, dumpWithSummary(exactlySixty).summary());

            String sixtyOne = "b".repeat(61);
            String truncated = dumpWithSummary(sixtyOne).summary();
            assertEquals(60, truncated.length());
            assertEquals("b".repeat(59) + "…", truncated);
        }

        static Stream<Arguments> newlineSummaries() {
            return Stream.of(
                    Arguments.of("  hello\nworld  ", "hello world"),
                    Arguments.of("  hello\r\nworld  ", "hello world"),
                    Arguments.of("a\t\t  b\n\nc", "a b c")
            );
        }
    }

    @Nested
    @DisplayName("Kind metadata, path resolution, and tooltips")
    class KindMetadata {
        @ParameterizedTest(name = "{0} -> label={1}, format={2}, color={3}, tier={4}, persistent={5}")
        @DisplayName("exposes label, format, color, tier, and persistence flag per Kind")
        @CsvSource(delimiter = '|', value = {
                "ERROR    | error    | MARKDOWN | RED   | PERSISTENT | true",
                "DEBUG    | debug    | MARKDOWN | GRAY  | SESSION    | false",
                "SNAPSHOT | snapshot | JSON     | AQUA  | SESSION    | false"
        })
        void exposesKindMetadata(
                CapturedDump.Kind kind,
                String label,
                FileIO.Format format,
                ChatFormatting color,
                CapturedDump.Tier tier,
                boolean persistent
        ) {
            assertEquals(label, kind.label());
            assertEquals(label, kind.getSerializedName());
            assertEquals(format, kind.format());
            assertEquals(format.extension(), kind.extension());
            assertEquals(color, kind.chatColor());
            assertEquals(tier, kind.tier());
            assertEquals(persistent, kind.isPersistent());
            assertEquals(Path.of("out", "item-1." + format.extension()), kind.resolvePath(Path.of("out"), "item-1"));
        }

        @Test
        @DisplayName("formats styled suggestion tooltip and exposes capturedAtMs as storedAtMs")
        void formatsTooltipAndTimestamp() {
            var dump = new CapturedDump(
                    "err-1",
                    CapturedDump.Kind.ERROR,
                    ErrorSource.of("data/book/remote/fetcher/fetch"),
                    "fetch failed",
                    987_654L,
                    1_234,
                    Path.of("err-1.md")
            );

            assertEquals(987_654L, dump.storedAtMs());
            Component tip = dump.suggestionTooltip(987_654L + 5_000L);
            assertEquals(TextColor.fromLegacyFormat(ChatFormatting.RED), tip.getStyle().getColor());
            String text = tip.getString();
            assertTrue(text.contains("[error] data/book/remote/fetcher/fetch — fetch failed"), text);
            assertTrue(text.contains("5s ago"), text);
            assertTrue(text.contains("1,234 chars"), text);
        }
    }

    private static CapturedDump dumpWithSummary(String rawSummary) {
        return new CapturedDump(
                "id-1",
                CapturedDump.Kind.DEBUG,
                DebugDumpTopic.of("system/general", "General"),
                rawSummary,
                1_000L,
                10,
                Path.of("id-1.md")
        );
    }
}
