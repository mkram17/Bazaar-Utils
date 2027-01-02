package com.github.mkram17.bazaarutils.testsupport.assertions;

import com.github.mkram17.bazaarutils.utils.notifications.NotificationBusType;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationDispatcher;

import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import org.jetbrains.annotations.NotNull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/** Domain-level JUnit assertions for notification dispatch traces, clickable messages, and debug dumps. */
public final class NotificationAssertions {
    private NotificationAssertions() {}

    // ── Public API ────────────────────────────────────────────────────────

    public static @NotNull NotificationDispatcher.Trace.BusOutcome assertOutcome(
            @NotNull NotificationDispatcher.Trace trace,
            @NotNull NotificationBusType busType,
            @NotNull NotificationDispatcher.Trace.OutcomeStatus expectedStatus
    ) {
        NotificationDispatcher.Trace.BusOutcome outcome = trace.outcomes().stream()
                .filter(candidate -> candidate.busType() == busType)
                .findFirst()
                .orElseGet(() -> fail("Expected outcome for bus " + busType + " in trace: " + trace.describe()));
        assertEquals(
                expectedStatus,
                outcome.status(),
                () -> "Unexpected status for bus " + busType + " in trace: " + trace.describe());

        return outcome;
    }

    public static @NotNull NotificationDispatcher.Trace.BusOutcome assertOutcome(
            @NotNull NotificationDispatcher.Trace trace,
            @NotNull NotificationBusType busType,
            @NotNull NotificationDispatcher.Trace.OutcomeStatus expectedStatus,
            @NotNull String expectedDetailSubstring
    ) {
        NotificationDispatcher.Trace.BusOutcome outcome = assertOutcome(trace, busType, expectedStatus);
        assertNotNull(outcome.detail(), () -> "Expected non-null detail for bus " + busType + " in trace: " + trace.describe());
        assertTrue(
                outcome.detail().contains(expectedDetailSubstring),
                () -> "Expected detail containing '" + expectedDetailSubstring + "' for bus " + busType
                        + ", got '" + outcome.detail() + "'");

        return outcome;
    }

    public static @NotNull NotificationDispatcher.Trace.BusOutcome assertDelivered(@NotNull NotificationDispatcher.Trace trace, @NotNull NotificationBusType busType) {
        return assertOutcome(trace, busType, NotificationDispatcher.Trace.OutcomeStatus.DELIVERED);
    }

    public static @NotNull NotificationDispatcher.Trace.BusOutcome assertSkippedCondition(
            @NotNull NotificationDispatcher.Trace trace,
            @NotNull NotificationBusType busType,
            @NotNull String expectedReasonSubstring
    ) {
        return assertOutcome(trace, busType, NotificationDispatcher.Trace.OutcomeStatus.SKIPPED_CONDITION, expectedReasonSubstring);
    }

    public static void assertClickableCommand(@NotNull Component component, @NotNull String expectedCommand) {
        ClickEvent.RunCommand click = assertInstanceOf(
                ClickEvent.RunCommand.class,
                component.getStyle().getClickEvent(),
                () -> "Expected RunCommand click event on: " + component.getString());
        assertEquals(expectedCommand, click.command(), "Unexpected click command");
        assertInstanceOf(
                HoverEvent.ShowText.class,
                component.getStyle().getHoverEvent(),
                () -> "Expected ShowText hover event on: " + component.getString());
    }

    public static void assertNotClickable(@NotNull Component component) {
        assertNull(
                component.getStyle().getClickEvent(),
                () -> "Expected no click event on: " + component.getString());
    }

    public static void assertDumpContains(@NotNull String dumpBody, @NotNull String... expectedSnippets) {
        DebugDumpAssertions.assertLabeledDumpContains("notifications", dumpBody, expectedSnippets);
    }
}
