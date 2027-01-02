package com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets;

import com.github.mkram17.bazaarutils.core.lifecycle.OnRegisterHudWidgets;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.mixins.accessors.ScreenAccessor;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;

import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("WidgetManager — lifecycle mounting, deferral, and refresh")
class WidgetManagerTest {
    @Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @Order(2)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    private MockedStatic<OnRegisterHudWidgets> hudWidgetsMock;
    private AtomicInteger materializeCount;
    private List<AbstractWidget> nextWidgets;

    @BeforeEach
    void setUp() {
        eventBus.register(new WidgetManager());
        materializeCount = new AtomicInteger();
        nextWidgets = new ArrayList<>();
        hudWidgetsMock = Mockito.mockStatic(
                OnRegisterHudWidgets.class,
                withSettings().strictness(Strictness.LENIENT));
        hudWidgetsMock.when(OnRegisterHudWidgets::materializeWidgets).thenAnswer(inv -> {
            materializeCount.incrementAndGet();
            return List.copyOf(nextWidgets);
        });
    }

    @AfterEach
    void tearDown() {
        eventBus.post(new ScreenChangeEvent.Post(null, null));
        if (hudWidgetsMock != null) {
            hudWidgetsMock.close();
        }
    }

    @Test
    @DisplayName("mounts on non-container screen, defers ContainerScreen until ContainerLoadedEvent, and cleans up on screen exit")
    void mountsDefersAndCleansUpAcrossScreenTransitions() {
        AbstractWidget modWidget = mock(AbstractWidget.class, withSettings().extraInterfaces(BazaarUtilsWidget.class).stubOnly());
        AbstractWidget foreignWidget = mock(AbstractWidget.class, withSettings().stubOnly());
        nextWidgets = List.of(modWidget);

        // Non-container screen mounts immediately and preserves foreign widgets on removal.
        List<GuiEventListener> plainChildren = new ArrayList<>(List.of(foreignWidget));
        Screen plainScreen = mockAccessorScreen(Screen.class, plainChildren);

        eventBus.post(new ScreenChangeEvent.Post(null, plainScreen));
        assertEquals(List.of(foreignWidget, modWidget), plainChildren);

        // Transitioning to a ContainerScreen removes mod widget from old screen and defers mounting.
        List<GuiEventListener> containerChildren = new ArrayList<>(List.of(foreignWidget));
        ContainerScreen containerScreen = mockAccessorScreen(ContainerScreen.class, containerChildren);

        eventBus.post(new ScreenChangeEvent.Post(plainScreen, containerScreen));
        assertEquals(List.of(foreignWidget), plainChildren);
        assertEquals(List.of(foreignWidget), containerChildren);
        assertEquals(1, materializeCount.get());

        // ContainerLoadedEvent mounts widgets onto the container screen.
        StubContainer stub = StubContainer.chest(3);
        eventBus.post(new ContainerLoadedEvent(
                containerScreen, BazaarScreenType.MAIN_PAGE, stub, Component.literal("Bazaar"), List.of(), List.of()));
        assertEquals(List.of(foreignWidget, modWidget), containerChildren);
        assertEquals(2, materializeCount.get());

        // Null new screen cleans up old screen cleanly.
        eventBus.post(new ScreenChangeEvent.Post(containerScreen, null));
        assertEquals(List.of(foreignWidget), containerChildren);
        assertDoesNotThrow(WidgetManager::refresh);
        assertEquals(2, materializeCount.get());
    }

    @Test
    @DisplayName("refresh re-mounts BazaarUtilsWidgets while preserving non-mod widgets")
    void refreshReMountsModWidgetsAndPreservesForeignWidgets() {
        AbstractWidget firstMod = mock(AbstractWidget.class, withSettings().extraInterfaces(BazaarUtilsWidget.class).stubOnly());
        AbstractWidget secondMod = mock(AbstractWidget.class, withSettings().extraInterfaces(BazaarUtilsWidget.class).stubOnly());
        AbstractWidget foreignWidget = mock(AbstractWidget.class, withSettings().stubOnly());

        List<GuiEventListener> children = new ArrayList<>(List.of(foreignWidget));
        Screen screen = mockAccessorScreen(Screen.class, children);

        nextWidgets = List.of(firstMod);
        eventBus.post(new ScreenChangeEvent.Post(null, screen));
        assertTrue(children.contains(firstMod));
        assertTrue(children.contains(foreignWidget));

        nextWidgets = List.of(secondMod);
        WidgetManager.refresh();

        assertFalse(children.contains(firstMod));
        assertTrue(children.contains(secondMod));
        assertTrue(children.contains(foreignWidget));
        assertEquals(2, materializeCount.get());
    }

    private static <S extends Screen> S mockAccessorScreen(Class<S> type, List<GuiEventListener> children) {
        S screen = mock(type, withSettings().extraInterfaces(ScreenAccessor.class).strictness(Strictness.LENIENT));
        ScreenAccessor accessor = (ScreenAccessor) screen;
        Mockito.doAnswer(inv -> children).when(screen).children();
        Mockito.doAnswer(inv -> {
            children.add(inv.getArgument(0, GuiEventListener.class));
            return inv.getArgument(0);
        }).when(accessor).bazaarutils$addRenderableWidget(Mockito.any());
        Mockito.doAnswer(inv -> {
            children.remove(inv.getArgument(0, GuiEventListener.class));
            return null;
        }).when(accessor).bazaarutils$removeWidget(Mockito.any());

        return screen;
    }
}
