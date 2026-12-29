package com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui;

import com.github.mkram17.bazaarutils.data.RenderedOrdersAPI;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.testsupport.FixtureCleanup;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenType;
import net.minecraft.client.gui.screens.Screen;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.AdditionalAnswers;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.quality.Strictness;

import java.lang.reflect.Constructor;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/**
 * Per-test isolation for {@link ScreenManager} and {@link RenderedOrdersAPI} backed by fresh,
 * real {@link ScreenManager} and {@link RenderedOrdersAPI.State} instances.
 */
public final class BazaarScreenFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private final Map<Screen, ScreenType> screenTypes = new IdentityHashMap<>();
    private final Map<Integer, Order> seededRenderedOrders = new LinkedHashMap<>();
    private final AtomicReference<ScreenManager> activeScreenManager = new AtomicReference<>();
    private final AtomicInteger orderLookupCount = new AtomicInteger();

    private @Nullable ScreenManager screenManager;
    private @Nullable RenderedOrdersAPI.State renderedOrders;

    private @Nullable MockedStatic<ScreenManager> screenManagerMock;
    private @Nullable MockedStatic<RenderedOrdersAPI> renderedOrdersMock;

    public BazaarScreenFixture() {
        this(true);
    }

    private BazaarScreenFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull BazaarScreenFixture extension() {
        return new BazaarScreenFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (screenManagerMock != null) return;

        try {
            ScreenManager manager = newScreenManager(screen -> Optional.ofNullable(screenTypes.get(screen)));
            this.screenManager = manager;
            this.activeScreenManager.set(manager);
            this.screenManagerMock = routeScreenManager(this.activeScreenManager);

            RenderedOrdersAPI.State state = new RenderedOrdersAPI.State();
            this.renderedOrders = state;
            this.renderedOrdersMock = routeRenderedOrdersApi(state, orderLookupCount);
        } catch (Throwable failure) {
            close();
            throw failure;
        }
    }

    public @NotNull ScreenContext setCurrentScreen(@NotNull Screen screen, @NotNull BazaarScreenType screenType) {
        screenTypes.put(screen, screenType);
        screenManager().setCurrentScreen(screen);
        return screenManager().current().orElseThrow();
    }

    public @NotNull ScreenContext registerScreen(@NotNull Screen screen, @NotNull BazaarScreenType screenType) {
        return setCurrentScreen(screen, screenType);
    }

    public @NotNull ScreenContext context(@NotNull BazaarScreenType screenType) {
        return setCurrentScreen(Mockito.mock(Screen.class), screenType);
    }

    public @NotNull BazaarScreenFixture clearCurrentScreen() {
        ScreenManager manager = newScreenManager(screen -> Optional.ofNullable(screenTypes.get(screen)));
        this.screenManager = manager;
        this.activeScreenManager.set(manager);
        return this;
    }

    public @NotNull String currentScreenId() {
        return screenManager().currentScreenId().orElse(ScreenManager.UNKNOWN_SCREEN_ID);
    }

    public @NotNull BazaarScreenFixture bindRenderedOrder(int slotIndex, @NotNull Order order) {
        ProfileKey activeProfile = ProfileKey.current().orElseThrow(() ->
                new IllegalStateException("Active ProfileKey is required to bind a rendered order"));
        seededRenderedOrders.put(slotIndex, order);
        renderedOrders().update(
                Map.copyOf(seededRenderedOrders),
                List.copyOf(seededRenderedOrders.values()),
                activeProfile,
                List.of(),
                List.of(),
                currentScreenId(),
                "Bazaar Orders");
        return this;
    }

    public @NotNull BazaarScreenFixture bindRenderedOrders(@NotNull Map<Integer, Order> ordersBySlot) {
        ProfileKey activeProfile = ProfileKey.current().orElseThrow(() ->
                new IllegalStateException("Active ProfileKey is required to bind rendered orders"));
        seededRenderedOrders.clear();
        seededRenderedOrders.putAll(ordersBySlot);
        renderedOrders().update(
                Map.copyOf(seededRenderedOrders),
                List.copyOf(seededRenderedOrders.values()),
                activeProfile,
                List.of(),
                List.of(),
                currentScreenId(),
                "Bazaar Orders");
        return this;
    }

    public @NotNull BazaarScreenFixture openEmptyOrdersPage() {
        ProfileKey activeProfile = ProfileKey.current().orElseThrow(() ->
                new IllegalStateException("Active ProfileKey is required to open an empty orders page"));
        seededRenderedOrders.clear();
        renderedOrders().update(
                Map.of(),
                List.of(),
                activeProfile,
                List.of(),
                List.of(),
                currentScreenId(),
                "Bazaar Orders");
        return this;
    }

    public @NotNull BazaarScreenFixture clearFrozenOrders() {
        seededRenderedOrders.clear();
        renderedOrders().clearFrozen();
        return this;
    }

    public @NotNull RenderedOrdersAPI.State renderedOrders() {
        if (renderedOrders == null) {
            throw new IllegalStateException("BazaarScreenFixture is not started");
        }
        return renderedOrders;
    }

    public int orderLookupCount() {
        return orderLookupCount.get();
    }

    public @NotNull BazaarScreenFixture resetLookupCounts() {
        orderLookupCount.set(0);
        return this;
    }

    // ── JUnit Callbacks ───────────────────────────────────────────────────

    @Override
    public void beforeEach(ExtensionContext context) {
        clearState();
        start();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        close();
    }

    @Override
    public void close() {
        MockedStatic<RenderedOrdersAPI> activeRenderedOrders = renderedOrdersMock;
        MockedStatic<ScreenManager> activeScreenManagerMock = screenManagerMock;
        renderedOrdersMock = null;
        renderedOrders = null;
        screenManagerMock = null;
        activeScreenManager.set(null);
        screenManager = null;
        try {
            FixtureCleanup.closeSafely(activeRenderedOrders, activeScreenManagerMock);
        } finally {
            clearState();
        }
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private @NotNull ScreenManager screenManager() {
        if (screenManager == null) {
            throw new IllegalStateException("BazaarScreenFixture is not started");
        }
        return screenManager;
    }

    private void clearState() {
        screenTypes.clear();
        seededRenderedOrders.clear();
        orderLookupCount.set(0);
    }

    private static MockedStatic<ScreenManager> routeScreenManager(@NotNull AtomicReference<ScreenManager> managerRef) {
        MockedStatic<ScreenManager> mock = Mockito.mockStatic(
                ScreenManager.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        try {
            mock.when(ScreenManager::getInstance).thenAnswer(invocation -> managerRef.get());
            mock.when(() -> ScreenManager.screenId(Mockito.any())).thenCallRealMethod();
            return mock;
        } catch (Throwable failure) {
            if (!mock.isClosed()) mock.close();
            throw failure;
        }
    }

    private static MockedStatic<RenderedOrdersAPI> routeRenderedOrdersApi(
            @NotNull RenderedOrdersAPI.State state,
            @NotNull AtomicInteger orderLookupCount
    ) {
        MockedStatic<RenderedOrdersAPI> mock = Mockito.mockStatic(
                RenderedOrdersAPI.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        try {
            mock.when(() -> RenderedOrdersAPI.get(Mockito.anyInt()))
                    .thenAnswer(invocation -> {
                        orderLookupCount.incrementAndGet();
                        return state.get(invocation.getArgument(0, Integer.class));
                    });
            mock.when(RenderedOrdersAPI::bySlot).thenAnswer(invocation -> state.bySlot());
            mock.when(RenderedOrdersAPI::orders).thenAnswer(invocation -> state.orders());
            mock.when(RenderedOrdersAPI::key).thenAnswer(invocation -> state.key());
            mock.when(RenderedOrdersAPI::isOpen).thenAnswer(invocation -> state.isOpen());
            mock.when(RenderedOrdersAPI::generation).thenAnswer(invocation -> state.generation());
            mock.when(() -> RenderedOrdersAPI.update(
                            Mockito.any(),
                            Mockito.any(),
                            Mockito.any(),
                            Mockito.any(),
                            Mockito.any(),
                            Mockito.anyString(),
                            Mockito.anyString()))
                    .thenAnswer(invocation -> forwardUpdate(state, invocation));
            mock.when(() -> RenderedOrdersAPI.projectRemoval(Mockito.any(), Mockito.any()))
                    .thenAnswer(AdditionalAnswers.answerVoid(state::projectRemoval));
            return mock;
        } catch (Throwable failure) {
            if (!mock.isClosed()) mock.close();
            throw failure;
        }
    }

    private static @Nullable Void forwardUpdate(
            @NotNull RenderedOrdersAPI.State state,
            @NotNull InvocationOnMock invocation
    ) {
        state.update(
                invocation.getArgument(0),
                invocation.getArgument(1),
                invocation.getArgument(2),
                invocation.getArgument(3),
                invocation.getArgument(4),
                invocation.getArgument(5),
                invocation.getArgument(6));
        return null;
    }

    private static @NotNull ScreenManager newScreenManager(
            @NotNull Function<Screen, Optional<ScreenType>> matcher
    ) {
        try {
            Constructor<ScreenManager> ctor = ScreenManager.class.getDeclaredConstructor(Function.class);
            ctor.setAccessible(true);
            return ctor.newInstance(matcher);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("Failed to construct isolated ScreenManager", exception);
        }
    }
}
