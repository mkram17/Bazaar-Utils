package com.github.mkram17.bazaarutils.testsupport.data.stored;

import com.github.mkram17.bazaarutils.data.stored.ProfileFlagsStorage;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.testsupport.FixtureCleanup;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.RequestFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.utils.bazaar.PlayerAccountUpgrades;

import com.mojang.authlib.GameProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.world.entity.player.Inventory;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.AdditionalAnswers;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Isolated per-test profile, flags, and {@link Minecraft} client session fixture.
 *
 * <p>Always supplies a non-null {@link UUID} on {@link GameProfile#id()} so Kotlin non-null
 * getters like {@code McPlayer.INSTANCE.getUuid()} never throw during profile-guard tests.
 */
public final class ProfileSessionFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private static final String DEFAULT_PROFILE_NAME = "MainProfile";
    private static final String DEFAULT_PLAYER_NAME = "TestPlayer";

    private final ProfileKey initialProfile;
    private final UUID fallbackUuid;
    private final Map<ProfileKey, Boolean> coopFlags = new LinkedHashMap<>();
    private final Map<ProfileKey, PlayerAccountUpgrades.BazaarFlipper> flipperTiers = new LinkedHashMap<>();

    private @Nullable ProfileKey activeProfile;
    private String playerName = DEFAULT_PLAYER_NAME;
    private @Nullable Minecraft minecraftClient;

    private @Nullable MockedStatic<ProfileKey> profileKeyMock;
    private @Nullable MockedStatic<ProfileFlagsStorage> profileFlagsMock;
    private @Nullable MockedStatic<Minecraft> minecraftMock;
    private @Nullable MinecraftClientFixture borrowedClientFixture;

    public ProfileSessionFixture() {
        this(RequestFixtures.profile(DEFAULT_PROFILE_NAME), true, null);
    }

    public ProfileSessionFixture(@NotNull ProfileKey primaryProfile) {
        this(primaryProfile, true, null);
    }

    public ProfileSessionFixture(@NotNull MinecraftClientFixture clientFixture) {
        this(RequestFixtures.profile(DEFAULT_PROFILE_NAME), true, clientFixture);
    }

    private ProfileSessionFixture(
            @NotNull ProfileKey primaryProfile,
            boolean startImmediately,
            @Nullable MinecraftClientFixture borrowedClientFixture
    ) {
        this.initialProfile = primaryProfile;
        this.fallbackUuid = primaryProfile.playerUuid();
        this.activeProfile = primaryProfile;
        this.borrowedClientFixture = borrowedClientFixture;
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull ProfileSessionFixture extension() {
        return new ProfileSessionFixture(RequestFixtures.profile(DEFAULT_PROFILE_NAME), false, null);
    }

    public static @NotNull ProfileSessionFixture extension(@NotNull ProfileKey primaryProfile) {
        return new ProfileSessionFixture(primaryProfile, false, null);
    }

    public static @NotNull ProfileSessionFixture extension(@NotNull MinecraftClientFixture clientFixture) {
        return new ProfileSessionFixture(RequestFixtures.profile(DEFAULT_PROFILE_NAME), false, clientFixture);
    }

    public @NotNull ProfileSessionFixture attachTo(@NotNull MinecraftClientFixture clientFixture) {
        this.borrowedClientFixture = clientFixture;
        if (profileKeyMock != null) {
            if (minecraftMock != null) {
                FixtureCleanup.closeSafely(minecraftMock);
                minecraftMock = null;
            }

            configureBorrowedClient(clientFixture);
        }

        return this;
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (profileKeyMock != null) return;

        try {
            this.profileKeyMock = mockProfileKey();
            this.profileFlagsMock = mockProfileFlagsStorage();
            if (borrowedClientFixture != null) {
                configureBorrowedClient(borrowedClientFixture);
            } else {
                this.minecraftMock = mockMinecraft();
            }
        } catch (Throwable failure) {
            close();
            throw failure;
        }
    }

    public @NotNull Inventory withStubPlayerInventory() {
        Inventory inventory = StubContainer.stubPlayerInventory();
        LocalPlayer localPlayer = Mockito.mock(LocalPlayer.class);
        Mockito.lenient().when(localPlayer.getInventory()).thenReturn(inventory);
        setLocalPlayer(localPlayer);

        return inventory;
    }

    public @NotNull ProfileKey requireActiveProfile() {
        if (activeProfile == null) {
            throw new IllegalStateException("No active profile configured in ProfileSessionFixture");
        }

        return activeProfile;
    }

    public @NotNull ProfileSessionFixture setActiveProfile(@Nullable ProfileKey profile) {
        this.activeProfile = profile;
        return this;
    }

    public @NotNull ProfileSessionFixture setLocalPlayer(@Nullable LocalPlayer localPlayer) {
        if (minecraftClient == null) {
            throw new IllegalStateException("ProfileSessionFixture is not started");
        }

        minecraftClient.player = localPlayer;

        return this;
    }

    public @NotNull Minecraft minecraftClient() {
        if (minecraftClient == null) {
            throw new IllegalStateException("ProfileSessionFixture is not started");
        }

        return minecraftClient;
    }

    public @NotNull ProfileSessionFixture setCoop(boolean coop) {
        setCoop(requireActiveProfile(), coop);
        return this;
    }

    public @NotNull ProfileSessionFixture setCoop(@NotNull ProfileKey key, boolean coop) {
        coopFlags.put(key, coop);
        return this;
    }

    public @NotNull ProfileSessionFixture setFlipperTier(@NotNull PlayerAccountUpgrades.BazaarFlipper tier) {
        setFlipperTier(requireActiveProfile(), tier);
        return this;
    }

    public @NotNull ProfileSessionFixture setFlipperTier(@NotNull ProfileKey key, @NotNull PlayerAccountUpgrades.BazaarFlipper tier) {
        flipperTiers.put(key, tier);
        return this;
    }

    // ── JUnit Callbacks ───────────────────────────────────────────────────

    @Override
    public void beforeEach(ExtensionContext context) {
        activeProfile = initialProfile;
        playerName = DEFAULT_PLAYER_NAME;
        coopFlags.clear();
        flipperTiers.clear();
        start();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        close();
    }

    @Override
    public void close() {
        boolean wasActive = profileFlagsMock != null;
        try {
            if (wasActive) {
                ProfileFlagsStorage.FORCE_COOP.reset();
                ProfileFlagsStorage.FORCE_FLIPPER_TIER.reset();
            }
        } finally {
            MockedStatic<Minecraft> activeMinecraft = minecraftMock;
            MockedStatic<ProfileFlagsStorage> activeFlags = profileFlagsMock;
            MockedStatic<ProfileKey> activeProfileKey = profileKeyMock;
            minecraftMock = null;
            minecraftClient = null;
            profileFlagsMock = null;
            profileKeyMock = null;
            activeProfile = initialProfile;
            playerName = DEFAULT_PLAYER_NAME;
            coopFlags.clear();
            flipperTiers.clear();
            FixtureCleanup.closeSafely(activeMinecraft, activeFlags, activeProfileKey);
        }
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private MockedStatic<ProfileKey> mockProfileKey() {
        MockedStatic<ProfileKey> mock = Mockito.mockStatic(
                ProfileKey.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        try {
            mock.when(ProfileKey::current).thenAnswer(invocation -> Optional.ofNullable(activeProfile));
            mock.when(() -> ProfileKey.requireProfile(Mockito.nullable(String.class)))
                    .thenAnswer(AdditionalAnswers.answer(this::requireActiveProfileForContext));

            return mock;
        } catch (Throwable failure) {
            if (!mock.isClosed()) {
                mock.close();
            }

            throw failure;
        }
    }

    private MockedStatic<ProfileFlagsStorage> mockProfileFlagsStorage() {
        MockedStatic<ProfileFlagsStorage> mock = Mockito.mockStatic(
                ProfileFlagsStorage.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        try {
            mock.when(() -> ProfileFlagsStorage.isKnownCoop(Mockito.any()))
                    .thenAnswer(AdditionalAnswers.answer(this::isKnownCoop));
            mock.when(() -> ProfileFlagsStorage.markObservedCoop(Mockito.any()))
                    .thenAnswer(AdditionalAnswers.answerVoid(this::markObservedCoop));
            mock.when(() -> ProfileFlagsStorage.effectiveBazaarFlipperTier(Mockito.any()))
                    .thenAnswer(AdditionalAnswers.answer(this::effectiveFlipperTier));
            mock.when(() -> ProfileFlagsStorage.peekEffectiveBazaarFlipperTier(Mockito.any()))
                    .thenAnswer(AdditionalAnswers.answer(this::peekEffectiveFlipperTier));
            mock.when(() -> ProfileFlagsStorage.markBazaarFlipperTier(Mockito.any(), Mockito.any()))
                    .thenAnswer(AdditionalAnswers.answerVoid(this::markFlipperTier));
            mock.when(() -> ProfileFlagsStorage.get(Mockito.any()))
                    .thenAnswer(AdditionalAnswers.answer(this::profileFlagsData));
            mock.when(() -> ProfileFlagsStorage.peek(Mockito.any()))
                    .thenAnswer(AdditionalAnswers.answer(this::peekProfileFlagsData));

            return mock;
        } catch (Throwable failure) {
            if (!mock.isClosed()) {
                mock.close();
            }

            throw failure;
        }
    }

    private void configureBorrowedClient(@NotNull MinecraftClientFixture clientFixture) {
        if (!clientFixture.isStarted()) {
            clientFixture.start();
        }

        clientFixture.withGameProfile(
                () -> activeProfile != null ? activeProfile.playerUuid() : fallbackUuid,
                () -> playerName);
        this.minecraftClient = clientFixture.client();
    }

    private MockedStatic<Minecraft> mockMinecraft() {
        GameProfile gameProfile = Mockito.mock(GameProfile.class);
        Mockito.lenient().when(gameProfile.name()).thenAnswer(invocation -> playerName);
        Mockito.lenient().when(gameProfile.id()).thenAnswer(invocation ->
                activeProfile != null ? activeProfile.playerUuid() : fallbackUuid);

        Minecraft client = Mockito.mock(Minecraft.class);
        SoundManager defaultSoundManager = Mockito.mock(SoundManager.class);
        Mockito.lenient().when(defaultSoundManager.getAvailableSounds()).thenReturn(List.of());
        Mockito.lenient().when(client.getSoundManager()).thenReturn(defaultSoundManager);
        Mockito.lenient().when(client.getGameProfile()).thenReturn(gameProfile);
        Mockito.lenient().when(client.isSameThread()).thenReturn(true);
        Mockito.lenient().doAnswer(AdditionalAnswers.answerVoid(this::runImmediate))
                .when(client).execute(Mockito.any(Runnable.class));
        this.minecraftClient = client;

        MockedStatic<Minecraft> mock = Mockito.mockStatic(
                Minecraft.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        try {
            mock.when(Minecraft::getInstance).thenReturn(client);
            return mock;
        } catch (Throwable failure) {
            if (!mock.isClosed()) {
                mock.close();
            }

            throw failure;
        }
    }

    private @Nullable ProfileKey requireActiveProfileForContext(@Nullable String ignoredContext) {
        return activeProfile;
    }

    private boolean isKnownCoop(@NotNull ProfileKey key) {
        Boolean override = ProfileFlagsStorage.FORCE_COOP.get();
        if (override != null) return override;
        return coopFlags.getOrDefault(key, false);
    }

    private void markObservedCoop(@NotNull ProfileKey key) {
        coopFlags.put(key, true);
    }

    private @NotNull PlayerAccountUpgrades.BazaarFlipper effectiveFlipperTier(@NotNull ProfileKey key) {
        PlayerAccountUpgrades.BazaarFlipper override = ProfileFlagsStorage.FORCE_FLIPPER_TIER.get();
        if (override != null) return override;
        return flipperTiers.getOrDefault(key, PlayerAccountUpgrades.BazaarFlipper.NOT_UPGRADED);
    }

    private @NotNull Optional<PlayerAccountUpgrades.BazaarFlipper> peekEffectiveFlipperTier(@NotNull ProfileKey key) {
        PlayerAccountUpgrades.BazaarFlipper override = ProfileFlagsStorage.FORCE_FLIPPER_TIER.get();
        if (override != null) return Optional.of(override);
        return Optional.ofNullable(flipperTiers.get(key));
    }

    private void markFlipperTier(@NotNull ProfileKey key, @NotNull PlayerAccountUpgrades.BazaarFlipper tier) {
        flipperTiers.put(key, tier);
    }

    private @NotNull ProfileFlagsStorage.Data profileFlagsData(@NotNull ProfileKey key) {
        return new ProfileFlagsStorage.Data(
                coopFlags.getOrDefault(key, false),
                flipperTiers.getOrDefault(key, PlayerAccountUpgrades.BazaarFlipper.NOT_UPGRADED));
    }

    private @NotNull Optional<ProfileFlagsStorage.Data> peekProfileFlagsData(@NotNull ProfileKey key) {
        if (!coopFlags.containsKey(key) && !flipperTiers.containsKey(key)) {
            return Optional.empty();
        }

        return Optional.of(profileFlagsData(key));
    }

    private void runImmediate(@Nullable Runnable task) {
        if (task != null) {
            task.run();
        }
    }
}
