package com.github.mkram17.bazaarutils.utils.minecraft.item;

import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("SlotHighlight")
class SlotHighlightTest {
    private static final int HIGHLIGHT_COLOR = 0xAABBCCDD;

    @ParameterizedTest(name = "{0}")
    @EnumSource(SlotHighlight.HighlightStyle.class)
    @DisplayName("routes highlight color strictly to the configured channel")
    void routesColorToConfiguredChannel(SlotHighlight.HighlightStyle style) {
        SlotHighlight highlight = stub(style, Optional.of(HIGHLIGHT_COLOR));

        assertEquals(style == SlotHighlight.HighlightStyle.BACKGROUND ? Optional.of(HIGHLIGHT_COLOR) : Optional.empty(),
                highlight.backgroundColor(null, null));
        assertEquals(style == SlotHighlight.HighlightStyle.FOREGROUND ? Optional.of(HIGHLIGHT_COLOR) : Optional.empty(),
                highlight.foregroundColor(null, null));
        assertEquals(style == SlotHighlight.HighlightStyle.BORDER ? Optional.of(HIGHLIGHT_COLOR) : Optional.empty(),
                highlight.borderColor(null, null));
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(SlotHighlight.HighlightStyle.class)
    @DisplayName("returns empty on all channels when highlightColor is empty")
    void returnsEmptyWhenColorAbsent(SlotHighlight.HighlightStyle style) {
        SlotHighlight highlight = stub(style, Optional.empty());

        assertTrue(highlight.backgroundColor(null, null).isEmpty());
        assertTrue(highlight.foregroundColor(null, null).isEmpty());
        assertTrue(highlight.borderColor(null, null).isEmpty());
    }

    private static SlotHighlight stub(SlotHighlight.HighlightStyle style, Optional<Integer> color) {
        return new SlotHighlight() {
            @Override
            public boolean isEnabled() {
                return true;
            }

            @Override
            public @NotNull ScreenMatcher<BazaarScreenType> screenConstraints() {
                return ScreenMatcher.any(BazaarScreenType.class);
            }

            @Override
            public boolean appliesTo(@NotNull ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) {
                return true;
            }

            @Override
            public Optional<Integer> highlightColor(ItemStack stack, @Nullable Slot slot) {
                return color;
            }

            @Override
            public HighlightStyle getHighlightStyle() {
                return style;
            }
        };
    }
}
