package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.core.Describable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("DebugRenderer & DebugBuilder")
class DebugRendererTest {
    @Test
    void rendersPlainBodyWithNestedSectionsListsAndValueNormalization() {
        Describable describable = () -> "CustomDescribable";
        DebugDocument document = DebugBuilder.build("Sample Dump", dump -> dump
                .field("NullValue", null)
                .field("EmptyOptional", Optional.empty())
                .field("PresentOptional", Optional.of("hello"))
                .field("FlagTrue", true)
                .field("FlagFalse", false)
                .field("Count", 42, " items")
                .field("Decimal", new BigDecimal("12.50"))
                .field("Enum", SampleEnum.ACTIVE_ORDER)
                .field("Describable", describable)
                .timestamp("NeverSeen", 0L)
                .section("Details", details -> details
                        .field("Nested", "value")
                        .list("EmptyList", List.of())
                        .list("Entries", List.of("first", "second"), (list, entry) ->
                                list.item(entry, children -> children.field("Length", entry.length())))));

        String plain = document.toPlainBody();
        String expected = """
                # Sample Dump
                NullValue: null
                EmptyOptional: none
                PresentOptional: hello
                FlagTrue: true
                FlagFalse: false
                Count: 42 items
                Decimal: 12.5
                Enum: ACTIVE_ORDER
                Describable: CustomDescribable
                NeverSeen: never
                Details:
                  Nested: value
                  EmptyList:
                    - none
                  Entries:
                    - first
                      Length: 5
                    - second
                      Length: 6""";

        assertEquals(expected, plain);
    }

    @Test
    void escapesTripleBackticksInMarkdownFence() {
        DebugDocument document = DebugBuilder.build(
                "Fence Test",
                dump -> dump.field("Payload", "before ``` after")
        );

        String markdown = document.toFencedMarkdown();
        assertTrue(markdown.startsWith("```yaml\n"));
        assertTrue(markdown.endsWith("\n```"));
        assertTrue(markdown.contains("Payload: before ``\u200B` after"));
    }

    @Test
    void bundlesChildDocumentsAsEmbeddedNodes() {
        DebugDocument first = DebugBuilder.build("First Topic", dump -> dump.field("Status", "ok"));
        DebugDocument second = DebugBuilder.build("Second Topic", dump -> dump.field("Count", 3));

        DebugDocument bundle = DebugDocument.bundle("Full Dump", List.of(first, second));
        String plain = bundle.toPlainBody();

        String expected = """
                # Full Dump
                First Topic:
                  Status: ok
                Second Topic:
                  Count: 3""";

        assertEquals(expected, plain);
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private enum SampleEnum {
        ACTIVE_ORDER
    }
}
