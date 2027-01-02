package com.github.mkram17.bazaarutils.data.stored;

import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.core.DirectWorkerExecutorFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientFixture;
import com.github.mkram17.bazaarutils.utils.storage.DataStorage;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;
import tech.thatgravyboat.skyblockapi.api.data.stored.ProfileStorage;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;
import tech.thatgravyboat.skyblockapi.api.profile.profile.ProfileAPI;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("ProfileFlagsStorage — pure read and co-op persistence on ProfileChangeEvent")
class ProfileFlagsStorageTest {
    private static final String PROFILE_NAME = "FlagsTest";

    @Order(1)
    @RegisterExtension
    final DirectWorkerExecutorFixture workerExecutor = DirectWorkerExecutorFixture.extension();

    @Order(2)
    @RegisterExtension
    final FabricRuntimeFixture fabricRuntime = FabricRuntimeFixture.extension();

    @Order(3)
    @RegisterExtension
    final MinecraftClientFixture minecraft = MinecraftClientFixture.extension();

    @Order(4)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    private UUID playerUuid;
    private ProfileKey activeKey;
    private MockedStatic<ProfileKey> profileKeyMock;
    private String previousProfileName;
    private boolean previousIsLoaded;

    @BeforeEach
    void setUp() throws Exception {
        playerUuid = UUID.randomUUID();
        activeKey = new ProfileKey(playerUuid, PROFILE_NAME);

        previousProfileName = (String) profileApiField("profileName").get(null);
        previousIsLoaded = profileApiField("isLoaded").getBoolean(null);
        profileApiField("profileName").set(null, PROFILE_NAME);
        profileApiField("isLoaded").setBoolean(null, true);
        ProfileStorage.INSTANCE.setCoop(PROFILE_NAME, false);

        profileKeyMock = Mockito.mockStatic(ProfileKey.class, Mockito.withSettings().strictness(Strictness.LENIENT));
        profileKeyMock.when(ProfileKey::current).thenReturn(Optional.of(activeKey));

        ProfileFlagsStorage.FORCE_COOP.set(null);
        ProfileFlagsStorage.FORCE_COOP.reset();
        eventBus.register(new ProfileFlagsStorage());
    }

    @AfterEach
    void tearDown() throws Exception {
        ProfileFlagsStorage.FORCE_COOP.set(null);
        ProfileFlagsStorage.FORCE_COOP.reset();
        ProfileStorage.INSTANCE.removeProfile(PROFILE_NAME);
        profileApiField("profileName").set(null, previousProfileName);
        profileApiField("isLoaded").setBoolean(null, previousIsLoaded);
        if (profileKeyMock != null) {
            profileKeyMock.close();
        }

        deleteRecursively(DataStorage.DEFAULT_PATH.resolve(playerUuid.toString()));
    }

    @Test
    @DisplayName("isKnownCoop is a pure read that reflects live ProfileAPI state without persisting to storage")
    void isKnownCoopDoesNotPersistLiveCoopState() {
        ProfileStorage.INSTANCE.setCoop(PROFILE_NAME, true);

        assertTrue(ProfileFlagsStorage.isKnownCoop(activeKey));
        assertFalse(ProfileFlagsStorage.get(activeKey).isCoop());
    }

    @Test
    @DisplayName("onProfileChange persists co-op state only when ProfileAPI reports co-op and a profile is active")
    void onProfileChangePersistsOnlyWhenCoopAndProfileActive() {
        // Solo profile does not persist co-op.
        ProfileStorage.INSTANCE.setCoop(PROFILE_NAME, false);
        eventBus.post(new ProfileChangeEvent(PROFILE_NAME));
        assertFalse(ProfileFlagsStorage.get(activeKey).isCoop());

        // Co-op without active profile key is a no-op.
        ProfileStorage.INSTANCE.setCoop(PROFILE_NAME, true);
        profileKeyMock.when(ProfileKey::current).thenReturn(Optional.empty());
        eventBus.post(new ProfileChangeEvent(PROFILE_NAME));
        assertFalse(ProfileFlagsStorage.get(activeKey).isCoop());

        // Co-op with active profile key persists to storage.
        profileKeyMock.when(ProfileKey::current).thenReturn(Optional.of(activeKey));
        eventBus.post(new ProfileChangeEvent(PROFILE_NAME));
        assertTrue(ProfileFlagsStorage.get(activeKey).isCoop());
    }

    private static Field profileApiField(String name) throws NoSuchFieldException {
        Field field = ProfileAPI.class.getDeclaredField(name);
        field.setAccessible(true);

        return field;
    }

    private static void deleteRecursively(Path root) {
        if (root == null || !Files.exists(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {}
            });
        } catch (IOException ignored) {}
    }
}
