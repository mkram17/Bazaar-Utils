package com.github.mkram17.bazaarutils.utils.storage;

import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.core.DirectWorkerExecutorFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.io.JsonIO;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("DataStorage — single-file versioned JSON storage")
class DataStorageTest {
    private static final Codec<Payload> V0_CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.fieldOf("legacy").forGetter(Payload::label),
            Codec.INT.fieldOf("count").forGetter(Payload::count)
    ).apply(instance, Payload::new));

    private static final Codec<Payload> V1_CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.fieldOf("label").forGetter(payload -> payload.label().endsWith("-v1") ? payload.label() : payload.label() + "-v1"),
            Codec.INT.fieldOf("count").forGetter(Payload::count)
    ).apply(instance, Payload::new));

    @Order(1)
    @RegisterExtension
    final DirectWorkerExecutorFixture workerExecutor = DirectWorkerExecutorFixture.extension();

    @Order(2)
    @RegisterExtension
    final FabricRuntimeFixture fabricRuntime = FabricRuntimeFixture.extension();

    @Order(3)
    @RegisterExtension
    final PlayerChatFixture playerChat = PlayerChatFixture.extension();

    private final List<Path> filesToClean = new ArrayList<>();

    @AfterEach
    void tearDown() throws IOException {
        for (Path path : filesToClean) {
            Files.deleteIfExists(path);
            if (path.getParent() != null && Files.exists(path.getParent())) {
                try (var siblings = Files.list(path.getParent())) {
                    String prefix = path.getFileName().toString() + ".corrupt-";
                    siblings.filter(sibling -> sibling.getFileName().toString().startsWith(prefix))
                            .forEach(sibling -> {
                                try {
                                    Files.deleteIfExists(sibling);
                                } catch (IOException ignored) {}
                            });
                }
            }
        }

        filesToClean.clear();
    }

    @Test
    @DisplayName("supports get, set, replace, replaceIfChanged, flush, and delete")
    void supportsCrudLifecycleAndFlush() throws IOException {
        String name = uniqueName("crud");
        Path file = track(name);
        var storage = new DataStorage<>(() -> new Payload("init", 0), name, V0_CODEC);

        assertEquals(new Payload("init", 0), storage.get());
        assertFalse(storage.replaceIfChanged(cur -> new Payload("init", 0)));

        workerExecutor.deferIo(true);
        storage.set(new Payload("first", 1));
        assertFalse(Files.exists(file));

        assertTrue(storage.replaceIfChanged(cur -> new Payload("second", cur.count() + 1)));
        assertEquals(new Payload("second", 5), storage.replace(cur -> new Payload(cur.label(), cur.count() + 3)));
        workerExecutor.deferIo(false);
        storage.flush();

        assertEquals(new Payload("second", 5), JsonIO.readAndMigrate(file, 0, ignored -> V0_CODEC).value());

        storage.delete();
        storage.flush();
        assertFalse(Files.exists(file));
    }

    @Test
    @DisplayName("migrates older schema on load and writes upgraded schema on flush")
    void migratesOlderSchemaAndPersistsOnFlush() throws IOException {
        String name = uniqueName("migrate");
        Path file = track(name);
        JsonIO.writeAtomic(file, 0, V0_CODEC, new Payload("old", 9));

        var storage = new DataStorage<>(1, () -> new Payload("default", 0), name, DataStorageTest::versionedCodec);
        assertEquals(new Payload("old-v1", 9), storage.get());

        storage.flush();
        var reRead = JsonIO.readAndMigrate(file, 1, DataStorageTest::versionedCodec);
        assertFalse(reRead.migrated());
        assertEquals(new Payload("old-v1", 9), reRead.value());
    }

    @Test
    @DisplayName("quarantines corrupt file, reports error, and returns default on construction; loadExisting returns null")
    void quarantinesCorruptFileOnLoadAndLoadExistingReturnsNull() throws IOException {
        String name = uniqueName("corrupt");
        Path file = track(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{broken-json", StandardCharsets.UTF_8);

        assertNull(DataStorage.loadExisting(0, uniqueName("absent"), ignored -> V0_CODEC));

        var storage = new DataStorage<>(0, () -> new Payload("fallback", 0), name, ignored -> V0_CODEC);
        assertEquals(new Payload("fallback", 0), storage.get());
        assertFalse(Files.exists(file));

        var error = playerChat.assertError(ErrorSource.of("storage/data/load"));
        assertNotNull(error.cause());
        assertNotNull(error.report());
    }

    @Test
    @DisplayName("cancelPendingSave drops staged write before flush")
    void cancelPendingSaveDropsStagedWrite() {
        String name = uniqueName("cancel");
        Path file = track(name);
        var storage = new DataStorage<>(() -> new Payload("init", 0), name, V0_CODEC);

        workerExecutor.deferIo(true);
        storage.set(new Payload("unsaved", 42));
        storage.cancelPendingSave();
        storage.flush();

        assertFalse(Files.exists(file));
    }

    private Path track(String name) {
        Path path = DataStorage.DEFAULT_PATH.resolve(name + ".json");
        filesToClean.add(path);

        return path;
    }

    private static String uniqueName(String prefix) {
        return "test_" + prefix + "_" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static Codec<Payload> versionedCodec(int version) {
        return switch (version) {
            case 0 -> V0_CODEC;
            case 1 -> V1_CODEC;
            default -> throw new IllegalArgumentException("Unsupported version: " + version);
        };
    }

    private record Payload(String label, int count) {}
}
