package com.github.mkram17.bazaarutils.testsupport;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.config.BazaarUtilsConfig;
import com.github.mkram17.bazaarutils.core.module.BootstrapSummary;
import com.github.mkram17.bazaarutils.core.module.generated.BazaarUtilsBootstrapPlan;
import com.github.mkram17.bazaarutils.utils.FabricEnvironment;

import com.google.common.collect.ImmutableList;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfig;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.metadata.ModMetadata;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;
import tech.thatgravyboat.skyblockapi.api.SkyBlockAPI;
import tech.thatgravyboat.skyblockapi.api.events.base.EventBus;
import tech.thatgravyboat.skyblockapi.helpers.McClient;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

/**
 * Headless FabricLoader and config runtime bootstrap for tests touching FabricLoader,
 * config utilities, or {@code SkyBlockApiDevUtils}.
 *
 * <p>SkyBlockAPI {@code EventBus} isolation and {@code BazaarUtils.EVENT_BUS} output capture
 * live in {@link TestEventBusFixture}.
 */
public final class FabricRuntimeFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private static final String SBAPI_PROPERTY_PATH_KEY = "sbapi.property_path";

    private static boolean mcClientBootstrapped;
    private static boolean bazaarUtilsBootstrapped;

    private final AtomicReference<Optional<Path>> gameDir = new AtomicReference<>(Optional.empty());
    private final AtomicReference<@Nullable Path> modConfigDir = new AtomicReference<>(null);

    private @Nullable Path tempConfigDir;
    private @Nullable String previousSbapiPropertyPath;
    private boolean sbapiPropertyPathOverridden;
    private boolean active;

    private @Nullable MockedStatic<FabricLoader> fabricLoaderMock;
    private @Nullable MockedStatic<FabricEnvironment> environmentMock;

    public FabricRuntimeFixture() {
        this(true);
    }

    private FabricRuntimeFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull FabricRuntimeFixture extension() {
        return new FabricRuntimeFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (active) return;

        MinecraftTestSupport.bootstrap();

        Path createdTempConfigDir;
        try {
            createdTempConfigDir = Files.createTempDirectory("bu-test-config");
        } catch (IOException exception) {
            throw new UncheckedIOException("Failed to create temp config directory", exception);
        }

        this.tempConfigDir = createdTempConfigDir;
        this.gameDir.set(Optional.of(createdTempConfigDir));
        this.modConfigDir.set(createdTempConfigDir.resolve(BazaarUtils.MOD_ID));
        this.previousSbapiPropertyPath = System.getProperty(SBAPI_PROPERTY_PATH_KEY);
        System.setProperty(SBAPI_PROPERTY_PATH_KEY, createdTempConfigDir.resolve("sbapi.properties").toString());
        this.sbapiPropertyPathOverridden = true;

        try {
            FabricLoader loader = Mockito.mock(FabricLoader.class);
            Version modVersion = Mockito.mock(Version.class);
            Mockito.lenient().when(modVersion.getFriendlyString()).thenReturn("0.0.0-test");
            ModMetadata modMetadata = Mockito.mock(ModMetadata.class);
            Mockito.lenient().when(modMetadata.getVersion()).thenReturn(modVersion);
            ModContainer modContainer = Mockito.mock(ModContainer.class);
            Mockito.lenient().when(modContainer.getMetadata()).thenReturn(modMetadata);
            Mockito.lenient().when(loader.getConfigDir()).thenReturn(createdTempConfigDir);
            Mockito.lenient().when(loader.getGameDir()).thenAnswer(invocation ->
                    gameDir.get().orElse(createdTempConfigDir));
            Mockito.lenient().when(loader.isDevelopmentEnvironment()).thenReturn(false);
            Mockito.lenient().when(loader.isModLoaded(Mockito.anyString())).thenReturn(true);
            Mockito.lenient().when(loader.getModContainer(Mockito.anyString())).thenReturn(Optional.of(modContainer));

            MockedStatic<FabricLoader> loaderMock = Mockito.mockStatic(
                    FabricLoader.class,
                    Mockito.withSettings().strictness(Strictness.LENIENT));
            this.fabricLoaderMock = loaderMock;
            loaderMock.when(FabricLoader::getInstance).thenReturn(loader);

            FabricEnvironment.Mod mockMod = new FabricEnvironment.Mod(BazaarUtils.MOD_ID, Optional.of(modContainer));
            MockedStatic<FabricEnvironment> envMock = Mockito.mockStatic(
                    FabricEnvironment.class,
                    Mockito.withSettings().strictness(Strictness.LENIENT));
            this.environmentMock = envMock;
            envMock.when(FabricEnvironment::self).thenReturn(mockMod);
            envMock.when(() -> FabricEnvironment.getMod(Mockito.anyString())).thenAnswer(invocation ->
                    new FabricEnvironment.Mod(invocation.getArgument(0, String.class), Optional.of(modContainer)));
            envMock.when(FabricEnvironment::getConfigDir).thenReturn(createdTempConfigDir);
            envMock.when(FabricEnvironment::getConfigDirOrTemp).thenReturn(createdTempConfigDir);
            envMock.when(FabricEnvironment::getModConfigDir).thenAnswer(invocation -> modConfigDir.get());
            envMock.when(FabricEnvironment::getModConfigDirOrTemp).thenAnswer(invocation -> modConfigDir.get());
            envMock.when(FabricEnvironment::getGameDir).thenAnswer(invocation -> gameDir.get());
            envMock.when(FabricEnvironment::isDevelopmentEnvironment).thenReturn(false);
            envMock.when(() -> FabricEnvironment.sanitizePath(Mockito.any())).thenCallRealMethod();

            bootstrapMcClientOnce();
            bootstrapBazaarUtilsOnce();
            this.active = true;
        } catch (Throwable failure) {
            close();
            throw failure;
        }
    }

    public @NotNull Path tempConfigDir() {
        return requireTempConfigDir();
    }

    public @NotNull FabricRuntimeFixture setGameDir(@NotNull Optional<Path> gameDir) {
        requireTempConfigDir();
        this.gameDir.set(gameDir);

        return this;
    }

    public @NotNull FabricRuntimeFixture setModConfigDir(@NotNull Path modConfigDir) {
        requireTempConfigDir();
        this.modConfigDir.set(modConfigDir);

        return this;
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
        if (!active && tempConfigDir == null && fabricLoaderMock == null && environmentMock == null) return;

        active = false;

        MockedStatic<FabricEnvironment> activeEnvMock = environmentMock;
        environmentMock = null;
        MockedStatic<FabricLoader> activeLoaderMock = fabricLoaderMock;
        fabricLoaderMock = null;
        Path dirToDelete = tempConfigDir;
        tempConfigDir = null;

        try {
            closeSafely(activeEnvMock);
            closeSafely(activeLoaderMock);
        } finally {
            gameDir.set(Optional.empty());
            modConfigDir.set(null);
            if (sbapiPropertyPathOverridden) {
                if (previousSbapiPropertyPath == null) {
                    System.clearProperty(SBAPI_PROPERTY_PATH_KEY);
                } else {
                    System.setProperty(SBAPI_PROPERTY_PATH_KEY, previousSbapiPropertyPath);
                }

                previousSbapiPropertyPath = null;
                sbapiPropertyPathOverridden = false;
            }

            deleteRecursively(dirToDelete);
        }
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private @NotNull Path requireTempConfigDir() {
        if (tempConfigDir == null) {
            throw new IllegalStateException("FabricRuntimeFixture is not started");
        }

        return tempConfigDir;
    }

    /**
     * Pre-initializes SkyBlockAPI's {@link McClient} once per JVM while {@link FabricLoader} is
     * stubbed. {@code McClient.<clinit>} eagerly binds {@code val window by self::window} against
     * {@link Minecraft#getInstance()}, which throws NPE in headless tests unless a short-lived
     * {@code Minecraft} stub is active during class initialization.
     */
    private static void bootstrapMcClientOnce() {
        if (mcClientBootstrapped) return;
        if (Minecraft.getInstance() == null) {
            Minecraft stubClient = Mockito.mock(Minecraft.class);
            try (MockedStatic<Minecraft> minecraftMock = Mockito.mockStatic(Minecraft.class, Mockito.withSettings().strictness(Strictness.LENIENT))) {
                minecraftMock.when(Minecraft::getInstance).thenReturn(stubClient);
                @SuppressWarnings("unused")
                McClient initialized = McClient.INSTANCE;
            }
        } else {
            @SuppressWarnings("unused")
            McClient initialized = McClient.INSTANCE;
        }

        mcClientBootstrapped = true;
    }

    /**
     * Pre-initializes {@link BazaarUtils} once per JVM with short-lived config and bootstrap-plan
     * mocks so {@code BazaarUtils.<clinit>} can succeed without leaving static/construction mocks
     * open for the remainder of the test (which would otherwise turn {@link BazaarUtilsConfig}
     * methods into no-ops and collide with tests mocking config or constructing the plan).
     */
    private static void bootstrapBazaarUtilsOnce() {
        if (bazaarUtilsBootstrapped) return;

        ResourcefulConfig mockConfig = Mockito.mock(ResourcefulConfig.class);
        EventBus delegatingBus = TestEventBusFixture.delegatingBus();
        try (MockedStatic<BazaarUtilsConfig> configMock = Mockito.mockStatic(
                     BazaarUtilsConfig.class,
                     Mockito.withSettings().strictness(Strictness.LENIENT));
             MockedStatic<SkyBlockAPI> skyBlockApiMock = Mockito.mockStatic(
                     SkyBlockAPI.class,
                     Mockito.withSettings().strictness(Strictness.LENIENT));
             MockedConstruction<BazaarUtilsBootstrapPlan> _ = Mockito.mockConstruction(
                     BazaarUtilsBootstrapPlan.class,
                     Mockito.withSettings().strictness(Strictness.LENIENT),
                     (mock, context) -> {
                         Mockito.when(mock.createPhase(Mockito.any())).thenReturn(ImmutableList.of());
                         Mockito.when(mock.summary()).thenReturn(BootstrapSummary.EMPTY);
                     })) {
            configMock.when(() -> BazaarUtilsConfig.register(Mockito.any())).thenReturn(mockConfig);
            skyBlockApiMock.when(SkyBlockAPI::getEventBus).thenReturn(delegatingBus);
            @SuppressWarnings("unused")
            ResourcefulConfig initialized = BazaarUtils.CONFIG;
        }

        bazaarUtilsBootstrapped = true;
    }

    private static void closeSafely(@Nullable MockedStatic<?> mock) {
        if (mock == null || mock.isClosed()) return;
        try {
            mock.close();
        } catch (Exception ignored) {
            // Ensure remaining static mocks and temp directory still tear down cleanly.
        }
    }

    private static void deleteRecursively(Path root) {
        if (root == null || !Files.exists(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // Best-effort temp cleanup.
                }
            });
        } catch (IOException ignored) {
            // Best-effort temp cleanup.
        }
    }
}
