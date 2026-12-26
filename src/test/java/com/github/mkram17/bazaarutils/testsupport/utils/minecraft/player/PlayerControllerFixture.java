package com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player;

import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastHolder;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerController;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.AudioSource;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundHolder;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;

/**
 * Typed recording fixture isolating static {@link PlayerController} calls so unit tests
 * can assert dispatched commands, sounds, and toasts without touching {@code Minecraft.getInstance()}.
 */
public final class PlayerControllerFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private final List<String> commands = new CopyOnWriteArrayList<>();
    private final List<ToastHolder> shownToasts = new CopyOnWriteArrayList<>();
    private final List<Object> dismissedToastTokens = new CopyOnWriteArrayList<>();
    private final List<SoundEventCall> playedSoundEvents = new CopyOnWriteArrayList<>();
    private final List<SoundHolder> playedSoundHolders = new CopyOnWriteArrayList<>();
    private final List<SoundCall> playedSounds = new CopyOnWriteArrayList<>();
    private final List<SoundCall> playedPreviews = new CopyOnWriteArrayList<>();
    private final List<SoundInstance> stoppedSounds = new CopyOnWriteArrayList<>();

    private @Nullable MockedStatic<PlayerController> controllerMock;

    public PlayerControllerFixture() {
        this(true);
    }

    private PlayerControllerFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull PlayerControllerFixture extension() {
        return new PlayerControllerFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    public void start() {
        if (controllerMock != null) return;
        clear();
        MockedStatic<PlayerController> mock = Mockito.mockStatic(
                PlayerController.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        mock.when(() -> PlayerController.runCommand(anyString())).thenAnswer(invocation -> {
            commands.add(invocation.getArgument(0, String.class));
            return null;
        });
        mock.when(() -> PlayerController.showToast(any(ToastHolder.class))).thenAnswer(invocation -> {
            shownToasts.add(invocation.getArgument(0, ToastHolder.class));
            return null;
        });
        mock.when(() -> PlayerController.dismissToast(any())).thenAnswer(invocation -> {
            dismissedToastTokens.add(invocation.getArgument(0));
            return null;
        });
        mock.when(() -> PlayerController.playSound(any(SoundHolder.class))).thenAnswer(invocation -> {
            playedSoundHolders.add(invocation.getArgument(0, SoundHolder.class));
            return null;
        });
        mock.when(() -> PlayerController.playSound(any(SoundEvent.class), anyFloat())).thenAnswer(invocation -> {
            playedSoundEvents.add(new SoundEventCall(
                    invocation.getArgument(0, SoundEvent.class),
                    invocation.getArgument(1, Float.class)));
            return null;
        });
        mock.when(() -> PlayerController.playSound(any(Holder.class), anyFloat())).thenAnswer(invocation -> {
            Holder<SoundEvent> holder = invocation.getArgument(0, Holder.class);
            playedSoundEvents.add(new SoundEventCall(
                    holder.value(),
                    invocation.getArgument(1, Float.class)));
            return null;
        });
        mock.when(() -> PlayerController.playSound(
                any(SoundEvent.class), anyFloat(), anyFloat(), any(AudioSource.class)))
                .thenAnswer(invocation -> {
                    SoundEvent event = invocation.getArgument(0, SoundEvent.class);
                    playedSounds.add(new SoundCall(
                            event.location(),
                            invocation.getArgument(1, Float.class),
                            invocation.getArgument(2, Float.class),
                            invocation.getArgument(3, AudioSource.class)));
                    return null;
                });
        mock.when(() -> PlayerController.playSound(
                any(Holder.class), anyFloat(), anyFloat(), any(AudioSource.class)))
                .thenAnswer(invocation -> {
                    Holder<SoundEvent> holder = invocation.getArgument(0, Holder.class);
                    playedSounds.add(new SoundCall(
                            holder.value().location(),
                            invocation.getArgument(1, Float.class),
                            invocation.getArgument(2, Float.class),
                            invocation.getArgument(3, AudioSource.class)));
                    return null;
                });
        mock.when(() -> PlayerController.playSound(
                any(Identifier.class), anyFloat(), anyFloat(), any(AudioSource.class)))
                .thenAnswer(invocation -> {
                    playedSounds.add(new SoundCall(
                            invocation.getArgument(0, Identifier.class),
                            invocation.getArgument(1, Float.class),
                            invocation.getArgument(2, Float.class),
                            invocation.getArgument(3, AudioSource.class)));
                    return null;
                });
        mock.when(() -> PlayerController.playSoundPreview(
                any(Identifier.class), anyFloat(), anyFloat(), any(AudioSource.class)))
                .thenAnswer(invocation -> {
                    playedPreviews.add(new SoundCall(
                            invocation.getArgument(0, Identifier.class),
                            invocation.getArgument(1, Float.class),
                            invocation.getArgument(2, Float.class),
                            invocation.getArgument(3, AudioSource.class)));
                    return null;
                });
        mock.when(() -> PlayerController.stopSound(nullable(SoundInstance.class))).thenAnswer(invocation -> {
            SoundInstance instance = invocation.getArgument(0, SoundInstance.class);
            if (instance != null) {
                stoppedSounds.add(instance);
            }
            return null;
        });
        this.controllerMock = mock;
    }

    public @NotNull List<String> commands() {
        return List.copyOf(commands);
    }

    public @NotNull List<ToastHolder> shownToasts() {
        return List.copyOf(shownToasts);
    }

    public @NotNull List<Object> dismissedToastTokens() {
        return List.copyOf(dismissedToastTokens);
    }

    public @NotNull List<SoundEventCall> playedSoundEvents() {
        return List.copyOf(playedSoundEvents);
    }

    public @NotNull List<SoundHolder> playedSoundHolders() {
        return List.copyOf(playedSoundHolders);
    }

    public @NotNull List<SoundCall> playedSounds() {
        return List.copyOf(playedSounds);
    }

    public @NotNull List<SoundCall> playedPreviews() {
        return List.copyOf(playedPreviews);
    }

    public @NotNull List<SoundInstance> stoppedSounds() {
        return List.copyOf(stoppedSounds);
    }

    public void clear() {
        commands.clear();
        shownToasts.clear();
        dismissedToastTokens.clear();
        playedSoundEvents.clear();
        playedSoundHolders.clear();
        playedSounds.clear();
        playedPreviews.clear();
        stoppedSounds.clear();
    }

    public void assertNoCommands() {
        assertTrue(commands.isEmpty(), () -> "Expected no PlayerController.runCommand calls but recorded: " + commands);
    }

    public void assertNoToasts() {
        assertTrue(shownToasts.isEmpty(), () -> "Expected no PlayerController.showToast calls but recorded: " + shownToasts);
    }

    public void assertNoSounds() {
        assertTrue(
                playedSoundEvents.isEmpty() && playedSoundHolders.isEmpty() && playedSounds.isEmpty(),
                () -> "Expected no PlayerController.playSound calls but recorded: holders="
                        + playedSoundHolders + ", sounds=" + playedSounds + ", events=" + playedSoundEvents);
    }

    public @NotNull MockedStatic<PlayerController> mock() {
        if (controllerMock == null) {
            throw new IllegalStateException("PlayerControllerFixture is not started");
        }
        return controllerMock;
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
        MockedStatic<PlayerController> activeMock = controllerMock;
        controllerMock = null;
        clear();
        if (activeMock != null && !activeMock.isClosed()) {
            activeMock.close();
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    public record SoundEventCall(@NotNull SoundEvent sound, float volume) {}

    public record SoundCall(@NotNull Identifier soundId, float volume, float pitch, @NotNull AudioSource source) {}
}
