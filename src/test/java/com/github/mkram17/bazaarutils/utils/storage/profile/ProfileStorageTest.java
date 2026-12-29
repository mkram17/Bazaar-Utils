package com.github.mkram17.bazaarutils.utils.storage.profile;

import com.github.mkram17.bazaarutils.core.module.RegistrationScope;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.io.JsonIO;
import com.github.mkram17.bazaarutils.utils.storage.DataStorage;
import com.mojang.authlib.GameProfile;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.AdditionalAnswers;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.quality.Strictness;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("ProfileStorage — active-profile storage and ProfileIdentity")
@ExtendWith(MockitoExtension.class)
class ProfileStorageTest {
    private static final Codec<List<String>> LIST_CODEC = Codec.STRING.listOf()
            .xmap(ArrayList::new, List::copyOf);

    @Order(1)
    @RegisterExtension
    final FabricRuntimeFixture fabricRuntime = FabricRuntimeFixture.extension();

    @Order(2)
    @RegisterExtension
    final PlayerChatFixture playerChat = PlayerChatFixture.extension();

    private final AtomicReference<@Nullable UUID> activePlayerUuid = new AtomicReference<>();
    private final List<UUID> createdPlayerUuids = new ArrayList<>();

    private ProfileStorage.Listener profileListener;

    private @Nullable MockedStatic<RegistrationScope> registrationScopeMock;
    private @Nullable MockedStatic<Minecraft> minecraftMock;

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void setUp() {
        try {
            registrationScopeMock = Mockito.mockStatic(
                    RegistrationScope.class,
                    Mockito.withSettings().strictness(Strictness.LENIENT));
            registrationScopeMock.when(() -> RegistrationScope.wrap(any(), any()))
                    .thenAnswer(AdditionalAnswers.answerVoid((Object instance, Runnable action) -> {}));

            GameProfile gameProfile = mock(GameProfile.class);
            Mockito.lenient().when(gameProfile.id()).thenAnswer(invocation -> activePlayerUuid.get());

            Minecraft minecraft = mock(Minecraft.class);
            Mockito.lenient().when(minecraft.getGameProfile()).thenReturn(gameProfile);

            minecraftMock = Mockito.mockStatic(
                    Minecraft.class,
                    Mockito.withSettings().strictness(Strictness.LENIENT));
            minecraftMock.when(Minecraft::getInstance).thenReturn(minecraft);

            profileListener = new ProfileStorage.Listener();
            switchProfile(null);
        } catch (Throwable failure) {
            closeStatics();
            throw failure;
        }
    }

    @AfterEach
    void tearDown() {
        try {
            ProfileStorage.flushAll();
            switchProfile(null);
            activePlayerUuid.set(null);
            for (UUID playerUuid : createdPlayerUuids) {
                deleteRecursively(DataStorage.DEFAULT_PATH.resolve(playerUuid.toString()));
            }
            createdPlayerUuids.clear();
        } finally {
            closeStatics();
        }
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("ProfileIdentity validation and formatting")
    class ProfileIdentityContract {
        @ParameterizedTest(name = "profileName=\"{0}\"")
        @DisplayName("Rejects blank profile names")
        @ValueSource(strings = {"", " ", "   ", "\t\n"})
        void rejectsBlankProfileName(String blankName) {
            UUID playerUuid = UUID.randomUUID();
            assertThrows(IllegalArgumentException.class, () -> new ProfileIdentity(playerUuid, blankName));
        }

        @Test
        @DisplayName("Formats toString as playerUuid:profileName")
        void formatsToStringAsUuidColonProfile() {
            UUID playerUuid = UUID.fromString("11111111-2222-3333-4444-555555555555");
            ProfileIdentity identity = new ProfileIdentity(playerUuid, "Pineapple");

            assertEquals("11111111-2222-3333-4444-555555555555:Pineapple", identity.toString());
        }
    }

    @Nested
    @DisplayName("Lifecycle, isolation, and slot-swap hooks")
    class LifecycleAndProfileIsolation {
        @Test
        @DisplayName("Returns null and ignores writes until an active non-blank profile is selected")
        void returnsNullBeforeProfileIsActive() {
            activePlayerUuid.set(newPlayerUuid());
            var storage = new ProfileStorage<List<String>>(ArrayList::new, "guard_test", LIST_CODEC);

            assertNull(storage.get());
            storage.set(new ArrayList<>(List.of("ignored")));
            storage.edit(entries -> entries.add("ignored"));
            assertNull(storage.get());

            switchProfile("   ");
            assertNull(storage.get());
        }

        @Test
        @DisplayName("Initializes defaults per profile and isolates persisted data across profile switches")
        void isolatesDataAcrossProfileSwitches() {
            UUID playerUuid = newPlayerUuid();
            activePlayerUuid.set(playerUuid);
            var storage = new ProfileStorage<List<String>>(ArrayList::new, "profile_iso", LIST_CODEC);

            switchProfile("Apple");
            List<String> appleData = storage.get();
            assertNotNull(appleData);
            assertTrue(appleData.isEmpty());
            storage.edit(entries -> entries.add("apple-entry"));
            ProfileStorage.flushAll();

            switchProfile("Banana");
            List<String> bananaData = storage.get();
            assertNotNull(bananaData);
            assertTrue(bananaData.isEmpty());
            storage.edit(entries -> entries.add("banana-entry"));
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
            var storage = new ProfileStorage<List<String>>(ArrayList::new, "player_iso", LIST_CODEC);

            switchProfile("Peach");
            activePlayerUuid.set(playerOne);
            storage.set(new ArrayList<>(List.of("p1-item")));
            ProfileStorage.flushAll();

            activePlayerUuid.set(playerTwo);
            assertEquals(List.of(), storage.get());
            storage.set(new ArrayList<>(List.of("p2-item")));
            ProfileStorage.flushAll();

            activePlayerUuid.set(playerOne);
            assertEquals(List.of("p1-item"), storage.get());
        }

        @Test
        @DisplayName("Flushes dirty outgoing profile automatically before loading incoming profile")
        void flushesDirtyOutgoingProfileOnSwitch() {
            UUID playerUuid = newPlayerUuid();
            activePlayerUuid.set(playerUuid);
            var storage = new ProfileStorage<List<String>>(ArrayList::new, "auto_flush", LIST_CODEC);

            switchProfile("Mango");
            storage.edit(entries -> entries.add("unsaved-before-switch"));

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
                    ArrayList::new,
                    "hooks_test",
                    ignoredVersion -> LIST_CODEC,
                    loaded -> events.add("load:" + loaded),
                    unloaded -> events.add("unload:" + unloaded));

            switchProfile("Lemon");
            storage.set(new ArrayList<>(List.of("first")));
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
                    () -> new ArrayList<>(List.of("recovered-default")),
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
                    ArrayList::new,
                    "delete_test",
                    ignoredVersion -> LIST_CODEC,
                    null,
                    unloaded -> unloadedSnapshots.add(List.copyOf(unloaded)));

            switchProfile("Orange");
            storage.set(new ArrayList<>(List.of("to-delete")));
            ProfileStorage.flushAll();

            Path targetPath = storagePath(playerUuid, "Orange", "delete_test");
            assertTrue(Files.exists(targetPath));

            storage.delete();
            assertFalse(Files.exists(targetPath));
            assertEquals(List.of("to-delete"), unloadedSnapshots.getLast());

            assertEquals(List.of(), storage.get());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private void closeStatics() {
        if (minecraftMock != null && !minecraftMock.isClosed()) {
            minecraftMock.close();
        }
        minecraftMock = null;
        if (registrationScopeMock != null && !registrationScopeMock.isClosed()) {
            registrationScopeMock.close();
        }
        registrationScopeMock = null;
    }

    private UUID newPlayerUuid() {
        UUID playerUuid = UUID.randomUUID();
        createdPlayerUuids.add(playerUuid);
        return playerUuid;
    }

    private void switchProfile(@Nullable String profileName) {
        ProfileChangeEvent event = mock(ProfileChangeEvent.class);
        when(event.getName()).thenReturn(profileName);
        try {
            var method = ProfileStorage.Listener.class.getDeclaredMethod("onProfileSwitch", ProfileChangeEvent.class);
            method.setAccessible(true);
            method.invoke(profileListener, event);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("Failed to invoke ProfileStorage.Listener#onProfileSwitch", exception);
        }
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
