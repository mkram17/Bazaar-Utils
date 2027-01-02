package com.github.mkram17.bazaarutils.testsupport.assertions;

import org.jetbrains.annotations.NotNull;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Shared assertions for rendered debug dump bodies. */
public final class DebugDumpAssertions {
    private DebugDumpAssertions() {}

    // ── Public API ────────────────────────────────────────────────────────

    public static void assertLabeledDumpContains(
            @NotNull String dumpLabel,
            @NotNull String dumpBody,
            @NotNull String... expectedSnippets
    ) {
        for (String snippet : expectedSnippets) {
            assertTrue(
                    dumpBody.contains(snippet),
                    () -> "Expected " + dumpLabel + " debug dump to contain '" + snippet + "'\nActual dump:\n" + dumpBody);
        }
    }

    public static void assertDumpContains(@NotNull String dumpBody, @NotNull String... expectedSnippets) {
        assertLabeledDumpContains("debug", dumpBody, expectedSnippets);
    }
}
