package com.github.mkram17.bazaarutils.utils;

import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.metadata.ModMetadata;
import net.fabricmc.loader.api.metadata.ModOrigin;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.nio.file.Path;
import java.util.NoSuchElementException;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("unit")
@DisplayName("FabricEnvironment")
class FabricEnvironmentTest {
    @Test
    void exposesFluentModViewForLoadedAndAbsentMods(@TempDir Path tempDir) {
        Version version = mock(Version.class);
        when(version.getFriendlyString()).thenReturn("1.2.3");

        ModMetadata metadata = mock(ModMetadata.class);
        when(metadata.getVersion()).thenReturn(version);

        ModOrigin origin = mock(ModOrigin.class);
        Path assetPath = tempDir.resolve("repo/patches");

        ModContainer container = mock(ModContainer.class);
        when(container.getMetadata()).thenReturn(metadata);
        when(container.getOrigin()).thenReturn(origin);
        when(container.findPath("repo/patches")).thenReturn(Optional.of(assetPath));

        FabricEnvironment.Mod loaded = new FabricEnvironment.Mod("examplemod", Optional.of(container));
        assertTrue(loaded.isLoaded());
        assertSame(container, loaded.requireContainer());
        assertEquals(Optional.of(metadata), loaded.metadata());
        assertEquals(Optional.of(version), loaded.version());
        assertEquals("1.2.3", loaded.versionString());
        assertEquals(Optional.of(assetPath), loaded.findPath("repo/patches"));
        assertEquals(Optional.of(origin), loaded.origin());
        assertEquals("examplemod 1.2.3", loaded.describe());

        FabricEnvironment.Mod absent = new FabricEnvironment.Mod("missing", Optional.empty());
        assertFalse(absent.isLoaded());
        assertThrows(NoSuchElementException.class, absent::requireContainer);
        assertTrue(absent.metadata().isEmpty());
        assertTrue(absent.version().isEmpty());
        assertEquals("unknown", absent.versionString());
        assertTrue(absent.findPath("repo/patches").isEmpty());
        assertTrue(absent.origin().isEmpty());
        assertEquals("missing unknown", absent.describe());
    }

    @Test
    void sanitizesPathsAgainstOptionalGameDir(@TempDir Path tempDir) {
        Path gameDir = tempDir.resolve("mc");
        Path inside = gameDir.resolve("config/bazaarutils/settings.json");

        try (MockedStatic<FabricEnvironment> env = mockStatic(FabricEnvironment.class, CALLS_REAL_METHODS)) {
            env.when(FabricEnvironment::getGameDir).thenReturn(Optional.of(gameDir));
            assertEquals("<gameDir>/config/bazaarutils/settings.json", FabricEnvironment.sanitizePath(inside));
        }

        try (MockedStatic<FabricEnvironment> env = mockStatic(FabricEnvironment.class, CALLS_REAL_METHODS)) {
            env.when(FabricEnvironment::getGameDir).thenReturn(Optional.empty());
            assertEquals("settings.json", FabricEnvironment.sanitizePath(inside));
        }
    }
}
