package com.github.mkram17.bazaarutils.testsupport.utils.minecraft.sound;

import com.github.mkram17.bazaarutils.testsupport.FixtureCleanup;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientFixture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

/**
 * Isolated {@link Minecraft} + {@link SoundManager} test harness for sound domain,
 * repository, config renderer, and notification tests. Each fixture allocates a distinct
 * {@link SoundManager} mock so {@code SoundsRepo}'s identity-based snapshot cache isolates
 * naturally without any test-only production hooks.
 */
public final class SoundManagerFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private final Map<Identifier, WeighedSoundEvents> eventsById = new HashMap<>();
    private final List<SoundInstance> playedSounds = new CopyOnWriteArrayList<>();
    private final List<SoundInstance> stoppedSounds = new CopyOnWriteArrayList<>();

    private @Nullable Minecraft client;
    private @Nullable SoundManager soundManager;
    private List<Identifier> available = List.of();

    private @Nullable MockedStatic<Minecraft> minecraftStatic;
    private @Nullable MinecraftClientFixture borrowedClientFixture;

    public SoundManagerFixture() {
        this(true, null);
    }

    public SoundManagerFixture(@NotNull MinecraftClientFixture clientFixture) {
        this(true, clientFixture);
    }

    private SoundManagerFixture(boolean startImmediately, @Nullable MinecraftClientFixture borrowedClientFixture) {
        this.borrowedClientFixture = borrowedClientFixture;
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull SoundManagerFixture extension() {
        return new SoundManagerFixture(false, null);
    }

    public static @NotNull SoundManagerFixture extension(@NotNull MinecraftClientFixture clientFixture) {
        return new SoundManagerFixture(false, clientFixture);
    }

    public @NotNull SoundManagerFixture attachTo(@NotNull MinecraftClientFixture clientFixture) {
        this.borrowedClientFixture = clientFixture;
        return this;
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (soundManager != null) return;
        available = List.of();
        eventsById.clear();
        clearRecorded();

        SoundManager manager = mock(SoundManager.class);
        lenient().when(manager.getAvailableSounds()).thenAnswer(invocation -> available);
        lenient().when(manager.getSoundEvent(any(Identifier.class)))
                .thenAnswer(invocation -> eventsById.get(invocation.getArgument(0)));
        lenient().when(manager.play(any())).thenAnswer(invocation -> {
            SoundInstance instance = invocation.getArgument(0, SoundInstance.class);
            if (instance != null) {
                playedSounds.add(instance);
            }
            return SoundEngine.PlayResult.STARTED;
        });
        lenient().doAnswer(invocation -> {
            SoundInstance instance = invocation.getArgument(0, SoundInstance.class);
            if (instance != null) {
                stoppedSounds.add(instance);
            }
            return null;
        }).when(manager).stop(any(SoundInstance.class));

        if (borrowedClientFixture != null) {
            if (!borrowedClientFixture.isStarted()) {
                borrowedClientFixture.start();
            }
            borrowedClientFixture.withSoundManager(manager);
            this.client = borrowedClientFixture.client();
            this.soundManager = manager;
            return;
        }

        Minecraft mc = mock(Minecraft.class);
        lenient().when(mc.getSoundManager()).thenReturn(manager);

        MockedStatic<Minecraft> mcStatic = mockStatic(
                Minecraft.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        this.client = mc;
        this.soundManager = manager;
        this.minecraftStatic = mcStatic;
        try {
            mcStatic.when(Minecraft::getInstance).thenReturn(mc);
        } catch (Throwable failure) {
            close();
            throw failure;
        }
    }

    public @NotNull Minecraft client() {
        if (client == null) {
            throw new IllegalStateException("SoundManagerFixture is not started");
        }
        return client;
    }

    public @NotNull SoundManager soundManager() {
        if (soundManager == null) {
            throw new IllegalStateException("SoundManagerFixture is not started");
        }
        return soundManager;
    }

    public void clearRecorded() {
        playedSounds.clear();
        stoppedSounds.clear();
    }

    public @NotNull SoundManagerFixture setAvailable(@NotNull Identifier... ids) {
        this.available = List.of(ids);
        return this;
    }

    public @NotNull SoundManagerFixture setAvailable(@NotNull List<Identifier> ids) {
        this.available = new ArrayList<>(ids);
        return this;
    }

    public @NotNull SoundManagerFixture setSoundEvent(@NotNull Identifier id, @Nullable WeighedSoundEvents events) {
        if (events == null) {
            eventsById.remove(id);
        } else {
            eventsById.put(id, events);
        }
        return this;
    }

    public @NotNull WeighedSoundEvents withSubtitle(@NotNull Identifier id, @NotNull Component subtitle) {
        WeighedSoundEvents weighed = mock(WeighedSoundEvents.class);
        lenient().when(weighed.getSubtitle()).thenReturn(subtitle);
        eventsById.put(id, weighed);
        return weighed;
    }

    public void detachSoundManager() {
        lenient().when(client().getSoundManager()).thenReturn(null);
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
        MockedStatic<Minecraft> activeMock = minecraftStatic;
        minecraftStatic = null;
        client = null;
        soundManager = null;
        available = List.of();
        eventsById.clear();
        clearRecorded();
        FixtureCleanup.closeSafely(activeMock);
    }
}
