package com.github.mkram17.bazaarutils.testsupport.utils.minecraft;

import com.github.mkram17.bazaarutils.testsupport.FixtureCleanup;
import com.mojang.authlib.GameProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.components.toasts.ToastManager;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.sounds.SoundManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.AdditionalAnswers;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Single owner of {@code MockedStatic<Minecraft>} per test thread so client-facing fixtures
 * ({@code ProfileSessionFixture}, {@code SoundManagerFixture}, screen/chat/controller tests)
 * can compose without duplicate static-mock collisions.
 */
public final class MinecraftClientFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private static final UUID DEFAULT_UUID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final String DEFAULT_PLAYER_NAME = "TestPlayer";

    private final Deque<Runnable> queuedTasks = new ArrayDeque<>();
    private final List<Screen> screenTransitions = new ArrayList<>();

    private @Nullable MockedStatic<Minecraft> minecraftMock;
    private @Nullable Minecraft clientMock;
    private @Nullable Minecraft activeClient;
    private @Nullable GameProfile gameProfile;
    private @NotNull Supplier<UUID> profileIdSupplier = () -> DEFAULT_UUID;
    private @NotNull Supplier<String> profileNameSupplier = () -> DEFAULT_PLAYER_NAME;
    private boolean sameThread = true;
    private boolean runTasksImmediately = true;
    private boolean windowActive = true;

    public MinecraftClientFixture() {
        this(true);
    }

    private MinecraftClientFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull MinecraftClientFixture extension() {
        return new MinecraftClientFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (minecraftMock != null) return;

        GameProfile profile = Mockito.mock(GameProfile.class);
        Mockito.lenient().when(profile.id()).thenAnswer(ignored -> profileIdSupplier.get());
        Mockito.lenient().when(profile.name()).thenAnswer(ignored -> profileNameSupplier.get());

        Minecraft client = Mockito.mock(Minecraft.class);
        Mockito.lenient().when(client.getGameProfile()).thenReturn(profile);
        Mockito.lenient().when(client.isSameThread()).thenAnswer(ignored -> sameThread);
        Mockito.lenient().when(client.isWindowActive()).thenAnswer(ignored -> windowActive);
        Mockito.lenient().doAnswer(AdditionalAnswers.answerVoid(this::handleTask))
                .when(client).execute(Mockito.any(Runnable.class));
        Mockito.lenient().doAnswer(AdditionalAnswers.answerVoid(this::handleTask))
                .when(client).schedule(Mockito.any(Runnable.class));

        MockedStatic<Minecraft> mock = Mockito.mockStatic(
                Minecraft.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        this.gameProfile = profile;
        this.clientMock = client;
        this.activeClient = client;
        this.minecraftMock = mock;
        try {
            mock.when(Minecraft::getInstance).thenAnswer(ignored -> activeClient);
        } catch (Throwable failure) {
            close();
            throw failure;
        }
    }

    public boolean isStarted() {
        return minecraftMock != null;
    }

    public @NotNull Minecraft client() {
        if (clientMock == null) {
            throw new IllegalStateException("MinecraftClientFixture is not started");
        }
        return clientMock;
    }

    public @NotNull MinecraftClientFixture setClient(@Nullable Minecraft client) {
        this.activeClient = client;
        return this;
    }

    public @NotNull MinecraftClientFixture detachClient() {
        this.activeClient = null;
        return this;
    }

    public @NotNull MinecraftClientFixture setSameThread(boolean sameThread) {
        this.sameThread = sameThread;
        return this;
    }

    public @NotNull MinecraftClientFixture runTasksImmediately(boolean runTasksImmediately) {
        this.runTasksImmediately = runTasksImmediately;
        return this;
    }

    public @NotNull List<Runnable> queuedTasks() {
        return List.copyOf(queuedTasks);
    }

    public int drainTasks() {
        int ran = 0;
        while (!queuedTasks.isEmpty()) {
            Runnable next = queuedTasks.removeFirst();
            next.run();
            ran++;
        }
        return ran;
    }

    public @NotNull MinecraftClientFixture clearTasks() {
        queuedTasks.clear();
        return this;
    }

    public @NotNull MinecraftClientFixture withGameProfile(
            @NotNull Supplier<UUID> idSupplier,
            @NotNull Supplier<String> nameSupplier
    ) {
        this.profileIdSupplier = idSupplier;
        this.profileNameSupplier = nameSupplier;
        return this;
    }

    public @NotNull MinecraftClientFixture setPlayerName(@NotNull String playerName) {
        this.profileNameSupplier = () -> playerName;
        return this;
    }

    public @NotNull MinecraftClientFixture withGui(@Nullable Gui gui) {
        MinecraftClientReflection.setClientGui(client(), gui);
        return this;
    }

    public @NotNull MinecraftClientFixture withLocalPlayer(@Nullable LocalPlayer player) {
        client().player = player;
        return this;
    }

    public @NotNull MinecraftClientFixture withLevel(@Nullable ClientLevel level) {
        client().level = level;
        return this;
    }

    public @NotNull MinecraftClientFixture withSoundManager(@Nullable SoundManager soundManager) {
        Mockito.lenient().when(client().getSoundManager()).thenReturn(soundManager);
        return this;
    }

    public @NotNull MinecraftClientFixture withToastManager(@Nullable ToastManager toastManager) {
        Gui gui = client().gui;
        if (gui == null) {
            gui = Mockito.mock(Gui.class);
            withGui(gui);
        }
        Mockito.lenient().when(gui.toastManager()).thenReturn(toastManager);
        return this;
    }

    public @NotNull MinecraftClientFixture setWindowActive(boolean windowActive) {
        this.windowActive = windowActive;
        return this;
    }

    public @NotNull MinecraftClientFixture withScreen(@Nullable Screen screen) {
        Gui gui = client().gui;
        if (gui == null) {
            gui = Mockito.mock(Gui.class);
            withGui(gui);
        }
        Mockito.lenient().when(gui.screen()).thenReturn(screen);
        return this;
    }

    public @NotNull List<Screen> screenTransitions() {
        return List.copyOf(screenTransitions);
    }

    public @NotNull MinecraftClientFixture clearScreenTransitions() {
        screenTransitions.clear();
        return this;
    }

    // ── JUnit Callbacks ───────────────────────────────────────────────────

    @Override
    public void beforeEach(ExtensionContext context) {
        resetState();
        start();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        close();
    }

    @Override
    public void close() {
        MockedStatic<Minecraft> activeMock = minecraftMock;
        minecraftMock = null;
        clientMock = null;
        activeClient = null;
        gameProfile = null;
        resetState();
        FixtureCleanup.closeSafely(activeMock);
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private void resetState() {
        queuedTasks.clear();
        screenTransitions.clear();
        profileIdSupplier = () -> DEFAULT_UUID;
        profileNameSupplier = () -> DEFAULT_PLAYER_NAME;
        sameThread = true;
        runTasksImmediately = true;
        windowActive = true;
    }

    private void handleTask(@Nullable Runnable task) {
        if (task == null) return;
        if (runTasksImmediately) {
            task.run();
        } else {
            queuedTasks.addLast(task);
        }
    }
}
