package com.github.mkram17.bazaarutils.utils.minecraft.gui;

import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.events.minecraft.SignOpenEvent;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.SignEditScreen;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("ScreenManager")
class ScreenManagerTest {
    @Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @Order(2)
    @RegisterExtension
    final MinecraftClientFixture minecraft = MinecraftClientFixture.extension();

    @Order(3)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void setUp() {
        eventBus.register(new ScreenManager(screen ->
                screen instanceof SignEditScreen
                        ? Optional.of(BazaarScreenType.BUY_ORDER_CUSTOM_AMOUNT_INPUT)
                        : Optional.empty()));
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("SignOpenEvent emission")
    class SignOpenEventEmission {
        @Test
        @DisplayName("emits SignOpenEvent with resolved ScreenContext on ScreenChangeEvent.Post when the sign is active")
        void emitsSignOpenEventForActiveSign() {
            SignEditScreen sign = mock(SignEditScreen.class);
            minecraft.withScreen(sign);

            eventBus.post(new ScreenChangeEvent.Pre(null, sign));
            eventBus.post(new ScreenChangeEvent.Post(null, sign));

            List<SignOpenEvent> events = eventBus.emittedEvents(SignOpenEvent.class);
            assertEquals(1, events.size());
            SignOpenEvent emitted = events.getFirst();
            assertSame(sign, emitted.getScreen());
            assertNotNull(emitted.getScreenContext());
            assertSame(sign, emitted.getScreenContext().screen());
            assertEquals(Optional.of(BazaarScreenType.BUY_ORDER_CUSTOM_AMOUNT_INPUT), emitted.getScreenContext().type());
        }

        @Test
        @DisplayName("suppresses SignOpenEvent when the sign is no longer the active screen at Post")
        void suppressesSignOpenEventWhenSignClosedBeforePost() {
            SignEditScreen sign = mock(SignEditScreen.class);

            eventBus.post(new ScreenChangeEvent.Pre(null, sign));
            minecraft.withScreen(null);
            eventBus.post(new ScreenChangeEvent.Post(null, sign));

            assertTrue(eventBus.emittedEvents(SignOpenEvent.class).isEmpty());
        }

        @Test
        @DisplayName("does not emit SignOpenEvent for non-sign screens")
        void doesNotEmitForNonSignScreens() {
            Screen otherScreen = mock(Screen.class);
            minecraft.withScreen(otherScreen);

            eventBus.post(new ScreenChangeEvent.Pre(null, otherScreen));
            eventBus.post(new ScreenChangeEvent.Post(null, otherScreen));

            assertTrue(eventBus.emittedEvents(SignOpenEvent.class).isEmpty());
        }
    }
}
