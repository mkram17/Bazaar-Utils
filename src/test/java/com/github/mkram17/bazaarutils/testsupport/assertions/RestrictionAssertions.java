package com.github.mkram17.bazaarutils.testsupport.assertions;

import com.github.mkram17.bazaarutils.utils.minecraft.components.CustomDataComponents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Domain assertions for restriction safety-click lore, custom count patches, and debug tooltips. */
public final class RestrictionAssertions {
    private RestrictionAssertions() {}

    // ── Public API ────────────────────────────────────────────────────────

    public static void assertSafetyClicksLore(
            @NotNull List<Component> actualLore,
            @NotNull String expectedName,
            int expectedRemaining,
            boolean expectAtModificationPrefix,
            @NotNull List<String> expectedBodyLines
    ) {
        assertEquals(3 + expectedBodyLines.size(), actualLore.size(),
                () -> "Unexpected lore line count: " + actualLore.stream().map(Component::getString).toList());
        assertEquals(expectedName, actualLore.get(0).getString());

        String expectedSafetyText = "Safety clicks remaining: " + expectedRemaining;
        Component safetyLine = actualLore.get(1);
        assertEquals(
                (expectAtModificationPrefix ? "₿ " : "") + expectedSafetyText,
                safetyLine.getString());

        Component styledTarget = expectAtModificationPrefix
                ? safetyLine.getSiblings().get(1)
                : safetyLine;
        assertEquals(expectedSafetyText, styledTarget.getString());
        Style style = styledTarget.getStyle();
        assertEquals(TextColor.fromLegacyFormat(ChatFormatting.YELLOW), style.getColor());
        assertFalse(style.isItalic(), "Safety clicks line should not be italic");
        assertFalse(style.isBold(), "Safety clicks line should not be bold");

        assertEquals("", actualLore.get(2).getString());
        for (int i = 0; i < expectedBodyLines.size(); i++) {
            assertEquals(expectedBodyLines.get(i), actualLore.get(3 + i).getString());
        }
    }

    public static void assertSafetyClicksPatch(@NotNull Optional<DataComponentPatch> patchOpt, int expectedRemaining) {
        assertTrue(patchOpt.isPresent(), "Expected a safety-clicks DataComponentPatch");
        assertNotNull(CustomDataComponents.CUSTOM_SIZE, "CustomDataComponents.CUSTOM_SIZE must be initialized");
        Optional<?> actual = patchOpt.get().entrySet().stream()
                .filter(entry -> entry.getKey() == CustomDataComponents.CUSTOM_SIZE)
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(Optional.empty());
        assertEquals(Optional.of(String.valueOf(expectedRemaining)), actual);
    }

    public static void assertNoPatch(@NotNull Optional<DataComponentPatch> patchOpt) {
        assertTrue(patchOpt.isEmpty(), () -> "Expected no DataComponentPatch but got: " + patchOpt);
    }

    public static void assertDebugTooltip(
            @NotNull List<Component> tooltip,
            int startIndex,
            @NotNull String expectedSummary,
            boolean expanded,
            @NotNull List<String> expectedRuleLines
    ) {
        assertEquals(startIndex + 2 + expectedRuleLines.size(), tooltip.size(),
                () -> "Unexpected debug tooltip lines: " + tooltip.stream().map(Component::getString).toList());
        assertEquals("", tooltip.get(startIndex).getString());

        String expectedBadge = expanded ? " [ALT]" : " [Alt]";
        assertEquals(expectedSummary + expectedBadge, tooltip.get(startIndex + 1).getString());

        for (int i = 0; i < expectedRuleLines.size(); i++) {
            assertEquals(" - " + expectedRuleLines.get(i), tooltip.get(startIndex + 2 + i).getString());
        }
    }
}
