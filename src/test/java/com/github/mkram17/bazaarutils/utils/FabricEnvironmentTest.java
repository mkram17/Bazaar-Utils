package com.github.mkram17.bazaarutils.utils;

import com.github.mkram17.bazaarutils.core.Describable;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("unit")
@DisplayName("FabricEnvironment")
class FabricEnvironmentTest {
    @Test
    @DisplayName("sanitizes null, gameDir, user.home, and external fallback paths via FabricEnvironment and Describable.path")
    void sanitizesNullGameDirUserHomeAndFallback(@TempDir Path tempDir) {
        assertEquals("<null>", FabricEnvironment.sanitizePath(null));

        Path gameDir = tempDir.resolve("mc-game");
        Path insideGameDir = gameDir.resolve("config/bazaarutils/orders.json");
        Path insideUserHome = Path.of(System.getProperty("user.home"), "bazaarutils-test", "data.json");
        Path outsideBoth = Path.of("/var/tmp/bazaarutils-outside/report.md");

        try (MockedStatic<FabricEnvironment> env = mockStatic(FabricEnvironment.class, CALLS_REAL_METHODS)) {
            env.when(FabricEnvironment::getGameDir).thenReturn(Optional.of(gameDir));

            assertEquals("<gameDir>/config/bazaarutils/orders.json", FabricEnvironment.sanitizePath(insideGameDir));
            assertEquals("<gameDir>/config/bazaarutils/orders.json", Describable.path(insideGameDir).describe());
            assertEquals("~/bazaarutils-test/data.json", FabricEnvironment.sanitizePath(insideUserHome));
            assertEquals("report.md", FabricEnvironment.sanitizePath(outsideBoth));
        }

        try (MockedStatic<FabricEnvironment> env = mockStatic(FabricEnvironment.class, CALLS_REAL_METHODS)) {
            env.when(FabricEnvironment::getGameDir).thenReturn(Optional.empty());
            assertEquals("orders.json", FabricEnvironment.sanitizePath(insideGameDir));
        }
    }
}
