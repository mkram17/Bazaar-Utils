package com.github.mkram17.bazaarutils.core.lifecycle;

import com.github.mkram17.bazaarutils.core.module.BazaarUtilsWorkerExecutor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("Lifecycle dispatchers & worker executor")
class LifecycleDispatchersTest {
    private static final Field ACTIVE_PROVIDERS_FIELD = resolveActiveProvidersField();

    private List<OnRegisterHudWidgets> savedProviders = List.of();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    @BeforeEach
    void saveProviders() throws IllegalAccessException {
        savedProviders = (List<OnRegisterHudWidgets>) ACTIVE_PROVIDERS_FIELD.get(null);
    }

    @AfterEach
    void restoreProviders() throws IllegalAccessException {
        ACTIVE_PROVIDERS_FIELD.set(null, savedProviders);
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("OnClientStopping.Dispatcher")
    class StoppingDispatcher {
        @Test
        void dispatchesHooksInReverseOrderAndIsolatesFailures() throws Exception {
            List<String> calls = new ArrayList<>();
            OnClientStopping.Dispatcher dispatcher = new OnClientStopping.Dispatcher(List.of(
                    client -> calls.add("first"),
                    client -> {
                        calls.add("middle-throws");
                        throw new IllegalStateException("stop boom");
                    },
                    client -> calls.add("last")
            ));

            invokeDispatch(dispatcher, Mockito.mock(Minecraft.class));
            assertEquals(List.of("last", "middle-throws", "first"), calls);
        }
    }

    @Nested
    @DisplayName("OnClientStarted.Dispatcher")
    class StartedDispatcher {
        @Test
        void dispatchesHooksInForwardOrderAndIsolatesFailures() throws Exception {
            List<String> calls = new ArrayList<>();
            OnClientStarted.Dispatcher dispatcher = new OnClientStarted.Dispatcher(List.of(
                    client -> calls.add("first"),
                    client -> {
                        calls.add("middle-throws");
                        throw new IllegalStateException("start boom");
                    },
                    client -> calls.add("last")
            ));

            invokeDispatch(dispatcher, Mockito.mock(Minecraft.class));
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

    @Nested
    @DisplayName("BazaarUtilsWorkerExecutor")
    class WorkerExecutor {
        @Test
        void sequentialIoRunsTasksFifoOnVirtualThreads() throws InterruptedException {
            Executor sequential = BazaarUtilsWorkerExecutor.newSequentialIo();
            List<Integer> observedOrder = Collections.synchronizedList(new ArrayList<>());
            List<String> threadNames = Collections.synchronizedList(new ArrayList<>());
            AtomicBoolean allVirtual = new AtomicBoolean(true);
            int taskCount = 16;
            CountDownLatch done = new CountDownLatch(taskCount);

            for (int i = 0; i < taskCount; i++) {
                int index = i;
                sequential.execute(() -> {
                    Thread current = Thread.currentThread();
                    allVirtual.compareAndSet(true, current.isVirtual());
                    threadNames.add(current.getName());
                    observedOrder.add(index);
                    done.countDown();
                });
            }

            assertTrue(done.await(5, TimeUnit.SECONDS));
            assertEquals(List.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15), observedOrder);
            assertTrue(allVirtual.get());
            assertTrue(threadNames.stream().allMatch(name -> name.startsWith("BazaarUtils-IO-")));
        }

        @Test
        void sharedExecutorRunsOnNamedDaemonPlatformThread() throws InterruptedException {
            CountDownLatch done = new CountDownLatch(1);
            AtomicReference<String> threadName = new AtomicReference<>();
            AtomicBoolean daemon = new AtomicBoolean();
            AtomicBoolean virtual = new AtomicBoolean(true);

            BazaarUtilsWorkerExecutor.shared().execute(() -> {
                Thread current = Thread.currentThread();
                threadName.set(current.getName());
                daemon.set(current.isDaemon());
                virtual.set(current.isVirtual());
                done.countDown();
            });

            assertTrue(done.await(5, TimeUnit.SECONDS));
            assertEquals("BazaarUtils-Worker", threadName.get());
            assertTrue(daemon.get());
            assertFalse(virtual.get());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static void invokeDispatch(Object dispatcher, Minecraft client) throws Exception {
        Method dispatch = dispatcher.getClass().getDeclaredMethod("dispatch", Minecraft.class);
        dispatch.setAccessible(true);
        try {
            dispatch.invoke(dispatcher, client);
        } catch (InvocationTargetException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof Exception ex) {
                throw ex;
            }
            throw new AssertionError(cause);
        }
    }

    private static Field resolveActiveProvidersField() {
        try {
            Field f = OnRegisterHudWidgets.Dispatcher.class.getDeclaredField("activeProviders");
            f.setAccessible(true);
            return f;
        } catch (NoSuchFieldException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }
}
