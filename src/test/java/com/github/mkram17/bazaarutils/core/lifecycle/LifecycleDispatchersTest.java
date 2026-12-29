package com.github.mkram17.bazaarutils.core.lifecycle;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;

@Tag("unit")
@DisplayName("Lifecycle dispatchers")
class LifecycleDispatchersTest {
    @AfterEach
    void clearHudWidgetProviders() {
        new OnRegisterHudWidgets.Dispatcher(List.of()).onModuleInit();
    }

    @Nested
    @DisplayName("OnClientStopping.Dispatcher")
    class StoppingDispatcher {
        @Test
        void dispatchesHooksInReverseOrderAndIsolatesFailures() {
            List<String> calls = new ArrayList<>();
            OnClientStopping.Dispatcher dispatcher = new OnClientStopping.Dispatcher(List.of(
                    client -> calls.add("first"),
                    client -> {
                        calls.add("middle-throws");
                        throw new IllegalStateException("stop boom");
                    },
                    client -> calls.add("last")
            ));

            dispatcher.dispatch(Mockito.mock(Minecraft.class));
            assertEquals(List.of("last", "middle-throws", "first"), calls);
        }
    }

    @Nested
    @DisplayName("OnClientStarted.Dispatcher")
    class StartedDispatcher {
        @Test
        void dispatchesHooksInForwardOrderAndIsolatesFailures() {
            List<String> calls = new ArrayList<>();
            OnClientStarted.Dispatcher dispatcher = new OnClientStarted.Dispatcher(List.of(
                    client -> calls.add("first"),
                    client -> {
                        calls.add("middle-throws");
                        throw new IllegalStateException("start boom");
                    },
                    client -> calls.add("last")
            ));

            dispatcher.dispatch(Mockito.mock(Minecraft.class));
            assertEquals(List.of("first", "middle-throws", "last"), calls);
        }
    }

    @Nested
    @DisplayName("OnRegisterHudWidgets.Dispatcher")
    class HudWidgetsDispatcher {
        @Test
        void materializesFreshWidgetsPerCallAndIsolatesThrowingProviders() {
            OnRegisterHudWidgets first = () -> List.of(Mockito.mock(AbstractWidget.class));
            OnRegisterHudWidgets failing = () -> {
                throw new IllegalStateException("widget boom");
            };
            OnRegisterHudWidgets second = () -> List.of(Mockito.mock(AbstractWidget.class));

            new OnRegisterHudWidgets.Dispatcher(List.of(first, failing, second)).onModuleInit();

            List<AbstractWidget> firstPass = OnRegisterHudWidgets.materializeWidgets();
            List<AbstractWidget> secondPass = OnRegisterHudWidgets.materializeWidgets();

            assertEquals(2, firstPass.size());
            assertEquals(2, secondPass.size());
            assertNotSame(firstPass.getFirst(), secondPass.getFirst());
            assertNotSame(firstPass.getLast(), secondPass.getLast());
        }
    }
}
