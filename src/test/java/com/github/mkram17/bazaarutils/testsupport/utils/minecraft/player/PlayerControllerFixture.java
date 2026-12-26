package com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player;

import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerController;
import net.minecraft.core.Holder;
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

/**
 * Typed recording fixture isolating static {@link PlayerController} calls so unit tests
 * can assert dispatched commands and sounds without touching {@code Minecraft.getInstance()}.
 */
public final class PlayerControllerFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private final List<String> commands = new CopyOnWriteArrayList<>();
    private final List<SoundEventCall> playedSoundEvents = new CopyOnWriteArrayList<>();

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
        this.controllerMock = mock;
    }

    public @NotNull List<String> commands() {
        return List.copyOf(commands);
    }

    public @NotNull List<SoundEventCall> playedSoundEvents() {
        return List.copyOf(playedSoundEvents);
    }

    public void clear() {
        commands.clear();
        playedSoundEvents.clear();
    }

    public void assertNoCommands() {
        assertTrue(commands.isEmpty(), () -> "Expected no PlayerController.runCommand calls but recorded: " + commands);
    }

    public void assertNoSounds() {
        assertTrue(
                playedSoundEvents.isEmpty(),
                () -> "Expected no PlayerController.playSound calls but recorded: " + playedSoundEvents);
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
}
