package com.github.mkram17.bazaarutils.testsupport;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.module.RegistrationScope;

import net.hypixel.data.type.GameType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import tech.thatgravyboat.skyblockapi.api.SkyBlockAPI;
import tech.thatgravyboat.skyblockapi.api.events.base.EventBus;
import tech.thatgravyboat.skyblockapi.api.events.base.SkyBlockEvent;
import tech.thatgravyboat.skyblockapi.api.events.hypixel.ServerChangeEvent;
import tech.thatgravyboat.skyblockapi.api.events.location.ServerDisconnectEvent;
import tech.thatgravyboat.skyblockapi.api.location.LocationAPI;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Isolated SkyBlockAPI {@link EventBus} fixture handling both:
 * <ul>
 *   <li><b>Incoming dispatch</b>: a fresh per-test {@link EventBus} for registering {@code @Subscription}
 *       listeners (including {@code private} handlers) with real {@code @OnlyOnSkyBlock} /
 *       {@code @OnlyBazaarScreen} / {@code @TimePassed} predicate evaluation.</li>
 *   <li><b>Outgoing capture</b>: binds {@link BazaarUtils#EVENT_BUS} to a process-wide delegating
 *       {@link EventBus} spy whose {@code post} forwards every emitted {@link SkyBlockEvent} to this
 *       fixture's {@link #allEvents()} / {@link #emittedEvents(Class)} sink, while stubbing
 *       {@link RegistrationScope#wrap} so {@code BUListener} constructors never leak onto the global bus.</li>
 * </ul>
 *
 * <p>Requires {@link FabricRuntimeFixture} (or an active {@code FabricLoader} stub) before starting
 * so {@link LocationAPI} can initialize cleanly in headless tests.
 */
public final class TestEventBusFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private static final AtomicReference<List<SkyBlockEvent>> ACTIVE_SINK = new AtomicReference<>();
    private static final EventBus DELEGATING_BUS = createDelegatingBus();

    private static @Nullable EventBus locationBus;

    private final List<Object> registeredListeners = new ArrayList<>();
    private final List<SkyBlockEvent> capturedEvents = new CopyOnWriteArrayList<>();

    private @Nullable EventBus eventBus;

    private @Nullable MockedStatic<RegistrationScope> registrationScopeMock;
    private @Nullable MockedStatic<SkyBlockAPI> skyBlockApiMock;

    public TestEventBusFixture() {
        this(true);
    }

    private TestEventBusFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull TestEventBusFixture extension() {
        return new TestEventBusFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (eventBus != null) return;

        capturedEvents.clear();
        try {
            this.registrationScopeMock = Mockito.mockStatic(RegistrationScope.class, Mockito.CALLS_REAL_METHODS);
            this.registrationScopeMock.when(() -> RegistrationScope.wrap(Mockito.any(), Mockito.any()))
                    .thenAnswer(invocation -> invocation.getArgument(1) instanceof ScopedRegistration
                            ? invocation.callRealMethod()
                            : null);

            this.skyBlockApiMock = Mockito.mockStatic(SkyBlockAPI.class);
            this.skyBlockApiMock.when(SkyBlockAPI::getEventBus).thenReturn(DELEGATING_BUS);

            @SuppressWarnings("unused")
            EventBus initializedBus = BazaarUtils.EVENT_BUS;

            this.eventBus = new EventBus();
            applyOnSkyBlockState(true);
            ACTIVE_SINK.set(capturedEvents);
        } catch (Throwable failure) {
            close();
            throw failure;
        }
    }

    public <T> @NotNull T register(@NotNull T listener) {
        EventBus activeBus = requireBus();
        RegistrationScope.wrap(listener, new ScopedRegistration(() -> activeBus.register(listener)));
        registeredListeners.add(listener);

        return listener;
    }

    public void unregister(@NotNull Object listener) {
        EventBus activeBus = requireBus();
        activeBus.unregister(listener);
        registeredListeners.remove(listener);
    }

    public boolean post(@NotNull SkyBlockEvent event) {
        return event.post(requireBus());
    }

    public boolean post(@NotNull SkyBlockEvent event, @Nullable Object context) {
        return requireBus().post(event, context, null);
    }

    public void setOnSkyBlock(boolean onSkyBlock) {
        requireBus();
        applyOnSkyBlockState(onSkyBlock);
    }

    public @NotNull EventBus eventBus() {
        return requireBus();
    }

    public @NotNull List<SkyBlockEvent> allEvents() {
        return List.copyOf(capturedEvents);
    }

    public <E extends SkyBlockEvent> @NotNull List<E> emittedEvents(@NotNull Class<E> eventType) {
        return capturedEvents.stream()
                .filter(eventType::isInstance)
                .map(eventType::cast)
                .toList();
    }

    public void clearEvents() {
        capturedEvents.clear();
    }

    // ── JUnit Callbacks ───────────────────────────────────────────────────

    @Override
    public void beforeEach(ExtensionContext context) {
        start();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        close();
    }

    @Override
    public void close() {
        EventBus activeBus = eventBus;
        eventBus = null;
        try {
            if (activeBus != null) {
                for (Object listener : registeredListeners) {
                    activeBus.unregister(listener);
                }
            }

            registeredListeners.clear();
        } finally {
            ACTIVE_SINK.compareAndSet(capturedEvents, null);
            if (locationBus != null) {
                try {
                    applyOnSkyBlockState(false);
                } catch (Throwable ignored) {
                    // Ensure static mocks still tear down even if LocationAPI failed to initialize.
                }
            }

            closeSafely(skyBlockApiMock);
            skyBlockApiMock = null;
            closeSafely(registrationScopeMock);
            registrationScopeMock = null;
        }
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    static @NotNull EventBus delegatingBus() {
        return DELEGATING_BUS;
    }

    private @NotNull EventBus requireBus() {
        if (eventBus == null) {
            throw new IllegalStateException("TestEventBusFixture is not started");
        }

        return eventBus;
    }

    private static EventBus createDelegatingBus() {
        EventBus bus = Mockito.mock(
                EventBus.class,
                Mockito.withSettings()
                        .spiedInstance(new EventBus())
                        .defaultAnswer(Mockito.CALLS_REAL_METHODS)
                        .stubOnly());
        Mockito.doAnswer(invocation -> {
            SkyBlockEvent event = invocation.getArgument(0, SkyBlockEvent.class);
            List<SkyBlockEvent> sink = ACTIVE_SINK.get();
            if (sink != null && event != null) {
                sink.add(event);
            }

            return invocation.callRealMethod();
        }).when(bus).post(Mockito.any(), Mockito.any(), Mockito.any());

        return bus;
    }

    private static void applyOnSkyBlockState(boolean onSkyBlock) {
        EventBus bus = ensureLocationBus();
        List<SkyBlockEvent> previousSink = ACTIVE_SINK.getAndSet(null);
        try {
            if (onSkyBlock) {
                new ServerChangeEvent("test", GameType.SKYBLOCK, null, null, null).post(bus);
            } else {
                ServerDisconnectEvent.INSTANCE.post(bus);
            }
        } finally {
            ACTIVE_SINK.set(previousSink);
        }
    }

    private static EventBus ensureLocationBus() {
        EventBus bus = locationBus;
        if (bus != null) return bus;

        EventBus created = new EventBus();
        created.register(LocationAPI.INSTANCE);
        locationBus = created;

        return created;
    }

    private static void closeSafely(@Nullable AutoCloseable closeable) {
        if (closeable == null) return;
        try {
            closeable.close();
        } catch (Exception ignored) {
            // Ensure remaining static mocks still tear down cleanly.
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private record ScopedRegistration(Runnable action) implements Runnable {
        @Override
        public void run() {
            action.run();
        }
    }
}
