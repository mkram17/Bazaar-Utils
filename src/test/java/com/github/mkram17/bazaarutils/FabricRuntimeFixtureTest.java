package com.github.mkram17.bazaarutils;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("FabricRuntimeFixture and TestEventBusFixture")
class FabricRuntimeFixtureTest {
    @Nested
    @DisplayName("Bootstrap and event sink isolation")
    class BootstrapAndIsolation {
        @Test
        @DisplayName("binds BazaarUtils.EVENT_BUS and creates an isolated temporary config directory")
        void coldInitializationBindsEventBusAndUsesIsolatedTempConfigDir() {
            try (var runtime = new FabricRuntimeFixture();
                 var eventBus = new TestEventBusFixture()) {
                assertNotNull(BazaarUtils.EVENT_BUS);
                assertTrue(Files.isDirectory(runtime.tempConfigDir()));
                assertEquals(runtime.tempConfigDir(), FabricLoader.getInstance().getConfigDir());
                assertTrue(eventBus.allEvents().isEmpty());
            }
        }

        @Test
        @DisplayName("swaps the active event sink across sequential fixtures without leaking events")
        void sequentialFixturesSwapEventSinkWithoutCrossTestLeakage() {
            List<BazaarDataUpdateEvent> firstSnapshot;
            try (var runtime = new FabricRuntimeFixture();
                 var first = new TestEventBusFixture()) {
                new BazaarDataUpdateEvent("TEST_FIRST", new BazaarDataOrigin.OrderPlaced(1_000L))
                        .post(BazaarUtils.EVENT_BUS);
                firstSnapshot = first.emittedEvents(BazaarDataUpdateEvent.class);
                assertEquals(1, firstSnapshot.size());
                assertEquals("TEST_FIRST", firstSnapshot.getFirst().getProductId());
            }

            try (var runtime = new FabricRuntimeFixture();
                 var second = new TestEventBusFixture()) {
                assertTrue(second.allEvents().isEmpty());
                new BazaarDataUpdateEvent("TEST_SECOND", new BazaarDataOrigin.OrderPlaced(2_000L))
                        .post(BazaarUtils.EVENT_BUS);

                var secondSnapshot = second.emittedEvents(BazaarDataUpdateEvent.class);
                assertEquals(1, secondSnapshot.size());
                assertEquals("TEST_SECOND", secondSnapshot.getFirst().getProductId());
                assertEquals(1, firstSnapshot.size());
            }
        }
    }

    @Nested
    @DisplayName("Real EventBus listener delivery")
    class ListenerDelivery {
        @Test
        @DisplayName("delivers posted events to registered listeners alongside sink capture")
        void realEventBusRegisterDeliversToListenersAlongsideSinkCapture() {
            var listener = new RecordingListener();
            Minecraft minecraftClient = Mockito.mock(Minecraft.class);
            try (var runtime = new FabricRuntimeFixture();
                 var eventBus = new TestEventBusFixture();
                 var minecraft = Mockito.mockStatic(Minecraft.class)) {
                minecraft.when(Minecraft::getInstance).thenReturn(minecraftClient);
                BazaarUtils.EVENT_BUS.register(listener);
                try {
                    var event = new BazaarDataUpdateEvent("TEST_DELIVERY", new BazaarDataOrigin.OrderPlaced(3_000L));
                    event.post(BazaarUtils.EVENT_BUS);

                    assertEquals(List.of(event), listener.received);
                    assertEquals(List.of(event), eventBus.emittedEvents(BazaarDataUpdateEvent.class));
                } finally {
                    BazaarUtils.EVENT_BUS.unregister(listener);
                }
            }
        }
    }

    public static final class RecordingListener {
        private final List<BazaarDataUpdateEvent> received = new ArrayList<>();

        @Subscription
        public void onUpdate(BazaarDataUpdateEvent event) {
            received.add(event);
        }
    }
}
