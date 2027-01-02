package com.github.mkram17.bazaarutils.utils.storage.profile;

import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.io.JsonIO;
import com.github.mkram17.bazaarutils.utils.storage.DataStorage;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("ProfileStorage — active-profile storage")
class ProfileStorageTest {
    private static final Codec<List<String>> LIST_CODEC = Codec.STRING.listOf();

    @Order(1)
    @RegisterExtension
    final FabricRuntimeFixture fabricRuntime = FabricRuntimeFixture.extension();

    @Order(2)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    @Order(3)
    @RegisterExtension
    final PlayerChatFixture playerChat = PlayerChatFixture.extension();

    @Order(4)
    @RegisterExtension
    final MinecraftClientFixture minecraft = MinecraftClientFixture.extension();

    private final AtomicReference<@Nullable UUID> activePlayerUuid = new AtomicReference<>();
    private final List<UUID> createdPlayerUuids = new ArrayList<>();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void setUp() {
        minecraft.withGameProfile(activePlayerUuid::get, () -> "TestPlayer");
        eventBus.register(new ProfileStorage.Listener());
        switchProfile(null);
    }

    @AfterEach
    void tearDown() {
        ProfileStorage.flushAll();
        switchProfile(null);
        activePlayerUuid.set(null);
        for (UUID playerUuid : createdPlayerUuids) {
            deleteRecursively(DataStorage.DEFAULT_PATH.resolve(playerUuid.toString()));
        }

        createdPlayerUuids.clear();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Lifecycle, isolation, and slot-swap hooks")
    class LifecycleAndProfileIsolation {
        @Test
        @DisplayName("Returns null and ignores writes until an active non-blank profile is selected")
        void returnsNullBeforeProfileIsActive() {
            activePlayerUuid.set(newPlayerUuid());
            var storage = new ProfileStorage<List<String>>(List::of, "guard_test", LIST_CODEC);

            assertNull(storage.get());
            storage.set(List.of("ignored"));
            assertNull(storage.replace(entries -> append(entries, "ignored")));
            assertFalse(storage.replaceIfChanged(entries -> append(entries, "ignored")));
            assertNull(storage.get());

            switchProfile("   ");
            assertNull(storage.get());
        }

        @Test
        @DisplayName("Initializes defaults per profile and isolates persisted data across profile switches")
        void isolatesDataAcrossProfileSwitches() {
            UUID playerUuid = newPlayerUuid();
            activePlayerUuid.set(playerUuid);
            var storage = new ProfileStorage<List<String>>(List::of, "profile_iso", LIST_CODEC);

            switchProfile("Apple");
            List<String> appleData = storage.get();
            assertNotNull(appleData);
            assertTrue(appleData.isEmpty());
            storage.replace(entries -> append(entries, "apple-entry"));
            ProfileStorage.flushAll();

            switchProfile("Banana");
            List<String> bananaData = storage.get();
            assertNotNull(bananaData);
            assertTrue(bananaData.isEmpty());
            storage.replace(entries -> append(entries, "banana-entry"));
            ProfileStorage.flushAll();

            switchProfile("Apple");
            assertEquals(List.of("apple-entry"), storage.get());
            assertTrue(Files.exists(storagePath(playerUuid, "Apple", "profile_iso")));
            assertTrue(Files.exists(storagePath(playerUuid, "Banana", "profile_iso")));
        }

        @Test
        @DisplayName("Isolates data across distinct players sharing the same profile name")
        void isolatesDataAcrossPlayers() {
            UUID playerOne = newPlayerUuid();
            UUID playerTwo = newPlayerUuid();
            var storage = new ProfileStorage<List<String>>(List::of, "player_iso", LIST_CODEC);

            switchProfile("Peach");
            activePlayerUuid.set(playerOne);
            storage.set(List.of("p1-item"));
            ProfileStorage.flushAll();

            activePlayerUuid.set(playerTwo);
            assertEquals(List.of(), storage.get());
            storage.set(List.of("p2-item"));
            ProfileStorage.flushAll();

            activePlayerUuid.set(playerOne);
            assertEquals(List.of("p1-item"), storage.get());
        }

        @Test
        @DisplayName("Preserves staged outgoing profile writes across rapid profile switches")
        void preservesStagedOutgoingProfileOnSwitch() {
            UUID playerUuid = newPlayerUuid();
            activePlayerUuid.set(playerUuid);
            var storage = new ProfileStorage<List<String>>(List::of, "auto_flush", LIST_CODEC);

            switchProfile("Mango");
            storage.replace(entries -> append(entries, "unsaved-before-switch"));

            switchProfile("Kiwi");
            assertEquals(List.of(), storage.get());

            switchProfile("Mango");
            assertEquals(List.of("unsaved-before-switch"), storage.get());
        }

        @Test
        @DisplayName("Invokes onUnload before onLoad when swapping active slots")
        void invokesOnUnloadBeforeOnLoadDuringSlotSwap() {
            UUID playerUuid = newPlayerUuid();
            activePlayerUuid.set(playerUuid);
            List<String> events = new ArrayList<>();

            var storage = new ProfileStorage<List<String>>(
                    0,
                    List::of,
                    "hooks_test",
                    ignoredVersion -> LIST_CODEC,
                    loaded -> events.add("load:" + loaded),
                    unloaded -> events.add("unload:" + unloaded));

            switchProfile("Lemon");
            storage.set(List.of("first"));
            ProfileStorage.flushAll();

            switchProfile("Lime");
            storage.get();

            assertEquals(
                    List.of(
                            "load:[]",
                            "unload:[]",
                            "load:[first]",
                            "unload:[first]",
                            "load:[]"),
                    events);
        }

        @Test
        @DisplayName("Advances generation on load, set, replace, and changed replaceIfChanged")
        void advancesGenerationOnMutations() {
            UUID playerUuid = newPlayerUuid();
            activePlayerUuid.set(playerUuid);
            var storage = new ProfileStorage<List<String>>(List::of, "gen_test", LIST_CODEC);

            var gen = storage.generation();
            Object initialStamp = gen.capture();
            switchProfile("Berry");
            storage.get();
            assertFalse(gen.isCurrent(initialStamp));

            Object afterLoadStamp = gen.capture();
            assertFalse(storage.replaceIfChanged(entries -> entries));
            assertTrue(gen.isCurrent(afterLoadStamp));

            assertTrue(storage.replaceIfChanged(entries -> append(entries, "one")));
            assertFalse(gen.isCurrent(afterLoadStamp));

            Object afterChangeStamp = gen.capture();
            storage.delete();
            assertFalse(gen.isCurrent(afterChangeStamp));
        }
    }

    @Nested
    @DisplayName("Migration, corruption recovery, and deletion")
    class PersistenceMigrationAndRecovery {
        @Test
        @DisplayName("Migrates older schema version on load and re-saves upgraded version on flushAll")
        void migratesOlderSchemaVersionAndPersistsOnFlush() throws IOException {
            UUID playerUuid = newPlayerUuid();
            activePlayerUuid.set(playerUuid);
            Path targetPath = storagePath(playerUuid, "Coconut", "migrated_note");

            JsonIO.writeAtomic(targetPath, 0, noteCodec(0), new VersionedNote("legacy", 0));

            var storage = new ProfileStorage<>(1, () -> new VersionedNote("default", 1), "migrated_note", ProfileStorageTest::noteCodec);
            switchProfile("Coconut");

            VersionedNote loaded = storage.get();
            assertNotNull(loaded);
            assertEquals("legacy-migrated", loaded.label());
            assertEquals(1, loaded.schemaRev());

            ProfileStorage.flushAll();
            var reRead = JsonIO.readAndMigrate(targetPath, 1, ProfileStorageTest::noteCodec);
            assertFalse(reRead.migrated());
            assertEquals(new VersionedNote("legacy-migrated", 1), reRead.value());
        }

        @Test
        @DisplayName("Quarantines corrupt file, reports error, and resets to default value")
        void quarantinesCorruptFileAndResetsToDefaults() throws IOException {
            UUID playerUuid = newPlayerUuid();
            activePlayerUuid.set(playerUuid);
            Path targetPath = storagePath(playerUuid, "Papaya", "corrupt_list");
            Files.createDirectories(targetPath.getParent());
            Files.writeString(targetPath, "{not valid json", StandardCharsets.UTF_8);

            var storage = new ProfileStorage<List<String>>(
                    () -> List.of("recovered-default"),
                    "corrupt_list",
                    LIST_CODEC);
            switchProfile("Papaya");

            List<String> loaded = storage.get();
            assertEquals(List.of("recovered-default"), loaded);

            var error = playerChat.assertError(ErrorSource.of("storage/profile/load"));
            assertEquals("Failed to load saved data for profile Papaya (corrupt_list)", error.message());
            assertNotNull(error.cause());
            assertNotNull(error.report());

            try (Stream<Path> siblings = Files.list(targetPath.getParent())) {
                boolean hasQuarantinedFile = siblings
                        .map(sibling -> sibling.getFileName().toString())
                        .anyMatch(name -> name.startsWith("corrupt_list.json.corrupt-"));
                assertTrue(hasQuarantinedFile, "Expected corrupt file to be quarantined alongside fresh file");
            }
        }

        @Test
        @DisplayName("Deletes persisted file, fires onUnload, and reinitializes defaults on next get")
        void deleteRemovesFileAndUnloadsSlot() {
            UUID playerUuid = newPlayerUuid();
            activePlayerUuid.set(playerUuid);
            List<List<String>> unloadedSnapshots = new ArrayList<>();

            var storage = new ProfileStorage<List<String>>(
                    0,
                    List::of,
                    "delete_test",
                    ignoredVersion -> LIST_CODEC,
                    null,
                    unloaded -> unloadedSnapshots.add(List.copyOf(unloaded)));

            switchProfile("Orange");
            storage.set(List.of("to-delete"));
            ProfileStorage.flushAll();

            Path targetPath = storagePath(playerUuid, "Orange", "delete_test");
            assertTrue(Files.exists(targetPath));

            storage.delete();
            ProfileStorage.flushAll();
            assertFalse(Files.exists(targetPath));
            assertEquals(List.of("to-delete"), unloadedSnapshots.getLast());

            assertEquals(List.of(), storage.get());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static List<String> append(List<String> existing, String item) {
        List<String> next = new ArrayList<>(existing.size() + 1);
        next.addAll(existing);
        next.add(item);

        return List.copyOf(next);
    }

    private UUID newPlayerUuid() {
        UUID playerUuid = UUID.randomUUID();
        createdPlayerUuids.add(playerUuid);

        return playerUuid;
    }

    private void switchProfile(@Nullable String profileName) {
        ProfileChangeEvent event = mock(ProfileChangeEvent.class);
        when(event.getName()).thenReturn(profileName);
        eventBus.post(event, null);
    }

    private static Path storagePath(UUID playerUuid, String profileName, String fileName) {
        return DataStorage.DEFAULT_PATH
                .resolve(playerUuid.toString())
                .resolve(profileName)
                .resolve(fileName + ".json");
    }

    private static Codec<VersionedNote> noteCodec(int version) {
        return switch (version) {
            case 0 -> RecordCodecBuilder.create(instance -> instance.group(
                    Codec.STRING.fieldOf("oldLabel").forGetter(VersionedNote::label)
            ).apply(instance, label -> new VersionedNote(label, 0)));
            case 1 -> RecordCodecBuilder.create(instance -> instance.group(
                    Codec.STRING.fieldOf("label").forGetter(note -> note.schemaRev() == 0 ? note.label() + "-migrated" : note.label()),
                    Codec.INT.fieldOf("rev").forGetter(note -> Math.max(1, note.schemaRev()))
            ).apply(instance, VersionedNote::new));
            default -> throw new IllegalArgumentException("Unsupported version: " + version);
        };
    }

    private static void deleteRecursively(Path root) {
        if (root == null || !Files.exists(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // Best-effort cleanup of test player directories.
                }
            });
        } catch (IOException ignored) {
            // Best-effort cleanup of test player directories.
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private record VersionedNote(String label, int schemaRev) {}
}
