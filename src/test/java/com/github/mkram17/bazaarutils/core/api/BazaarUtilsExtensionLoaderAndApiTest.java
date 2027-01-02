package com.github.mkram17.bazaarutils.core.api;

import com.github.mkram17.bazaarutils.api.v1.BazaarUtilsAPI;
import com.github.mkram17.bazaarutils.api.v1.BazaarUtilsExtension;
import com.github.mkram17.bazaarutils.api.v1.BazaarUtilsExtensionContext;
import com.github.mkram17.bazaarutils.utils.FabricEnvironment;

import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.entrypoint.EntrypointContainer;
import net.fabricmc.loader.api.metadata.ModMetadata;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("BazaarUtilsExtensionLoader & BazaarUtilsAPI")
class BazaarUtilsExtensionLoaderAndApiTest {
    private BazaarUtilsApiProvider.State apiState;
    private BazaarUtilsApiProvider api;
    private BazaarUtilsExtensionLoader extensionLoader;
    private List<EntrypointContainer<BazaarUtilsExtension>> entrypoints = List.of();
    private MockedStatic<FabricEnvironment> envMock;

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void setUp() {
        apiState = new BazaarUtilsApiProvider.State();
        api = new BazaarUtilsApiProvider(apiState);
        extensionLoader = new BazaarUtilsExtensionLoader(apiState);
        entrypoints = List.of();

        envMock = Mockito.mockStatic(FabricEnvironment.class, Mockito.withSettings().strictness(Strictness.LENIENT));
        envMock.when(() -> FabricEnvironment.getEntrypoints(
                BazaarUtilsExtension.ENTRYPOINT_KEY,
                BazaarUtilsExtension.class
        )).thenAnswer(ignored -> entrypoints);
    }

    @AfterEach
    void tearDown() {
        if (envMock != null) {
            envMock.close();
            envMock = null;
        }
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("API ServiceLoader & State isolation contract")
    class ApiServiceLoaderContract {
        @Test
        @DisplayName("ServiceLoader resolves singleton matching API_VERSION and isolated State stays immutable")
        void serviceLoaderSingletonAndImmutableState() {
            BazaarUtilsAPI global = BazaarUtilsAPI.getInstance();
            assertSame(global, BazaarUtilsAPI.getInstance());
            assertEquals(BazaarUtilsAPI.API_VERSION, global.apiVersion());

            assertFalse(api.isInitialized());
            assertEquals(Set.of(), api.loadedExtensionModIds());

            apiState.recordExtensions(Map.of(
                    "ext_a/ExtA", new ExtensionStatus.Loaded("ext_a", "com.example.ExtA"),
                    "ext_b/ExtB", new ExtensionStatus.Loaded("ext_b", "com.example.ExtB"),
                    "ext_fail/<entrypoint>", new ExtensionStatus.Failed("ext_fail", "instantiate", "NoClassDefFoundError")
            ));
            apiState.markInitialized();

            assertTrue(api.isInitialized());
            assertEquals(Set.of("ext_a", "ext_b"), api.loadedExtensionModIds());
            assertEquals(3, apiState.extensionStatuses().size());
            assertThrows(UnsupportedOperationException.class, () -> api.loadedExtensionModIds().add("ext_c"));
            assertThrows(UnsupportedOperationException.class, () -> apiState.extensionStatuses().clear());
        }
    }

    @Nested
    @DisplayName("Extension discovery & ordering")
    class ExtensionDiscoveryAndOrdering {
        @Test
        @DisplayName("Orders extensions by priority, modId, then class name and isolates instantiation failures")
        void ordersExtensionsByPriorityThenModIdThenClassNameAndIsolatesInstantiationFailures() {
            List<String> order = new ArrayList<>();
            entrypoints = List.of(
                    container("zeta", new ZetaExtension(order)),
                    container("alpha", new AlphaSecondExtension(order)),
                    failingContainer("broken_ctor", new NoClassDefFoundError("missing/Dep")),
                    failingContainer("broken_runtime", new IllegalStateException("ctor failed")),
                    container("alpha", new AlphaFirstExtension(order)),
                    container("mid", new HighestExtension(order))
            );

            extensionLoader.onModuleInit();

            assertEquals(List.of("mid:highest", "alpha:A", "alpha:B", "zeta:Z"), order);
            assertTrue(api.isInitialized());
            assertEquals(Set.of("mid", "alpha", "zeta"), api.loadedExtensionModIds());

            Map<String, ExtensionStatus> statuses = apiState.extensionStatuses();
            assertEquals("instantiate", assertInstanceOf(ExtensionStatus.Failed.class, statuses.get("broken_ctor/<entrypoint>")).stage());
            assertEquals("instantiate", assertInstanceOf(ExtensionStatus.Failed.class, statuses.get("broken_runtime/<entrypoint>")).stage());
            assertInstanceOf(ExtensionStatus.Loaded.class, statuses.get("mid/BazaarUtilsExtensionLoaderAndApiTest$HighestExtension"));
            assertInstanceOf(ExtensionStatus.Loaded.class, statuses.get("alpha/BazaarUtilsExtensionLoaderAndApiTest$AlphaFirstExtension"));
            assertInstanceOf(ExtensionStatus.Loaded.class, statuses.get("alpha/BazaarUtilsExtensionLoaderAndApiTest$AlphaSecondExtension"));
            assertInstanceOf(ExtensionStatus.Loaded.class, statuses.get("zeta/BazaarUtilsExtensionLoaderAndApiTest$ZetaExtension"));
        }
    }

    @Nested
    @DisplayName("Context qualifyId & callback atomicity")
    class ContextQualifyIdAndCallbackAtomicity {
        @ParameterizedTest(name = "{0}:{1} -> {2}")
        @CsvSource(delimiter = '|', value = {
                "sample_mod | feature/one | sample_mod:feature/one",
                "addon      | widget      | addon:widget"
        })
        @DisplayName("Qualifies valid identifiers under extension modId")
        void qualifiesValidIdentifiersUnderExtensionModId(String modId, String path, String expected) {
            AtomicReference<String> qualified = new AtomicReference<>();
            entrypoints = List.of(container(modId, context -> {
                assertEquals(modId, context.modId());
                qualified.set(context.qualifyId(path));
            }));

            extensionLoader.onModuleInit();
            assertEquals(expected, qualified.get());
        }

        @Test
        @DisplayName("Rejects invalid identifier path and records register failure")
        void rejectsInvalidIdentifierPath() {
            AtomicReference<Throwable> thrown = new AtomicReference<>();
            entrypoints = List.of(container("sample_mod", context -> {
                try {
                    context.qualifyId("Invalid Path With Spaces!");
                } catch (Throwable failure) {
                    thrown.set(failure);
                    throw failure;
                }
            }));

            extensionLoader.onModuleInit();
            assertInstanceOf(IllegalArgumentException.class, thrown.get());
            assertEquals(Set.of(), api.loadedExtensionModIds());
            ExtensionStatus.Failed failed = assertInstanceOf(
                    ExtensionStatus.Failed.class,
                    apiState.extensionStatuses().values().iterator().next());
            assertEquals("sample_mod", failed.modId());
            assertEquals("register", failed.stage());
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("com.github.mkram17.bazaarutils.core.api.BazaarUtilsExtensionLoaderAndApiTest#lifecycleHooks")
        @DisplayName("Rejects null callbacks while open, committed, and after dispatch")
        void rejectsNullCallbacks(LifecycleHookCase hook) {
            AtomicReference<BazaarUtilsExtensionContext> retained = new AtomicReference<>();
            AtomicReference<Throwable> nullWhileOpen = new AtomicReference<>();
            entrypoints = List.of(container("null_ext", context -> {
                retained.set(context);
                nullWhileOpen.set(assertThrows(NullPointerException.class, () -> hook.register().accept(context, null)));
            }));

            extensionLoader.onModuleInit();
            assertInstanceOf(NullPointerException.class, nullWhileOpen.get());
            assertThrows(NullPointerException.class, () -> hook.register().accept(retained.get(), null));

            hook.dispatch().accept(extensionLoader, Mockito.mock(Minecraft.class));
            assertThrows(NullPointerException.class, () -> hook.register().accept(retained.get(), null));
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("com.github.mkram17.bazaarutils.core.api.BazaarUtilsExtensionLoaderAndApiTest#lifecycleHooks")
        @DisplayName("Discards staged callbacks when onRegister fails before dispatch")
        void discardsStagedCallbacksWhenOnRegisterFails(LifecycleHookCase hook) {
            AtomicBoolean failedRan = new AtomicBoolean(false);
            AtomicBoolean healthyRan = new AtomicBoolean(false);
            AtomicReference<BazaarUtilsExtensionContext> failedContext = new AtomicReference<>();

            entrypoints = List.of(
                    container("fail_ext", context -> {
                        failedContext.set(context);
                        hook.register().accept(context, () -> failedRan.set(true));

                        throw new IllegalStateException("register boom");
                    }),
                    container("ok_ext", context -> hook.register().accept(context, () -> healthyRan.set(true)))
            );

            extensionLoader.onModuleInit();
            assertEquals(Set.of("ok_ext"), api.loadedExtensionModIds());
            assertThrows(IllegalStateException.class, () -> hook.register().accept(failedContext.get(), () -> {}));

            hook.dispatch().accept(extensionLoader, Mockito.mock(Minecraft.class));
            assertFalse(failedRan.get());
            assertTrue(healthyRan.get());
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("com.github.mkram17.bazaarutils.core.api.BazaarUtilsExtensionLoaderAndApiTest#lifecycleHooks")
        @DisplayName("Retained context fires queued callbacks once and post-dispatch callbacks immediately")
        void supportsRetainedContextBeforeAndAfterDispatch(LifecycleHookCase hook) {
            AtomicReference<BazaarUtilsExtensionContext> retained = new AtomicReference<>();
            AtomicInteger queuedRuns = new AtomicInteger();
            AtomicInteger postCommitPreDispatchRuns = new AtomicInteger();
            AtomicInteger postDispatchRuns = new AtomicInteger();

            entrypoints = List.of(container("retained_ext", context -> {
                retained.set(context);
                hook.register().accept(context, queuedRuns::incrementAndGet);
            }));

            extensionLoader.onModuleInit();
            hook.register().accept(retained.get(), postCommitPreDispatchRuns::incrementAndGet);
            assertEquals(0, queuedRuns.get());
            assertEquals(0, postCommitPreDispatchRuns.get());

            Minecraft client = Mockito.mock(Minecraft.class);
            hook.dispatch().accept(extensionLoader, client);
            assertEquals(1, queuedRuns.get());
            assertEquals(1, postCommitPreDispatchRuns.get());

            hook.dispatch().accept(extensionLoader, client);
            assertEquals(1, queuedRuns.get());
            assertEquals(1, postCommitPreDispatchRuns.get());

            hook.register().accept(retained.get(), postDispatchRuns::incrementAndGet);
            assertEquals(1, postDispatchRuns.get());
        }

        @Test
        @DisplayName("Runs onClientStopping callbacks in reverse order and isolates failures")
        void runsClientStoppingCallbacksInReverseOrderAndIsolatesFailures() {
            List<String> executed = new ArrayList<>();
            entrypoints = List.of(container("stopping_ext", context -> {
                context.onClientStopping(() -> executed.add("first"));
                context.onClientStopping(() -> {
                    executed.add("second");
                    throw new IllegalStateException("stop boom");
                });
                context.onClientStopping(() -> executed.add("third"));
            }));

            extensionLoader.onModuleInit();
            extensionLoader.onClientStopping(Mockito.mock(Minecraft.class));

            assertEquals(List.of("third", "second", "first"), executed);
        }

        @Test
        @DisplayName("Isolates throwing onClientReady callbacks from siblings")
        void isolatesThrowingClientReadyCallbacksFromSiblings() {
            List<String> executed = new ArrayList<>();
            entrypoints = List.of(container("callbacks_ext", context -> {
                context.onClientReady(() -> {
                    executed.add("first");
                    throw new IllegalStateException("callback boom");
                });
                context.onClientReady(() -> {
                    executed.add("second");
                    throw new NoClassDefFoundError("callback linkage");
                });
                context.onClientReady(() -> executed.add("third"));
            }));

            extensionLoader.onModuleInit();
            extensionLoader.onClientStarted(Mockito.mock(Minecraft.class));

            assertEquals(List.of("first", "second", "third"), executed);
        }

        @Test
        @DisplayName("Discards staged onClientReady callbacks when onRegister fails after client start")
        void discardsStagedCallbacksWhenOnRegisterFailsAfterClientStart() {
            AtomicBoolean failedRan = new AtomicBoolean(false);
            AtomicBoolean healthyRan = new AtomicBoolean(false);
            AtomicReference<BazaarUtilsExtensionContext> failedContext = new AtomicReference<>();

            entrypoints = List.of(
                    container("late_fail", context -> {
                        failedContext.set(context);
                        context.onClientReady(() -> failedRan.set(true));

                        throw new RuntimeException("late register boom");
                    }),
                    container("late_ok", context -> context.onClientReady(() -> healthyRan.set(true)))
            );

            extensionLoader.onClientStarted(Mockito.mock(Minecraft.class));
            extensionLoader.onModuleInit();

            assertFalse(failedRan.get());
            assertTrue(healthyRan.get());
            assertEquals(Set.of("late_ok"), api.loadedExtensionModIds());
            assertThrows(IllegalStateException.class, () -> failedContext.get().onClientReady(() -> {}));
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    static Stream<LifecycleHookCase> lifecycleHooks() {
        return Stream.of(
                new LifecycleHookCase("onClientReady", BazaarUtilsExtensionContext::onClientReady, BazaarUtilsExtensionLoader::onClientStarted),
                new LifecycleHookCase("onClientStopping", BazaarUtilsExtensionContext::onClientStopping, BazaarUtilsExtensionLoader::onClientStopping)
        );
    }

    record LifecycleHookCase(
            @NotNull String label,
            @NotNull BiConsumer<BazaarUtilsExtensionContext, Runnable> register,
            @NotNull BiConsumer<BazaarUtilsExtensionLoader, Minecraft> dispatch
    ) {
        @Override
        public @NotNull String toString() {
            return label;
        }
    }

    private static EntrypointContainer<BazaarUtilsExtension> container(
            @NotNull String modId,
            @NotNull BazaarUtilsExtension extension
    ) {
        ModMetadata metadata = Mockito.mock(ModMetadata.class);
        Mockito.when(metadata.getId()).thenReturn(modId);
        ModContainer provider = Mockito.mock(ModContainer.class);
        Mockito.when(provider.getMetadata()).thenReturn(metadata);

        return new FakeEntrypointContainer(provider, extension, null);
    }

    private static EntrypointContainer<BazaarUtilsExtension> failingContainer(
            @NotNull String modId,
            @NotNull Throwable failure
    ) {
        ModMetadata metadata = Mockito.mock(ModMetadata.class);
        Mockito.when(metadata.getId()).thenReturn(modId);
        ModContainer provider = Mockito.mock(ModContainer.class);
        Mockito.when(provider.getMetadata()).thenReturn(metadata);

        return new FakeEntrypointContainer(provider, null, failure);
    }

    private record FakeEntrypointContainer(
            @NotNull ModContainer provider,
            BazaarUtilsExtension extension,
            Throwable failure
    ) implements EntrypointContainer<BazaarUtilsExtension> {
        @Override
        public BazaarUtilsExtension getEntrypoint() {
            if (failure != null) {
                if (failure instanceof Error error) throw error;
                if (failure instanceof RuntimeException runtime) throw runtime;

                throw new RuntimeException(failure);
            }

            return extension;
        }

        @Override
        public ModContainer getProvider() {
            return provider;
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private static final class HighestExtension implements BazaarUtilsExtension {
        private final List<String> order;

        private HighestExtension(List<String> order) { this.order = order; }

        @Override public int priority() { return 0; }

        @Override public void onRegister(BazaarUtilsExtensionContext context) { order.add(context.modId() + ":highest"); }
    }

    private static final class AlphaFirstExtension implements BazaarUtilsExtension {
        private final List<String> order;

        private AlphaFirstExtension(List<String> order) { this.order = order; }

        @Override public int priority() { return 10; }

        @Override public void onRegister(BazaarUtilsExtensionContext context) { order.add(context.modId() + ":A"); }
    }

    private static final class AlphaSecondExtension implements BazaarUtilsExtension {
        private final List<String> order;

        private AlphaSecondExtension(List<String> order) { this.order = order; }

        @Override public int priority() { return 10; }

        @Override public void onRegister(BazaarUtilsExtensionContext context) { order.add(context.modId() + ":B"); }
    }

    private static final class ZetaExtension implements BazaarUtilsExtension {
        private final List<String> order;

        private ZetaExtension(List<String> order) { this.order = order; }

        @Override public int priority() { return 10; }

        @Override public void onRegister(BazaarUtilsExtensionContext context) { order.add(context.modId() + ":Z"); }
    }
}
