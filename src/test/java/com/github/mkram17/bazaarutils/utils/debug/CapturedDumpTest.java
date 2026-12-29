package com.github.mkram17.bazaarutils.utils.debug;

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
    @DisplayName("Tooltips and timestamps")
    class TooltipsAndTimestamps {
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
