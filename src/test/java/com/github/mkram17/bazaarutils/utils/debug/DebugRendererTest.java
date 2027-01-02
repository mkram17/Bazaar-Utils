package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.utils.FabricEnvironment;
import com.github.mkram17.bazaarutils.utils.bazaar.components.SellableItemList;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationBatchBuffer;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
                .field("Huge", new BigInteger("123456789012345678901234567890"))
                .field("Enum", SampleEnum.ACTIVE_ORDER)
                .field("StringRepresentable", NotificationBatchBuffer.FlushReason.MAX_WAIT_ELAPSED)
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
                Huge: 123456789012345678901234567890
                Enum: ACTIVE_ORDER
                StringRepresentable: max_wait_elapsed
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
    void supportsDebuggableItemsOptionalHelpersFaultIsolatedDetailsAndPlaceholders() {
        Debuggable.Item item = new Debuggable.Item() {
            @Override
            public Object debugHeader() {
                return "entry-a";
            }

            @Override
            public String debugHeaderSuffix() {
                return " (ok)";
            }

            @Override
            public void writeDebug(DebugBuilder out) {
                out.field("child", true);
            }
        };

        Path samplePath = Path.of("sample.json");
        DebugDocument document = DebugBuilder.build("Traits", dump -> dump
                .fieldIfPresent("OmittedNull", null)
                .fieldIfPresent("OmittedEmpty", Optional.empty())
                .fieldIfPresent("OmittedMapped", Optional.<String>empty(), String::toUpperCase)
                .fieldIfPresent("Included", Optional.of("yes"))
                .fieldIfPresent("Mapped", Optional.of("ok"), String::toUpperCase)
                .sectionIfPresent("SkippedSection", Optional.<String>empty(), (nested, val) -> nested.field("v", val))
                .sectionIfPresent("PresentSection", Optional.of("hi"), (nested, val) -> nested.field("v", val))
                .field("DescribableEnum", ErrorSource.of("data/book/remote/fetcher/fetch"))
                .field("Failure", new IllegalStateException("nope"))
                .field("Path", samplePath)
                .detail("Safe", () -> "computed")
                .detail("Broken", () -> {
                    throw new IllegalStateException("boom");
                })
                .listIfNonEmpty("Skipped", List.of())
                .list("Empty", List.of())
                .list("Items", List.of(item)));

        String expected = """
                # Traits
                Included: yes
                Mapped: OK
                PresentSection:
                  v: hi
                DescribableEnum: data/book/remote/fetcher/fetch
                Failure: IllegalStateException: nope
                Path: %s
                Safe: computed
                Broken: <error: IllegalStateException: boom>
                Empty:
                  - none
                Items:
                  - entry-a (ok)
                    child: true""".formatted(FabricEnvironment.sanitizePath(samplePath));
        assertEquals(expected, document.toPlainBody());

        DebugDocument.Node.ItemList emptyList = (DebugDocument.Node.ItemList) document.nodes().get(8);
        assertEquals(DebugDocument.Node.ValueKind.PLACEHOLDER, emptyList.items().getFirst().value().kind());
        assertEquals(DebugRenderer.Palette.OVERLAY0, emptyList.items().getFirst().value().kind().palette());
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

    @Test
    void rendersUntitledItemsAndSellableItemListViaDescribableAndDebuggable() {
        OrderInfo wheat = OrderInfo.of("Wheat", "WHEAT", TransactionType.Side.BUY, 12.5, 4, true);
        SellableItemList populated = new SellableItemList(
                List.of(wheat),
                Optional.of(new SellableItemList.OtherItems(10, 250.0))
        );

        assertEquals("0 items", SellableItemList.EMPTY.describe());
        assertEquals("1 items + other 10x (250 coins)", populated.describe());

        DebugDocument document = DebugBuilder.build("Sellable Check", dump -> dump
                .section("Empty (" + SellableItemList.EMPTY.describe() + ")", SellableItemList.EMPTY)
                .section("Populated (" + populated.describe() + ")", populated));

        String expected = """
                # Sellable Check
                Empty (0 items):
                  - empty
                Populated (1 items + other 10x (250 coins)):
                  - WHEAT 4x@12.5 (50 coins)
                  - Other items: 10x (250 coins)""";

        assertEquals(expected, document.toPlainBody());
    }

    @Test
    void debugBuilderSupportsDynamicTitlesConditionalFieldsSectionsListsAndActionLinks() {
        int count = 3;
        DebugDocument.ActionLink inspect = DebugDocument.ActionLink.runCommand(
                "[inspect]", "/bu debug bazaarutils:screen/orders scr-1", "Inspect screen");

        DebugDocument doc = DebugBuilder.build("Initial", dump -> {
            dump.title("Dynamic Title");
            dump.field("Name", "alpha");
            dump.section("Details", section -> section.field("Count", count));
            dump.list("Empty", List.of());
            dump.list("Items", "empty", list ->
                    list.item("entry-1", inspect, children -> children.field("Ok", true)));
        });

        String expected = """
                # Dynamic Title
                Name: alpha
                Details:
                  Count: 3
                Empty:
                  - none
                Items:
                  - entry-1
                    Ok: true""";

        assertEquals(expected, doc.toPlainBody());
        DebugDocument.Node.ItemList itemsNode = (DebugDocument.Node.ItemList) doc.nodes().get(3);
        assertNotNull(itemsNode.items().getFirst().action());
        assertEquals("[inspect]", itemsNode.items().getFirst().action().label());
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private enum SampleEnum {
        ACTIVE_ORDER
    }
}
