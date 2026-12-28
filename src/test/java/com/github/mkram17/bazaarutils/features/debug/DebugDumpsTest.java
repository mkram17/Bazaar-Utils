package com.github.mkram17.bazaarutils.features.debug;

import com.github.mkram17.bazaarutils.utils.BoundedHistory;
import com.github.mkram17.bazaarutils.utils.debug.DebugBuilder;
import com.github.mkram17.bazaarutils.utils.debug.DebugDocument.ActionLink;
import com.github.mkram17.bazaarutils.utils.debug.DebugDocument.Node;
import com.github.mkram17.bazaarutils.utils.debug.DebugDocument;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.DebugScreenSnapshot;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("DebugDumps")
class DebugDumpsTest {
    @AfterEach
    void resetDefaultResolver() {
        ErrorReport.setDefaultResolver(null);
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Test
    void ordersEntriesByCanonicalTopicOrdinalAndFiltersBundledTopics() {
        List<DebugDumpEntry> shuffled = new ArrayList<>(
                Arrays.stream(DebugDumpTopic.values())
                        .map(DebugDumpsTest::stubEntry)
                        .toList()
        );
        Collections.reverse(shuffled);

        DebugDumps dumps = new DebugDumps(shuffled);

        assertTrue(dumps.validationErrors().isEmpty());
        assertEquals(
                Arrays.asList(DebugDumpTopic.values()),
                dumps.all().stream().map(DebugDumpEntry::topic).toList()
        );
        assertEquals(
                Arrays.stream(DebugDumpTopic.values()).filter(DebugDumpTopic::isBundled).toList(),
                dumps.bundled().stream().map(DebugDumpEntry::topic).toList()
        );
        assertFalse(dumps.bundled().stream().map(DebugDumpEntry::topic).toList()
                .contains(DebugDumpTopic.SCREEN_ORDERS));
        assertFalse(dumps.bundled().stream().map(DebugDumpEntry::topic).toList()
                .contains(DebugDumpTopic.SCREEN_SELLABLE));
    }

    @Test
    void flagsMissingAndDuplicateTopicsAndThrowsWhenFailFastEnabled() {
        DebugDumps dumps = new DebugDumps(List.of(
                stubEntry(DebugDumpTopic.GENERAL),
                stubEntry(DebugDumpTopic.GENERAL)
        ));

        assertEquals(2, dumps.validationErrors().size());
        assertTrue(dumps.validationErrors().stream().anyMatch(msg -> msg.contains("Duplicate DebugDumpEntry")));
        assertTrue(dumps.validationErrors().stream().anyMatch(msg -> msg.contains("Missing DebugDumpEntry")));

        IllegalStateException thrown = assertThrows(
                IllegalStateException.class,
                () -> dumps.validate(true)
        );
        assertTrue(thrown.getMessage().contains("DebugDumps validation failed"));

        // validate(false) logs validation errors without throwing.
        dumps.validate(false);
    }

    @Test
    void constructorInstallsDefaultErrorReportResolver() {
        DebugDumps dumps = new DebugDumps(List.of(stubEntry(DebugDumpTopic.GENERAL)));

        String rendered = ErrorReport.create()
                .attach(DebugDumpTopic.GENERAL)
                .render("test-source", "sample failure", null);

        assertTrue(rendered.contains("Topic: general"));
        assertTrue(dumps.byTopic(DebugDumpTopic.GENERAL).isPresent());
    }

    @Test
    void keyedScreenEntryPrefersActiveSnapshotThenHistoryThenEmptyStatus() {
        BoundedHistory.Keyed<String, SampleSnapshot> history = BoundedHistory.keyed(4, SampleSnapshot::screenId);
        AtomicReference<Optional<SampleSnapshot>> active = new AtomicReference<>(Optional.empty());
        DebugDumpEntry.KeyedScreen<SampleSnapshot> entry = (DebugDumpEntry.KeyedScreen<SampleSnapshot>)
                DebugDumpTopic.SCREEN_ORDERS.keyedScreen(history.readOnly(), active::get);

        DebugDumps dumps = new DebugDumps(List.of(entry));

        DebugDocument emptyDoc = dumps.build(entry);
        assertEquals("Bazaar Utils - Screen: Orders", emptyDoc.title());
        assertTrue(emptyDoc.toPlainBody().contains("Status: No orders snapshot captured in this session"));
        assertNull(DebugDumps.inspectCommand("scr-42"));

        history.record(new SampleSnapshot("scr-42", "Orders", 1000L, "cached-orders"));
        DebugDocument cachedDoc = dumps.build(entry);
        assertEquals("Bazaar Utils - Screen: Orders [scr-42]", cachedDoc.title());
        assertTrue(cachedDoc.toPlainBody().contains("Label: cached-orders"));
        assertEquals("/bu debug screen orders scr-42", DebugDumps.inspectCommand("scr-42"));

        active.set(Optional.of(new SampleSnapshot("scr-99", "Orders", 2000L, "live-updated")));
        DebugDocument activeDoc = dumps.build(entry);
        assertEquals("Bazaar Utils - Screen: Orders", activeDoc.title());
        assertTrue(activeDoc.toPlainBody().contains("Label: live-updated"));

        DebugDocument historicalById = DebugDumps.buildForScreenId(entry, "scr-42");
        assertEquals("Bazaar Utils - Screen: Orders [scr-42]", historicalById.title());
        assertTrue(historicalById.toPlainBody().contains("Label: cached-orders"));
    }

    @Test
    void debugBuilderSupportsDynamicTitlesConditionalFieldsSectionsListsAndActionLinks() {
        int count = 3;
        ActionLink inspect = ActionLink.runCommand("[inspect]", "/bu debug screen orders scr-1", "Inspect screen");

        DebugDocument doc = DebugBuilder.build("Initial", dump -> {
            dump.title("Dynamic Title");
            dump.field("Name", "alpha");
            dump.section("Details", section -> section.field("Count", count));
            if (count > 10) {
                dump.field("Skipped", "nope");
            }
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
        Node.ItemList itemsNode = (Node.ItemList) doc.nodes().get(3);
        assertNotNull(itemsNode.items().getFirst().action());
        assertEquals("[inspect]", itemsNode.items().getFirst().action().label());
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static DebugDumpEntry stubEntry(@NotNull DebugDumpTopic topic) {
        return topic.live("Stub " + topic.key(), dump -> dump.field("Topic", topic.key()));
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private record SampleSnapshot(
            @NotNull String screenId,
            @NotNull String title,
            long capturedAtMs,
            @NotNull String label
    ) implements DebugScreenSnapshot {
        @Override
        public @NotNull String suggestionSummary() {
            return label;
        }

        @Override
        public void appendTo(@NotNull DebugBuilder dump) {
            dump.field("Label", label);
        }
    }
}
