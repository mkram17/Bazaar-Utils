package com.github.mkram17.bazaarutils.core.api;

import com.github.mkram17.bazaarutils.api.v1.BazaarUtilsAPI;
import com.github.mkram17.bazaarutils.api.v1.BazaarUtilsExtension;
import com.github.mkram17.bazaarutils.api.v1.BazaarUtilsExtensionContext;
import net.fabricmc.loader.api.FabricLoader;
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
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("BazaarUtilsExtensionLoader & BazaarUtilsAPI")
class BazaarUtilsExtensionLoaderAndApiTest {
    private static final Field INITIALIZED_FIELD = field("initialized");
    private static final Field LOADED_MOD_IDS_FIELD = field("loadedExtensionModIds");
    private static final Field EXTENSION_STATUSES_FIELD = field("extensionStatuses");

    private boolean savedInitialized;
    private Set<String> savedLoadedModIds = Set.of();
    private Map<String, ExtensionStatus> savedExtensionStatuses = Map.of();
    private FabricLoader loader;

    private MockedStatic<FabricLoader> fabricLoaderMock;

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() throws IllegalAccessException {
        savedInitialized = INITIALIZED_FIELD.getBoolean(null);
        savedLoadedModIds = (Set<String>) LOADED_MOD_IDS_FIELD.get(null);
        savedExtensionStatuses = (Map<String, ExtensionStatus>) EXTENSION_STATUSES_FIELD.get(null);
        INITIALIZED_FIELD.setBoolean(null, false);
        LOADED_MOD_IDS_FIELD.set(null, Set.of());
        EXTENSION_STATUSES_FIELD.set(null, Map.of());

        loader = Mockito.mock(FabricLoader.class);
        fabricLoaderMock = Mockito.mockStatic(FabricLoader.class, Mockito.withSettings().strictness(Strictness.LENIENT));
        fabricLoaderMock.when(FabricLoader::getInstance).thenReturn(loader);
    }

    @AfterEach
    void tearDown() throws IllegalAccessException {
        if (fabricLoaderMock != null) {
            fabricLoaderMock.close();
            fabricLoaderMock = null;
        }
        INITIALIZED_FIELD.setBoolean(null, savedInitialized);
        LOADED_MOD_IDS_FIELD.set(null, savedLoadedModIds);
        EXTENSION_STATUSES_FIELD.set(null, savedExtensionStatuses);
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("API ServiceLoader contract")
    class ApiServiceLoaderContract {
        @Test
        void serviceLoaderResolvesSingletonProviderWithMatchingVersionAndImmutableExtensions() {
            BazaarUtilsAPI api = BazaarUtilsAPI.getInstance();
            assertSame(api, BazaarUtilsAPI.getInstance());
            assertEquals(BazaarUtilsAPI.API_VERSION, api.apiVersion());
            assertFalse(api.isInitialized());
            assertEquals(Set.of(), api.loadedExtensionModIds());

            BazaarUtilsApiProvider.recordExtensions(Map.of(
                    "ext_a/ExtA", new ExtensionStatus.Loaded("ext_a", "com.example.ExtA"),
                    "ext_b/ExtB", new ExtensionStatus.Loaded("ext_b", "com.example.ExtB"),
                    "ext_fail/<entrypoint>", new ExtensionStatus.Failed("ext_fail", "instantiate", "NoClassDefFoundError")
            ));
            BazaarUtilsApiProvider.markInitialized();

            assertTrue(api.isInitialized());
            assertEquals(Set.of("ext_a", "ext_b"), api.loadedExtensionModIds());
            assertEquals(3, BazaarUtilsApiProvider.extensionStatuses().size());
            assertThrows(UnsupportedOperationException.class, () -> api.loadedExtensionModIds().add("ext_c"));
            assertThrows(UnsupportedOperationException.class, () -> BazaarUtilsApiProvider.extensionStatuses().clear());
        }
    }

    @Nested
    @DisplayName("Extension discovery & ordering")
    class ExtensionDiscoveryAndOrdering {
        @Test
        void ordersExtensionsByPriorityThenModIdThenClassNameAndIsolatesInstantiationFailures() {
            List<String> order = new ArrayList<>();

            BazaarUtilsExtension p10Zeta = new ZetaExtension(order);
            BazaarUtilsExtension p10AlphaB = new AlphaSecondExtension(order);
            BazaarUtilsExtension p10AlphaA = new AlphaFirstExtension(order);
            BazaarUtilsExtension p0First = new HighestExtension(order);

            stubEntrypoints(List.of(
                    container("zeta", p10Zeta),
                    container("alpha", p10AlphaB),
                    failingContainer("broken_ctor", new NoClassDefFoundError("missing/Dep")),
                    failingContainer("broken_runtime", new IllegalStateException("ctor failed")),
                    container("alpha", p10AlphaA),
                    container("mid", p0First)
            ));

            BazaarUtilsExtensionLoader extensionLoader = new BazaarUtilsExtensionLoader();
            extensionLoader.onModuleInit();

            assertEquals(List.of("mid:highest", "alpha:A", "alpha:B", "zeta:Z"), order);
            assertTrue(BazaarUtilsAPI.getInstance().isInitialized());
            assertEquals(Set.of("mid", "alpha", "zeta"), BazaarUtilsAPI.getInstance().loadedExtensionModIds());

            Map<String, ExtensionStatus> statuses = BazaarUtilsApiProvider.extensionStatuses();
            assertInstanceOf(ExtensionStatus.Failed.class, statuses.get("broken_ctor/<entrypoint>"));
            assertEquals("instantiate", ((ExtensionStatus.Failed) statuses.get("broken_ctor/<entrypoint>")).stage());
            assertInstanceOf(ExtensionStatus.Failed.class, statuses.get("broken_runtime/<entrypoint>"));
            assertEquals("instantiate", ((ExtensionStatus.Failed) statuses.get("broken_runtime/<entrypoint>")).stage());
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
        void qualifiesValidIdentifiersUnderExtensionModId(String modId, String path, String expected) {
            AtomicReference<String> qualified = new AtomicReference<>();
            stubEntrypoints(List.of(container(modId, context -> {
                assertEquals(modId, context.modId());
                qualified.set(context.qualifyId(path));
            })));

            new BazaarUtilsExtensionLoader().onModuleInit();
            assertEquals(expected, qualified.get());
        }

        @Test
        void rejectsInvalidIdentifierPath() {
            AtomicReference<Throwable> thrown = new AtomicReference<>();
            stubEntrypoints(List.of(container("sample_mod", context -> {
                try {
                    context.qualifyId("Invalid Path With Spaces!");
                } catch (Throwable failure) {
                    thrown.set(failure);
                    throw failure;
                }
            })));

            new BazaarUtilsExtensionLoader().onModuleInit();
            assertInstanceOf(IllegalArgumentException.class, thrown.get());
            assertEquals(Set.of(), BazaarUtilsAPI.getInstance().loadedExtensionModIds());
            ExtensionStatus status = BazaarUtilsApiProvider.extensionStatuses().values().iterator().next();
            ExtensionStatus.Failed failed = assertInstanceOf(ExtensionStatus.Failed.class, status);
            assertEquals("sample_mod", failed.modId());
            assertEquals("register", failed.stage());
        }

        @Test
        void rejectsNullCallbackBeforeAndAfterClientStart() {
            AtomicReference<BazaarUtilsExtensionContext> retained = new AtomicReference<>();
            AtomicReference<Throwable> nullWhileOpen = new AtomicReference<>();
            AtomicReference<Throwable> nullStoppingWhileOpen = new AtomicReference<>();
            stubEntrypoints(List.of(container("null_ext", context -> {
                retained.set(context);
                nullWhileOpen.set(assertThrows(NullPointerException.class, () -> context.onClientReady(null)));
                nullStoppingWhileOpen.set(assertThrows(NullPointerException.class, () -> context.onClientStopping(null)));
            })));

            BazaarUtilsExtensionLoader extensionLoader = new BazaarUtilsExtensionLoader();
            extensionLoader.onModuleInit();
            assertTrue(nullWhileOpen.get() instanceof NullPointerException);
            assertTrue(nullStoppingWhileOpen.get() instanceof NullPointerException);
            assertThrows(NullPointerException.class, () -> retained.get().onClientReady(null));
            assertThrows(NullPointerException.class, () -> retained.get().onClientStopping(null));

            Minecraft client = Mockito.mock(Minecraft.class);
            extensionLoader.onClientStarted(client);
            assertThrows(NullPointerException.class, () -> retained.get().onClientReady(null));
            extensionLoader.onClientStopping(client);
            assertThrows(NullPointerException.class, () -> retained.get().onClientStopping(null));
        }

        @Test
        void runsClientStoppingCallbacksInReverseOrderAndIsolatesFailures() {
            List<String> executed = new ArrayList<>();
            stubEntrypoints(List.of(container("stopping_ext", context -> {
                context.onClientStopping(() -> executed.add("first"));
                context.onClientStopping(() -> {
                    executed.add("second");
                    throw new IllegalStateException("stop boom");
                });
                context.onClientStopping(() -> executed.add("third"));
            })));

            BazaarUtilsExtensionLoader extensionLoader = new BazaarUtilsExtensionLoader();
            extensionLoader.onModuleInit();
            extensionLoader.onClientStopping(Mockito.mock(Minecraft.class));

            assertEquals(List.of("third", "second", "first"), executed);
        }

        @Test
        void discardsStagedStoppingCallbacksWhenOnRegisterFails() {
            AtomicBoolean failedStoppingRan = new AtomicBoolean(false);
            AtomicBoolean healthyStoppingRan = new AtomicBoolean(false);
            AtomicReference<BazaarUtilsExtensionContext> failedContext = new AtomicReference<>();

            stubEntrypoints(List.of(
                    container("stop_fail", context -> {
                        failedContext.set(context);
                        context.onClientStopping(() -> failedStoppingRan.set(true));
                        throw new IllegalStateException("register boom");
                    }),
                    container("stop_ok", context -> context.onClientStopping(() -> healthyStoppingRan.set(true)))
            ));

            BazaarUtilsExtensionLoader extensionLoader = new BazaarUtilsExtensionLoader();
            extensionLoader.onModuleInit();
            assertThrows(IllegalStateException.class, () -> failedContext.get().onClientStopping(() -> {}));

            extensionLoader.onClientStopping(Mockito.mock(Minecraft.class));
            assertFalse(failedStoppingRan.get());
            assertTrue(healthyStoppingRan.get());
        }

        @Test
        void supportsRetainedContextForClientStoppingBeforeAndAfterShutdown() {
            AtomicReference<BazaarUtilsExtensionContext> retained = new AtomicReference<>();
            AtomicInteger queuedRuns = new AtomicInteger();
            AtomicInteger postCommitPreStopRuns = new AtomicInteger();
            AtomicInteger postStopRuns = new AtomicInteger();

            stubEntrypoints(List.of(container("retained_stop", context -> {
                retained.set(context);
                context.onClientStopping(queuedRuns::incrementAndGet);
            })));

            BazaarUtilsExtensionLoader extensionLoader = new BazaarUtilsExtensionLoader();
            extensionLoader.onModuleInit();

            retained.get().onClientStopping(postCommitPreStopRuns::incrementAndGet);
            assertEquals(0, queuedRuns.get());
            assertEquals(0, postCommitPreStopRuns.get());

            Minecraft client = Mockito.mock(Minecraft.class);
            extensionLoader.onClientStopping(client);
            assertEquals(1, queuedRuns.get());
            assertEquals(1, postCommitPreStopRuns.get());

            extensionLoader.onClientStopping(client);
            assertEquals(1, queuedRuns.get());
            assertEquals(1, postCommitPreStopRuns.get());

            retained.get().onClientStopping(postStopRuns::incrementAndGet);
            assertEquals(1, postStopRuns.get());
        }

        @Test
        void discardsStagedCallbacksWhenOnRegisterFailsBeforeClientStart() {
            AtomicBoolean runtimeCallbackRan = new AtomicBoolean(false);
            AtomicBoolean linkageCallbackRan = new AtomicBoolean(false);
            AtomicBoolean healthyCallbackRan = new AtomicBoolean(false);
            AtomicReference<BazaarUtilsExtensionContext> failedContext = new AtomicReference<>();

            stubEntrypoints(List.of(
                    container("runtime_fail", context -> {
                        failedContext.set(context);
                        context.onClientReady(() -> runtimeCallbackRan.set(true));
                        throw new IllegalStateException("register boom");
                    }),
                    container("linkage_fail", context -> {
                        context.onClientReady(() -> linkageCallbackRan.set(true));
                        throw new NoClassDefFoundError("missing/Optional");
                    }),
                    container("healthy", context -> context.onClientReady(() -> healthyCallbackRan.set(true)))
            ));

            BazaarUtilsExtensionLoader extensionLoader = new BazaarUtilsExtensionLoader();
            extensionLoader.onModuleInit();

            assertEquals(Set.of("healthy"), BazaarUtilsAPI.getInstance().loadedExtensionModIds());
            assertThrows(IllegalStateException.class, () -> failedContext.get().onClientReady(() -> {}));

            extensionLoader.onClientStarted(Mockito.mock(Minecraft.class));
            assertFalse(runtimeCallbackRan.get());
            assertFalse(linkageCallbackRan.get());
            assertTrue(healthyCallbackRan.get());
        }

        @Test
        void discardsStagedCallbacksWhenOnRegisterFailsAfterClientStart() {
            AtomicBoolean failedCallbackRan = new AtomicBoolean(false);
            AtomicBoolean healthyCallbackRan = new AtomicBoolean(false);
            AtomicReference<BazaarUtilsExtensionContext> failedContext = new AtomicReference<>();

            stubEntrypoints(List.of(
                    container("late_fail", context -> {
                        failedContext.set(context);
                        context.onClientReady(() -> failedCallbackRan.set(true));
                        throw new RuntimeException("late register boom");
                    }),
                    container("late_ok", context -> context.onClientReady(() -> healthyCallbackRan.set(true)))
            ));

            BazaarUtilsExtensionLoader extensionLoader = new BazaarUtilsExtensionLoader();
            extensionLoader.onClientStarted(Mockito.mock(Minecraft.class));
            extensionLoader.onModuleInit();

            assertFalse(failedCallbackRan.get());
            assertTrue(healthyCallbackRan.get());
            assertEquals(Set.of("late_ok"), BazaarUtilsAPI.getInstance().loadedExtensionModIds());
            assertThrows(IllegalStateException.class, () -> failedContext.get().onClientReady(() -> {}));
        }

        @Test
        void supportsRetainedContextBeforeAndAfterStartAndFiresQueuedCallbacksOnce() {
            AtomicReference<BazaarUtilsExtensionContext> retained = new AtomicReference<>();
            AtomicInteger queuedRuns = new AtomicInteger();
            AtomicInteger postCommitPreStartRuns = new AtomicInteger();
            AtomicInteger postStartRuns = new AtomicInteger();

            stubEntrypoints(List.of(container("retained_ext", context -> {
                retained.set(context);
                context.onClientReady(queuedRuns::incrementAndGet);
            })));

            BazaarUtilsExtensionLoader extensionLoader = new BazaarUtilsExtensionLoader();
            extensionLoader.onModuleInit();

            // Retained context after COMMITTED, before clientStarted.
            retained.get().onClientReady(postCommitPreStartRuns::incrementAndGet);
            assertEquals(0, queuedRuns.get());
            assertEquals(0, postCommitPreStartRuns.get());

            Minecraft client = Mockito.mock(Minecraft.class);
            extensionLoader.onClientStarted(client);
            assertEquals(1, queuedRuns.get());
            assertEquals(1, postCommitPreStartRuns.get());

            // Second onClientStarted must not re-run previously drained callbacks.
            extensionLoader.onClientStarted(client);
            assertEquals(1, queuedRuns.get());
            assertEquals(1, postCommitPreStartRuns.get());

            // Retained context after COMMITTED and after clientStarted executes immediately.
            retained.get().onClientReady(postStartRuns::incrementAndGet);
            assertEquals(1, postStartRuns.get());
        }

        @Test
        void isolatesThrowingClientReadyCallbacksFromSiblings() {
            List<String> executed = new ArrayList<>();
            stubEntrypoints(List.of(container("callbacks_ext", context -> {
                context.onClientReady(() -> {
                    executed.add("first");
                    throw new IllegalStateException("callback boom");
                });
                context.onClientReady(() -> {
                    executed.add("second");
                    throw new NoClassDefFoundError("callback linkage");
                });
                context.onClientReady(() -> executed.add("third"));
            })));

            BazaarUtilsExtensionLoader extensionLoader = new BazaarUtilsExtensionLoader();
            extensionLoader.onModuleInit();
            extensionLoader.onClientStarted(Mockito.mock(Minecraft.class));

            assertEquals(List.of("first", "second", "third"), executed);
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private void stubEntrypoints(@NotNull List<EntrypointContainer<BazaarUtilsExtension>> containers) {
        Mockito.when(loader.getEntrypointContainers(
                BazaarUtilsExtension.ENTRYPOINT_KEY,
                BazaarUtilsExtension.class
        )).thenReturn(containers);
    }

    @SuppressWarnings("unchecked")
    private static EntrypointContainer<BazaarUtilsExtension> container(
            @NotNull String modId,
            @NotNull BazaarUtilsExtension extension
    ) {
        EntrypointContainer<BazaarUtilsExtension> container = Mockito.mock(EntrypointContainer.class);
        ModContainer provider = Mockito.mock(ModContainer.class);
        ModMetadata metadata = Mockito.mock(ModMetadata.class);
        Mockito.when(metadata.getId()).thenReturn(modId);
        Mockito.when(provider.getMetadata()).thenReturn(metadata);
        Mockito.when(container.getProvider()).thenReturn(provider);
        Mockito.when(container.getEntrypoint()).thenReturn(extension);
        return container;
    }

    @SuppressWarnings("unchecked")
    private static EntrypointContainer<BazaarUtilsExtension> failingContainer(
            @NotNull String modId,
            @NotNull Throwable failure
    ) {
        EntrypointContainer<BazaarUtilsExtension> container = Mockito.mock(EntrypointContainer.class);
        ModContainer provider = Mockito.mock(ModContainer.class);
        ModMetadata metadata = Mockito.mock(ModMetadata.class);
        Mockito.when(metadata.getId()).thenReturn(modId);
        Mockito.when(provider.getMetadata()).thenReturn(metadata);
        Mockito.when(container.getProvider()).thenReturn(provider);
        Mockito.when(container.getEntrypoint()).thenThrow(failure);
        return container;
    }

    private static Field field(String name) {
        try {
            Field f = BazaarUtilsApiProvider.class.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (NoSuchFieldException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private static final class HighestExtension implements BazaarUtilsExtension {
        private final List<String> order;

        private HighestExtension(List<String> order) {
            this.order = order;
        }

        @Override
        public int priority() {
            return 0;
        }

        @Override
        public void onRegister(BazaarUtilsExtensionContext context) {
            order.add(context.modId() + ":highest");
        }
    }

    private static final class AlphaFirstExtension implements BazaarUtilsExtension {
        private final List<String> order;

        private AlphaFirstExtension(List<String> order) {
            this.order = order;
        }

        @Override
        public int priority() {
            return 10;
        }

        @Override
        public void onRegister(BazaarUtilsExtensionContext context) {
            order.add(context.modId() + ":A");
        }
    }

    private static final class AlphaSecondExtension implements BazaarUtilsExtension {
        private final List<String> order;

        private AlphaSecondExtension(List<String> order) {
            this.order = order;
        }

        @Override
        public int priority() {
            return 10;
        }

        @Override
        public void onRegister(BazaarUtilsExtensionContext context) {
            order.add(context.modId() + ":B");
        }
    }

    private static final class ZetaExtension implements BazaarUtilsExtension {
        private final List<String> order;

        private ZetaExtension(List<String> order) {
            this.order = order;
        }

        @Override
        public int priority() {
            return 10;
        }

        @Override
        public void onRegister(BazaarUtilsExtensionContext context) {
            order.add(context.modId() + ":Z");
        }
    }
}
