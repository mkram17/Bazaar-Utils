package com.github.mkram17.bazaarutils.config.patcher;

import com.github.mkram17.bazaarutils.utils.FabricEnvironment;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.ModContainer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("ConfigPatches.loadPatches")
class ConfigPatchesLoadTest {
    @TempDir
    Path tempDir;

    @Test
    @DisplayName("returns empty map when repo/patches is absent or does not exist")
    void returnsEmptyMapWhenMissing() {
        try (MockedStatic<FabricEnvironment> envMock = stubPatchesDir(Optional.empty())) {
            assertEquals(Map.of(), ConfigPatches.loadPatches());
        }

        Path missing = tempDir.resolve("does_not_exist");
        try (MockedStatic<FabricEnvironment> envMock = stubPatchesDir(Optional.of(missing))) {
            assertEquals(Map.of(), ConfigPatches.loadPatches());
        }
    }

    @Test
    @DisplayName("sorts loaded patches numerically by filename digits (patch_2.json before patch_10.json)")
    void sortsPatchesNumericallyByFilename() throws IOException {
        Path patchesDir = Files.createDirectories(tempDir.resolve("patches"));
        Files.writeString(patchesDir.resolve("patch_10.json"), """
                {"type":"bazaarutils:move","from":"second","to":"final"}
                """);
        Files.writeString(patchesDir.resolve("patch_2.json"), """
                {"type":"bazaarutils:move","from":"first","to":"second"}
                """);

        try (MockedStatic<FabricEnvironment> envMock = stubPatchesDir(Optional.of(patchesDir))) {
            Map<Integer, UnaryOperator<JsonObject>> loaded = ConfigPatches.loadPatches();

            assertEquals(List.of(2, 10), new ArrayList<>(loaded.keySet()));

            JsonObject json = JsonParser.parseString("""
                    {"first":"moved"}
                    """).getAsJsonObject();
            loaded.values().forEach(patch -> patch.apply(json));

            assertFalse(json.has("first"));
            assertFalse(json.has("second"));
            assertEquals("moved", json.get("final").getAsString());
        }
    }

    @Test
    @DisplayName("throws RuntimeException on malformed JSON")
    void throwsOnMalformedJson() throws IOException {
        Path patchesDir = Files.createDirectories(tempDir.resolve("patches_bad_json"));
        Files.writeString(patchesDir.resolve("patch_1.json"), "{ not valid json");

        try (MockedStatic<FabricEnvironment> envMock = stubPatchesDir(Optional.of(patchesDir))) {
            RuntimeException ex = assertThrows(RuntimeException.class, ConfigPatches::loadPatches);
            assertTrue(ex.getMessage().contains("Failed to walk patches directory"));
        }
    }

    @Test
    @DisplayName("throws RuntimeException on unknown patch type")
    void throwsOnUnknownPatchType() throws IOException {
        Path patchesDir = Files.createDirectories(tempDir.resolve("patches_unknown_type"));
        Files.writeString(patchesDir.resolve("patch_1.json"), """
                {"type":"bazaarutils:does_not_exist"}
                """);

        try (MockedStatic<FabricEnvironment> envMock = stubPatchesDir(Optional.of(patchesDir))) {
            RuntimeException ex = assertThrows(RuntimeException.class, ConfigPatches::loadPatches);
            assertTrue(ex.getMessage().contains("Failed to walk patches directory"));
        }
    }

    private static MockedStatic<FabricEnvironment> stubPatchesDir(Optional<Path> patchesPath) {
        ModContainer modContainer = Mockito.mock(ModContainer.class);
        Mockito.when(modContainer.findPath("repo/patches")).thenReturn(patchesPath);
        FabricEnvironment.Mod mod = new FabricEnvironment.Mod("bazaarutils", Optional.of(modContainer));

        MockedStatic<FabricEnvironment> envMock = Mockito.mockStatic(FabricEnvironment.class);
        envMock.when(FabricEnvironment::self).thenReturn(mod);
        return envMock;
    }
}
