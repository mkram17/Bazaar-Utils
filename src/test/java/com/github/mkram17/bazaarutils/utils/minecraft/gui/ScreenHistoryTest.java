package com.github.mkram17.bazaarutils.utils.minecraft.gui;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import net.minecraft.client.gui.screens.Screen;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@Tag("unit")
@DisplayName("ScreenHistory")
@ExtendWith(MockitoExtension.class)
class ScreenHistoryTest {
    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("When empty")
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    class WhenEmpty {
        private final ScreenHistory history = new ScreenHistory();

        @Test
        @DisplayName("reports empty and zero size")
        void reportsEmptyAndZeroSize() {
            assertTrue(history.isEmpty());
            assertEquals(0, history.size());
        }

        @Test
        @DisplayName("returns null from peek and any depth")
        void returnsNullFromPeekAndAnyDepth() {
            assertNull(history.peek());
            assertNull(history.get(-1));
            assertNull(history.get(0));
        }

        @Test
        @DisplayName("renders an empty breadcrumb and visits no entries")
        void rendersEmptyBreadcrumbAndVisitsNoEntries() {
            assertEquals("", history.toBreadcrumb());

            List<ScreenContext> visited = new ArrayList<>();
            history.forEachFrom(visited::add);
            assertTrue(visited.isEmpty());
        }
    }

    @Nested
    @DisplayName("When wrapping beyond capacity")
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    class WhenWrappingBeyondCapacity {
        private final ScreenHistory history = new ScreenHistory();
        private final List<ScreenContext> pushed = new ArrayList<>();

        @BeforeAll
        void pushTenEntries() {
            for (int index = 1; index <= 10; index++) {
                ScreenContext entry = ctx("S" + index);
                pushed.add(entry);
                history.push(entry);
            }
        }

        @Test
        @DisplayName("retains eight most recent entries")
        void retainsEightMostRecentEntries() {
            assertFalse(history.isEmpty());
            assertEquals(8, history.size());
        }

        @Test
        @DisplayName("exposes newest entry at peek and depth zero and overwrites oldest")
        void exposesNewestAtZeroAndOverwritesOldest() {
            assertSame(pushed.get(9), history.peek());
            assertSame(pushed.get(9), history.get(0));
            assertSame(pushed.get(2), history.get(7));
        }

        @Test
        @DisplayName("returns null for out-of-range depths")
        void returnsNullForOutOfRangeDepths() {
            assertNull(history.get(8));
            assertNull(history.get(-1));
        }
    }

    @Nested
    @DisplayName("When replacing by depth")
    class WhenReplacingByDepth {
        private ScreenHistory history;
        private ScreenContext second;

        @BeforeEach
        void setUp() {
            history = new ScreenHistory();
            second = ctx("SECOND");
            history.push(ctx("FIRST"));
            history.push(second);
        }

        @Test
        @DisplayName("replaces entry at valid depth and ignores out-of-bounds indices")
        void replacesValidDepthAndIgnoresOutOfBounds() {
            ScreenContext replacement = ctx("REPLACED");

            history.set(1, replacement);
            history.set(-1, ctx("IGNORED"));
            history.set(2, ctx("IGNORED"));

            assertSame(second, history.get(0));
            assertSame(replacement, history.get(1));
        }
    }

    @Nested
    @DisplayName("When iterating older entries")
    class WhenIteratingOlderEntries {
        private ScreenHistory history;
        private ScreenContext oldest;
        private ScreenContext middle;

        @BeforeEach
        void setUp() {
            history = new ScreenHistory();
            oldest = ctx("OLDEST");
            middle = ctx("MIDDLE");
            history.push(oldest);
            history.push(middle);
            history.push(ctx("CURRENT"));
        }

        @Test
        @DisplayName("skips depth zero and visits older entries in reverse chronological order")
        void skipsDepthZeroAndVisitsOlderEntriesInOrder() {
            List<ScreenContext> visited = new ArrayList<>();
            history.forEachFrom(visited::add);

            assertEquals(List.of(middle, oldest), visited);
        }
    }

    @Nested
    @DisplayName("When formatting breadcrumbs")
    class WhenFormattingBreadcrumbs {
        private ScreenHistory history;

        @BeforeEach
        void setUp() {
            history = new ScreenHistory();
            history.push(null);
            history.push(ctx(null));
            history.push(ctx("ORDERS"));
        }

        @Test
        @DisplayName("renders named, unknown-type, and null contexts with separator")
        void rendersNamedUnknownAndNullContexts() {
            assertEquals("ORDERS › ??? › ???", history.toBreadcrumb());
        }

        @Test
        @DisplayName("resets state and breadcrumb on clear")
        void resetsStateAndBreadcrumbOnClear() {
            history.clear();

            assertTrue(history.isEmpty());
            assertEquals(0, history.size());
            assertNull(history.peek());
            assertEquals("", history.toBreadcrumb());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static ScreenContext ctx(String typeName) {
        ScreenType type = typeName == null ? null : ScreenType.named(typeName, screen -> true);
        return new ScreenContext(mock(Screen.class), type);
    }
}
