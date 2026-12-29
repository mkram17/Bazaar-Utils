package com.github.mkram17.bazaarutils.features.debug;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.utils.BoundedHistory;
import com.github.mkram17.bazaarutils.utils.debug.DebugBuilder;
import com.github.mkram17.bazaarutils.utils.debug.DebugDocument;
import com.github.mkram17.bazaarutils.utils.debug.DebugDocument.ActionLink;
import com.github.mkram17.bazaarutils.utils.debug.DebugDocument.Node;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.Debuggable;
import com.github.mkram17.bazaarutils.utils.debug.DiagnosticKey;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("DebugDumps")
class DebugDumpsTest {
    private static final DebugDumpTopic GENERAL = DebugDumpTopic.of("system/general", "General");
    private static final DebugDumpTopic API = DebugDumpTopic.of("data/api", "API");
    private static final DebugDumpTopic PROFILE = DebugDumpTopic.of("data/profile", "Profile");
    private static final DebugDumpTopic TAX = DebugDumpTopic.of("data/tax", "Tax");
    private static final DebugDumpTopic REQUESTS = DebugDumpTopic.of("orders/requests", "Request Buffer");
    private static final DebugDumpTopic RESOLUTION = DebugDumpTopic.of("orders/resolution", "Resolution");
    private static final DebugDumpTopic SCREEN_HISTORY = DebugDumpTopic.of("screen/history", "Screen: History");
    private static final DebugDumpTopic SCREEN_ORDERS = DebugDumpTopic.of("screen/orders", "Screen: Orders", false);
    private static final DebugDumpTopic SCREEN_SELLABLE = DebugDumpTopic.of("screen/sellable", "Screen: Sellable", false);
    private static final DebugDumpTopic NOTIFICATIONS = DebugDumpTopic.of("system/notifications", "Notifications");
    private static final DebugDumpTopic UPDATES = DebugDumpTopic.of("system/updates", "Updates");

    @AfterEach
    void resetDefaultResolver() {
        ErrorReport.setDefaultResolver(null);
    }

    @Test
    void preservesInjectedOrderAndFiltersBundledTopics() {
        DebugDumps dumps = new DebugDumps(List.of(
                stubEntry(SCREEN_SELLABLE),
                stubEntry(UPDATES),
                stubEntry(REQUESTS),
                stubEntry(GENERAL),
                stubEntry(API),
                stubEntry(SCREEN_ORDERS)
        ));

        assertTrue(dumps.validationErrors().isEmpty());
        assertEquals(
                List.of(SCREEN_SELLABLE, UPDATES, REQUESTS, GENERAL, API, SCREEN_ORDERS),
                dumps.all().stream().map(DebugDumpEntry::topic).toList()
        );
        assertEquals(
                List.of(UPDATES, REQUESTS, GENERAL, API),
                dumps.bundled().stream().map(DebugDumpEntry::topic).toList()
        );
    }

    @Test
    void flagsDuplicateReservedAndGroupCollisionTopicsAndThrowsWhenFailFastEnabled() {
        DebugDumpTopic reservedCopy = DebugDumpTopic.of("copy/foo", "Copy Foo");
        DebugDumpTopic colliding = DebugDumpTopic.of("orders/sub", "Orders Sub");
        DebugDumpTopic deeper = DebugDumpTopic.of("orders/sub/detail", "Orders Sub Detail");
        DebugDumpTopic reservedBundle = DebugDumpTopic.of(
                Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, "bundle/ignored"), "Ignored");

        DebugDumps dumps = new DebugDumps(List.of(
                stubEntry(GENERAL),
                stubEntry(GENERAL),
                stubEntry(reservedCopy),
                stubEntry(reservedBundle),
                stubEntry(colliding),
                stubEntry(deeper)
        ));

        assertEquals(4, dumps.validationErrors().size());
        assertTrue(dumps.validationErrors().stream().anyMatch(msg -> msg.contains("Duplicate DebugDumpEntry")));
        assertTrue(dumps.validationErrors().stream().anyMatch(msg -> msg.contains("Reserved DebugGroup id bazaarutils:copy")));
        assertTrue(dumps.validationErrors().stream().anyMatch(msg -> msg.contains("Reserved DebugGroup id bazaarutils:bundle")));
        assertTrue(dumps.validationErrors().stream().anyMatch(msg -> msg.contains("collides with derived group prefix")));
        assertTrue(dumps.groupById(DiagnosticKey.dump("copy").id()).isEmpty());
        assertTrue(dumps.groupById(DiagnosticKey.dump("bundle").id()).isEmpty());

        IllegalStateException thrown = assertThrows(
                IllegalStateException.class,
                () -> dumps.validate(true)
        );
        assertTrue(thrown.getMessage().contains("DebugDumps validation failed"));

        dumps.validate(false);
    }

    @Test
    void onModuleInitInstallsDefaultErrorReportResolverWithBaselineTopics() {
        DebugDumps dumps = new DebugDumps(List.of(
                stubEntry(GENERAL).includeInErrorReports(),
                stubEntry(API)
        ));
        dumps.onModuleInit();

        assertEquals(List.of(GENERAL.id()), dumps.baselineTopics());

        String rendered = ErrorReport.create()
                .render(ErrorSource.of("runtime/tick_scheduler"), "sample failure", null);

        assertTrue(rendered.contains("Topic: system/general"));
        assertFalse(rendered.contains("Topic: data/api"));
        assertTrue(dumps.byTopic(GENERAL).isPresent());
        assertTrue(dumps.byId(GENERAL.id()).isPresent());
    }

    @Test
    void resolvesAutoDerivedGroupsAsBundlesAndSingleBundledTopicDirectly() {
        DebugDumps dumps = new DebugDumps(List.of(
                stubEntry(GENERAL),
                stubEntry(API),
                stubEntry(PROFILE),
                stubEntry(TAX),
                stubEntry(REQUESTS),
                stubEntry(RESOLUTION),
                stubEntry(SCREEN_HISTORY),
                stubEntry(SCREEN_ORDERS),
                stubEntry(SCREEN_SELLABLE),
                stubEntry(NOTIFICATIONS),
                stubEntry(UPDATES)
        ));

        DebugDumps.ResolvedDump ordersBundle = dumps.resolveGroup(DiagnosticKey.dump("orders").id()).orElseThrow();
        assertEquals(DiagnosticKey.dump("orders").id(), ordersBundle.key().id());
        assertEquals("Bazaar Utils - Orders Bundle", ordersBundle.document().title());
        assertEquals(2, ordersBundle.document().nodes().size());
        assertTrue(ordersBundle.document().toPlainBody().contains("Topic: orders/requests"));
        assertTrue(ordersBundle.document().toPlainBody().contains("Topic: orders/resolution"));

        DebugDumps.ResolvedDump dataBundle = dumps.resolveGroup(DiagnosticKey.dump("data").id()).orElseThrow();
        assertEquals(DiagnosticKey.dump("data").id(), dataBundle.key().id());
        assertEquals(3, dataBundle.document().nodes().size());

        DebugDumps.ResolvedDump systemBundle = dumps.resolveGroup(DiagnosticKey.dump("system").id()).orElseThrow();
        assertEquals(DiagnosticKey.dump("system").id(), systemBundle.key().id());
        assertEquals(3, systemBundle.document().nodes().size());

        DebugDumps.ResolvedDump screenSingle = dumps.resolveGroup(DiagnosticKey.dump("screen").id()).orElseThrow();
        assertEquals(SCREEN_HISTORY, screenSingle.key());
        assertEquals("Stub screen/history", screenSingle.document().title());
    }

    @Test
    void keyedScreenEntryPrefersActiveSnapshotThenHistoryThenEmptyStatus() {
        BoundedHistory.Keyed<String, SampleSnapshot> history = BoundedHistory.keyed(4, SampleSnapshot::screenId);
        AtomicReference<Optional<SampleSnapshot>> active = new AtomicReference<>(Optional.empty());
        DebugDumpEntry.KeyedScreen<SampleSnapshot> entry = DebugDumpEntry.keyedScreen(
                SCREEN_ORDERS,
                history.readOnly(),
                active::get
        );

        DebugDumps dumps = new DebugDumps(List.of(entry));

        DebugDocument emptyDoc = dumps.build(entry);
        assertEquals("Bazaar Utils - Screen: Orders", emptyDoc.title());
        assertTrue(emptyDoc.toPlainBody().contains("Status: No orders snapshot captured in this session"));
        assertTrue(dumps.inspectCommand("scr-42").isEmpty());

        history.record(new SampleSnapshot("scr-42", "Orders", 1000L, "cached-orders"));
        DebugDocument cachedDoc = dumps.build(entry);
        assertEquals("Bazaar Utils - Screen: Orders [scr-42]", cachedDoc.title());
        assertTrue(cachedDoc.toPlainBody().contains("Label: cached-orders"));
        assertEquals(Optional.of("/bu debug bazaarutils:screen/orders scr-42"), dumps.inspectCommand("scr-42"));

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
        ActionLink inspect = ActionLink.runCommand("[inspect]", "/bu debug bazaarutils:screen/orders scr-1", "Inspect screen");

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

    @Test
    void supportsComposableTitleSubtitleAndDebuggableLiveEntries() {
        Debuggable state = dump -> dump.field("ok", true);
        DebugDumpEntry.Live withSubtitle = DebugDumpEntry
                .live(REQUESTS, state)
                .withSubtitle("(last 10)");
        DebugDumpEntry.Live withCustomTitle = DebugDumpEntry
                .live(TAX, dump -> dump.subtitle("(custom)").field("rate", 1))
                .withTitle("Custom Tax");

        DebugDumps dumps = new DebugDumps(List.of(withSubtitle, withCustomTitle));

        DebugDocument requestsDoc = dumps.build(withSubtitle);
        assertEquals("Bazaar Utils - Request Buffer (last 10)", requestsDoc.title());
        assertTrue(requestsDoc.toPlainBody().contains("ok: true"));

        DebugDocument taxDoc = dumps.build(withCustomTitle);
        assertEquals("Custom Tax (custom)", taxDoc.title());
        assertTrue(taxDoc.toPlainBody().contains("rate: 1"));
    }

    @Test
    void supportsExtensionTopicsUnderCustomNamespaces() {
        DebugDumpTopic extensionTopic = DebugDumpTopic.of(
                Identifier.fromNamespaceAndPath("myaddon", "cache/entries"),
                "Addon Cache"
        );
        DebugDumps dumps = new DebugDumps(List.of(stubEntry(extensionTopic)));

        assertTrue(dumps.validationErrors().isEmpty());
        assertTrue(dumps.byId(extensionTopic.id()).isPresent());
        assertTrue(dumps.groupById(Identifier.fromNamespaceAndPath("myaddon", "cache")).isPresent());
        assertFalse(dumps.groupById(Identifier.fromNamespaceAndPath("myaddon", "missing")).isPresent());
    }

    private static DebugDumpEntry stubEntry(@NotNull DebugDumpTopic topic) {
        return DebugDumpEntry.live(topic, dump -> dump.field("Topic", topic.key()))
                .withTitle("Stub " + topic.key());
    }

    private record SampleSnapshot(
            @NotNull String screenId,
            @NotNull String title,
            long capturedAtMs,
            @NotNull String label
    ) implements Debuggable.ScreenSnapshot {
        @Override
        public @NotNull String suggestionSummary() {
            return label;
        }

        @Override
        public void writeDebug(@NotNull DebugBuilder dump) {
            dump.field("Label", label);
        }
    }
}
