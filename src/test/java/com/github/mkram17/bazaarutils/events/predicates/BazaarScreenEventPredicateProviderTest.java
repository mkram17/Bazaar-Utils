package com.github.mkram17.bazaarutils.events.predicates;

import com.github.mkram17.bazaarutils.events.minecraft.ContainerActionEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.utils.ScreenConstrained;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("BazaarScreenEventPredicateProvider")
class BazaarScreenEventPredicateProviderTest {
    @Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @Order(2)
    @RegisterExtension
    final BazaarScreenFixture screenFixture = BazaarScreenFixture.extension();

    @Order(3)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("ScreenScoped snapshot precedence and fallback")
    class ScreenScopedPrecedence {
        @Test
        @DisplayName("prefers ScreenScoped event ScreenContext over ScreenManager.currentOrNull() and falls back when null")
        void prefersEventSnapshotAndFallsBackWhenNull() {
            RecordingListener listener = eventBus.register(new RecordingListener());
            StubContainer container = StubContainer.chest(3);
            ContainerScreen ordersScreen = container.asContainerScreen();
            ContainerScreen mainScreen = container.asContainerScreen();

            // Active screen is MAIN_PAGE, but event snapshot says ORDERS_PAGE -> must match ORDERS_PAGE!
            screenFixture.setCurrentScreen(mainScreen, BazaarScreenType.MAIN_PAGE);
            ScreenContext ordersCtx = new ScreenContext(ordersScreen, BazaarScreenType.ORDERS_PAGE);
            eventBus.post(container.postClick(ordersCtx, 10));
            assertEquals(3, listener.hits.size());
            assertEquals(Set.of("orders", "bare", "exceptCatalog"), Set.copyOf(listener.hits));

            // Event with null ScreenContext falls back to ScreenManager.currentOrNull() (MAIN_PAGE).
            listener.hits.clear();
            eventBus.post(container.postClick(null, 10));
            assertTrue(listener.hits.contains("bare"));
            assertFalse(listener.hits.contains("orders"));
        }
    }

    @Nested
    @DisplayName("previous=true, bare @OnlyBazaarScreen, except(), and useConstraintsInterface")
    class ModesAndExclusions {
        @Test
        @DisplayName("matches previous=true from ScreenManager.find(oldScreen) and rejects non-transition or unknown screens")
        void matchesPreviousScreenTransitions() {
            RecordingListener listener = eventBus.register(new RecordingListener());
            Screen oldOrders = mock(Screen.class);
            Screen unknownScreen = mock(Screen.class);
            Screen nextScreen = mock(Screen.class);

            screenFixture.registerScreen(oldOrders, BazaarScreenType.ORDERS_PAGE);
            screenFixture.setCurrentScreen(nextScreen, BazaarScreenType.MAIN_PAGE);

            eventBus.post(new ScreenChangeEvent.Pre(oldOrders, nextScreen));
            assertEquals(List.of("prevOrders"), listener.hits);

            listener.hits.clear();
            eventBus.post(new ScreenChangeEvent.Pre(unknownScreen, nextScreen));
            assertTrue(listener.hits.isEmpty());

            eventBus.post(StubContainer.chest(3).postClick(null, 0));
            assertFalse(listener.hits.contains("prevOrders"));
        }

        @Test
        @DisplayName("treats bare @OnlyBazaarScreen as any() and applies except() including eager group inclusion")
        void treatsBareAsAnyAndAppliesExceptWithEagerGroups() {
            RecordingListener listener = eventBus.register(new RecordingListener());
            StubContainer container = StubContainer.chest(3);
            ContainerScreen screen = container.asContainerScreen();

            // PRODUCT_PAGE is included in eager CATALOG group, so except=CATALOG excludes it.
            ScreenContext productCtx = screenFixture.setCurrentScreen(screen, BazaarScreenType.PRODUCT_PAGE);
            eventBus.post(container.postClick(productCtx, 0));
            assertTrue(listener.hits.contains("bare"));
            assertFalse(listener.hits.contains("exceptCatalog"));

            listener.hits.clear();
            ContainerScreen ordersScreen = container.asContainerScreen();
            ScreenContext ordersCtx = screenFixture.setCurrentScreen(ordersScreen, BazaarScreenType.ORDERS_PAGE);
            eventBus.post(container.postClick(ordersCtx, 0));
            assertTrue(listener.hits.contains("bare"));
            assertTrue(listener.hits.contains("exceptCatalog"));
        }

        @Test
        @DisplayName("delegates useConstraintsInterface=true to ScreenConstrained while applying except() first")
        void delegatesUseConstraintsInterfaceWithExcept() {
            ConstrainedListener listener = eventBus.register(new ConstrainedListener());
            StubContainer container = StubContainer.chest(3);
            ContainerScreen screen = container.asContainerScreen();

            eventBus.post(container.postClick(new ScreenContext(screen, BazaarScreenType.MAIN_PAGE), 0));
            assertEquals(1, listener.hits);

            // Excluded by except=SEARCH_PAGE even though screenConstraints allows both MAIN_PAGE and SEARCH_PAGE.
            eventBus.post(container.postClick(new ScreenContext(screen, BazaarScreenType.SEARCH_PAGE), 0));
            assertEquals(1, listener.hits);

            eventBus.post(container.postClick(new ScreenContext(screen, BazaarScreenType.ORDERS_PAGE), 0));
            assertEquals(1, listener.hits);
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    public static final class RecordingListener {
        private final List<String> hits = new ArrayList<>();

        @Subscription
        @OnlyBazaarScreen(BazaarScreenType.ORDERS_PAGE)
        void onOrders(@NotNull ContainerActionEvent.Post event) {
            hits.add("orders");
        }

        @Subscription
        @OnlyBazaarScreen
        void onBare(@NotNull ContainerActionEvent.Post event) {
            hits.add("bare");
        }

        @Subscription
        @OnlyBazaarScreen(except = BazaarScreenType.CATALOG)
        void onExceptCatalog(@NotNull ContainerActionEvent.Post event) {
            hits.add("exceptCatalog");
        }

        @Subscription
        @OnlyBazaarScreen(value = BazaarScreenType.ORDERS_PAGE, previous = true)
        void onPrevOrders(@NotNull ScreenChangeEvent.Pre event) {
            hits.add("prevOrders");
        }
    }

    public static final class ConstrainedListener implements ScreenConstrained {
        private int hits;

        @Override
        public ScreenMatcher<BazaarScreenType> screenConstraints() {
            return BazaarScreenMatcher.of(BazaarScreenType.MAIN_PAGE, BazaarScreenType.SEARCH_PAGE);
        }

        @Subscription
        @OnlyBazaarScreen(useConstraintsInterface = true, except = BazaarScreenType.SEARCH_PAGE)
        void onEvent(@NotNull ContainerActionEvent.Post event) {
            hits++;
        }
    }
}
