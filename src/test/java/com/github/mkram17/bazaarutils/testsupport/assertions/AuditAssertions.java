package com.github.mkram17.bazaarutils.testsupport.assertions;

import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderResolutionAudit;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Domain-level JUnit assertions for {@link OrderResolutionAudit} entries and debug dumps. */
public final class AuditAssertions {
    private AuditAssertions() {}

    // ── Public API ────────────────────────────────────────────────────────

    public static void assertNoEntries(@NotNull List<OrderResolutionAudit.Entry> entries) {
        assertTrue(entries.isEmpty(), () -> "Expected no audit entries, found " + entries);
    }

    public static @NotNull OrderResolutionAudit.Entry assertEntry(
            @NotNull OrderResolutionAudit.Entry entry,
            @NotNull String expectedSource,
            @NotNull String expectedPath,
            @NotNull String expectedSummary,
            @Nullable UUID expectedOrderId
    ) {
        assertEquals(expectedSource, entry.source(), "Unexpected audit source");
        assertEquals(expectedPath, entry.path(), "Unexpected audit path");
        assertEquals(expectedSummary, entry.summary(), "Unexpected audit summary");
        if (expectedOrderId != null) {
            assertNotNull(entry.order(), "Expected order on audit entry");
            assertEquals(expectedOrderId, entry.order().id(), "Unexpected audit order ID");
        }
        return entry;
    }

    public static @NotNull OrderResolutionAudit.Entry assertSingleEntry(
            @NotNull List<OrderResolutionAudit.Entry> entries,
            @NotNull String expectedPath,
            @NotNull String expectedSummary
    ) {
        assertEquals(1, entries.size(), () -> "Expected 1 audit entry, found " + entries);
        OrderResolutionAudit.Entry entry = entries.getFirst();
        assertEquals(expectedPath, entry.path(), "Unexpected audit path");
        assertEquals(expectedSummary, entry.summary(), "Unexpected audit summary");
        return entry;
    }

    public static @NotNull OrderResolutionAudit.Entry assertSingleEntry(
            @NotNull List<OrderResolutionAudit.Entry> entries,
            @NotNull String expectedSource,
            @NotNull String expectedPath,
            @NotNull String expectedSummary,
            @Nullable UUID expectedOrderId
    ) {
        assertEquals(1, entries.size(), () -> "Expected 1 audit entry, found " + entries);
        return assertEntry(entries.getFirst(), expectedSource, expectedPath, expectedSummary, expectedOrderId);
    }

    public static @NotNull OrderResolutionAudit.Entry assertContainsEntry(
            @NotNull List<OrderResolutionAudit.Entry> entries,
            @NotNull String expectedPath,
            @NotNull String expectedSummary
    ) {
        return entries.stream()
                .filter(entry -> expectedPath.equals(entry.path()) && expectedSummary.equals(entry.summary()))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "Expected audit entry with path='" + expectedPath
                                + "' and summary='" + expectedSummary
                                + "', but entries were: " + entries));
    }

    public static @NotNull OrderResolutionAudit.Entry assertContainsEntry(
            @NotNull List<OrderResolutionAudit.Entry> entries,
            @NotNull String expectedSource,
            @NotNull String expectedPath,
            @NotNull String expectedSummary,
            @Nullable UUID expectedOrderId
    ) {
        return entries.stream()
                .filter(entry -> expectedSource.equals(entry.source())
                        && expectedPath.equals(entry.path())
                        && expectedSummary.equals(entry.summary())
                        && (expectedOrderId == null
                        || (entry.order() != null && expectedOrderId.equals(entry.order().id()))))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "Expected audit entry with source='" + expectedSource
                                + "', path='" + expectedPath
                                + "', summary='" + expectedSummary
                                + "', orderId=" + expectedOrderId
                                + ", but entries were: " + entries));
    }

    public static @NotNull OrderResolutionAudit.Entry assertSingleFlipEntry(
            @NotNull List<OrderResolutionAudit.Entry> entries,
            @NotNull String expectedSource,
            @NotNull String expectedPath,
            @NotNull String expectedSummary,
            @NotNull UUID expectedBuyId,
            @NotNull UUID expectedNewSellId
    ) {
        assertEquals(1, entries.size(), () -> "Expected 1 flip audit entry, found " + entries);
        OrderResolutionAudit.Entry entry = entries.getFirst();
        assertEquals(expectedSource, entry.source(), "Unexpected flip audit source");
        assertEquals(expectedSummary, entry.summary(), "Unexpected flip audit summary");
        assertFlipEntry(entry, expectedPath, expectedBuyId, expectedNewSellId);
        return entry;
    }

    public static void assertFlipEntry(
            @NotNull OrderResolutionAudit.Entry entry,
            @NotNull String expectedPath,
            @NotNull UUID expectedBuyId,
            @NotNull UUID expectedNewSellId
    ) {
        assertEquals(expectedPath, entry.path(), "Unexpected flip audit path");
        assertEquals(expectedBuyId, entry.order().id(), "Unexpected primary buy order ID");
        assertNotNull(entry.secondaryOrder(), "Expected secondaryOrder on flip audit entry");
        assertEquals(expectedNewSellId, entry.secondaryOrder().id(), "Unexpected secondary new-sell order ID");
    }

    public static void assertDumpContains(@NotNull String dumpBody, @NotNull String... expectedSnippets) {
        for (String snippet : expectedSnippets) {
            assertTrue(
                    dumpBody.contains(snippet),
                    () -> "Expected audit debug dump to contain '" + snippet + "'\nActual dump:\n" + dumpBody);
        }
    }
}
