package com.github.mkram17.bazaarutils.testsupport.utils.minecraft.sound;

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

import static org.junit.jupiter.api.Assertions.assertTrue;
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

    public SoundManagerFixture() {
        this(true);
    }

    private SoundManagerFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull SoundManagerFixture extension() {
        return new SoundManagerFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (minecraftStatic != null) return;
        available = List.of();
        eventsById.clear();
        clearRecorded();

        Minecraft mc = mock(Minecraft.class);
        SoundManager manager = mock(SoundManager.class);

        lenient().when(mc.getSoundManager()).thenReturn(manager);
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

        MockedStatic<Minecraft> mcStatic = mockStatic(
                Minecraft.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        mcStatic.when(Minecraft::getInstance).thenReturn(mc);

        this.client = mc;
        this.soundManager = manager;
        this.minecraftStatic = mcStatic;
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

    public @NotNull List<SoundInstance> playedSounds() {
        return List.copyOf(playedSounds);
    }

    public @NotNull List<SoundInstance> stoppedSounds() {
        return List.copyOf(stoppedSounds);
    }

    public void clearRecorded() {
        playedSounds.clear();
        stoppedSounds.clear();
    }

    public void assertNoPlayedSounds() {
        assertTrue(playedSounds.isEmpty(), () -> "Expected no SoundManager.play calls but recorded: " + playedSounds);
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

    public void detachClient() {
        if (minecraftStatic == null) {
            throw new IllegalStateException("SoundManagerFixture is not started");
        }
        minecraftStatic.when(Minecraft::getInstance).thenReturn(null);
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
        if (activeMock != null && !activeMock.isClosed()) {
            activeMock.close();
        }
    }
}
