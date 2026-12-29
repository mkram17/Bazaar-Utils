package com.github.mkram17.bazaarutils.testsupport;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.config.patcher.ConfigPatches;
import com.github.mkram17.bazaarutils.config.util.ConfigUtil;
import com.github.mkram17.bazaarutils.utils.FabricEnvironment;
import com.github.mkram17.bazaarutils.core.module.BootstrapSummary;
import com.github.mkram17.bazaarutils.core.module.generated.BazaarUtilsBootstrapPlan;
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
import tech.thatgravyboat.skyblockapi.helpers.McClient;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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

    private @Nullable Path tempConfigDir;
    private @Nullable String previousSbapiPropertyPath;
    private boolean sbapiPropertyPathOverridden;
    private @Nullable MockedConstruction<BazaarUtilsBootstrapPlan> bootstrapPlanMock;
    private boolean active;

    private @Nullable MockedStatic<FabricLoader> fabricLoaderMock;
    private @Nullable MockedStatic<FabricEnvironment> environmentMock;
    private @Nullable MockedStatic<ConfigPatches> configPatchesMock;
    private @Nullable MockedStatic<ConfigUtil> configUtilMock;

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

        try {
            this.tempConfigDir = Files.createTempDirectory("bu-test-config");
        } catch (IOException exception) {
            throw new UncheckedIOException("Failed to create temp config directory", exception);
        }
        this.previousSbapiPropertyPath = System.getProperty(SBAPI_PROPERTY_PATH_KEY);
        System.setProperty(SBAPI_PROPERTY_PATH_KEY, tempConfigDir.resolve("sbapi.properties").toString());
        this.sbapiPropertyPathOverridden = true;

        try {
            FabricLoader loader = Mockito.mock(FabricLoader.class);
            Version modVersion = Mockito.mock(Version.class);
            Mockito.lenient().when(modVersion.getFriendlyString()).thenReturn("0.0.0-test");
            ModMetadata modMetadata = Mockito.mock(ModMetadata.class);
            Mockito.lenient().when(modMetadata.getVersion()).thenReturn(modVersion);
            ModContainer modContainer = Mockito.mock(ModContainer.class);
            Mockito.lenient().when(modContainer.getMetadata()).thenReturn(modMetadata);
            Mockito.lenient().when(loader.getConfigDir()).thenReturn(tempConfigDir);
            Mockito.lenient().when(loader.getGameDir()).thenReturn(tempConfigDir);
            Mockito.lenient().when(loader.isDevelopmentEnvironment()).thenReturn(false);
            Mockito.lenient().when(loader.isModLoaded(Mockito.anyString())).thenReturn(true);
            Mockito.lenient().when(loader.getModContainer(Mockito.anyString())).thenReturn(Optional.of(modContainer));

            this.fabricLoaderMock = Mockito.mockStatic(FabricLoader.class, Mockito.withSettings().strictness(Strictness.LENIENT));
            this.fabricLoaderMock.when(FabricLoader::getInstance).thenReturn(loader);

            Path resolvedModConfigDir = tempConfigDir.resolve(BazaarUtils.MOD_ID);
            FabricEnvironment.Mod mockMod = new FabricEnvironment.Mod(BazaarUtils.MOD_ID, Optional.of(modContainer));
            this.environmentMock = Mockito.mockStatic(FabricEnvironment.class, Mockito.withSettings().strictness(Strictness.LENIENT));
            this.environmentMock.when(FabricEnvironment::self).thenReturn(mockMod);
            this.environmentMock.when(() -> FabricEnvironment.getMod(Mockito.anyString())).thenAnswer(invocation ->
                    new FabricEnvironment.Mod(invocation.getArgument(0, String.class), Optional.of(modContainer)));
            this.environmentMock.when(FabricEnvironment::getConfigDir).thenReturn(tempConfigDir);
            this.environmentMock.when(FabricEnvironment::getConfigDirOrTemp).thenReturn(tempConfigDir);
            this.environmentMock.when(FabricEnvironment::getModConfigDir).thenReturn(resolvedModConfigDir);
            this.environmentMock.when(FabricEnvironment::getModConfigDirOrTemp).thenReturn(resolvedModConfigDir);
            this.environmentMock.when(FabricEnvironment::getGameDir).thenReturn(Optional.of(tempConfigDir));
            this.environmentMock.when(FabricEnvironment::isDevelopmentEnvironment).thenReturn(false);
            this.environmentMock.when(() -> FabricEnvironment.sanitizePath(Mockito.any())).thenCallRealMethod();

            this.configPatchesMock = Mockito.mockStatic(ConfigPatches.class, Mockito.withSettings().strictness(Strictness.LENIENT));
            this.configPatchesMock.when(ConfigPatches::loadPatches).thenReturn(Map.of());

            ResourcefulConfig mockConfig = Mockito.mock(ResourcefulConfig.class);
            this.configUtilMock = Mockito.mockStatic(ConfigUtil.class, Mockito.withSettings().strictness(Strictness.LENIENT));
            this.configUtilMock.when(() -> ConfigUtil.register(Mockito.any())).thenReturn(mockConfig);

            this.bootstrapPlanMock = Mockito.mockConstruction(
                    BazaarUtilsBootstrapPlan.class,
                    Mockito.withSettings().strictness(Strictness.LENIENT),
                    (mock, context) -> {
                        Mockito.when(mock.createPhase(Mockito.any())).thenReturn(List.of());
                        Mockito.when(mock.summary()).thenReturn(BootstrapSummary.EMPTY);
                    });

            bootstrapMcClientOnce();
            this.active = true;
        } catch (Throwable failure) {
            close();
            throw failure;
        }
    }

    public @NotNull Path tempConfigDir() {
        if (tempConfigDir == null) {
            throw new IllegalStateException("FabricRuntimeFixture is not started");
        }
        return tempConfigDir;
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

        try {
            closeSafely(bootstrapPlanMock);
            bootstrapPlanMock = null;
            closeSafely(configUtilMock);
            configUtilMock = null;
            closeSafely(configPatchesMock);
            configPatchesMock = null;
            closeSafely(environmentMock);
            environmentMock = null;
            closeSafely(fabricLoaderMock);
            fabricLoaderMock = null;
        } finally {
            if (sbapiPropertyPathOverridden) {
                if (previousSbapiPropertyPath == null) {
                    System.clearProperty(SBAPI_PROPERTY_PATH_KEY);
                } else {
                    System.setProperty(SBAPI_PROPERTY_PATH_KEY, previousSbapiPropertyPath);
                }
                previousSbapiPropertyPath = null;
                sbapiPropertyPathOverridden = false;
            }
            deleteRecursively(tempConfigDir);
            tempConfigDir = null;
        }
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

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

    private static void closeSafely(@Nullable AutoCloseable closeable) {
        if (closeable == null) return;
        try {
            closeable.close();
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
