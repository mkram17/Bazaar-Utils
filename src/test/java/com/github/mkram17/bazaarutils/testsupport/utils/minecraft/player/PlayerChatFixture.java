package com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player;

import com.github.mkram17.bazaarutils.utils.debug.DiagnosticKey;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;

/**
 * Single-responsibility recording fixture isolating static {@link PlayerChat} calls so tests
 * never touch {@code Minecraft.getInstance()} chat delivery or leak throttle state across cases.
 */
public final class PlayerChatFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private final List<InfoCall> infoMessages = new CopyOnWriteArrayList<>();
    private final List<WarnCall> warnMessages = new CopyOnWriteArrayList<>();
    private final List<ThrottledWarnCall> throttledWarnings = new CopyOnWriteArrayList<>();
    private final List<CommandCall> commands = new CopyOnWriteArrayList<>();
    private final List<ThrottledCommandCall> throttledCommands = new CopyOnWriteArrayList<>();
    private final List<String> resetThrottleKeys = new CopyOnWriteArrayList<>();
    private final List<ErrorCall> errors = new CopyOnWriteArrayList<>();

    private @Nullable MockedStatic<PlayerChat> chatMock;

    public PlayerChatFixture() {
        this(true);
    }

    private PlayerChatFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull PlayerChatFixture extension() {
        return new PlayerChatFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (chatMock != null) return;
        clear();
        MockedStatic<PlayerChat> mock = Mockito.mockStatic(
                PlayerChat.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        wireRecordingAnswers(mock);
        this.chatMock = mock;
    }

    public @NotNull List<InfoCall> infoMessages() {
        return List.copyOf(infoMessages);
    }

    public @NotNull List<WarnCall> warnMessages() {
        return List.copyOf(warnMessages);
    }

    public @NotNull List<ThrottledWarnCall> throttledWarnings() {
        return List.copyOf(throttledWarnings);
    }

    public @NotNull List<CommandCall> commands() {
        return List.copyOf(commands);
    }

    public @NotNull List<ThrottledCommandCall> throttledCommands() {
        return List.copyOf(throttledCommands);
    }

    public @NotNull List<String> resetThrottleKeys() {
        return List.copyOf(resetThrottleKeys);
    }

    public @NotNull List<ErrorCall> errors() {
        return List.copyOf(errors);
    }

    public @NotNull List<ErrorCall> errors(@NotNull ErrorKind kind) {
        return errors.stream().filter(call -> call.kind() == kind).toList();
    }

    public void clear() {
        infoMessages.clear();
        warnMessages.clear();
        throttledWarnings.clear();
        commands.clear();
        throttledCommands.clear();
        resetThrottleKeys.clear();
        errors.clear();
    }

    public void assertNoInfo() {
        assertTrue(infoMessages.isEmpty(), () -> "Expected no PlayerChat.info calls but recorded: " + infoMessages);
    }

    public void assertNoWarnings() {
        assertTrue(
                warnMessages.isEmpty() && throttledWarnings.isEmpty(),
                () -> "Expected no PlayerChat warnings but recorded: warn=" + warnMessages + ", throttled=" + throttledWarnings);
    }

    public void assertNoErrors() {
        assertTrue(errors.isEmpty(), () -> "Expected no PlayerChat errors but recorded: " + errors);
    }

    public @NotNull ErrorCall assertError(@NotNull DiagnosticKey sourceKey) {
        return errors.stream()
                .filter(call -> call.sourceKey().sameKeyAs(sourceKey))
                .findFirst()
                .orElseGet(() -> fail("Expected PlayerChat error with sourceKey '" + sourceKey.describe() + "' but recorded: " + errors));
    }

    public @NotNull ErrorCall assertError(@NotNull ErrorKind kind, @NotNull DiagnosticKey sourceKey) {
        return errors.stream()
                .filter(call -> call.kind() == kind && call.sourceKey().sameKeyAs(sourceKey))
                .findFirst()
                .orElseGet(() -> fail(
                        "Expected PlayerChat " + kind + " error with sourceKey '" + sourceKey.describe() + "' but recorded: " + errors));
    }

    public @NotNull MockedStatic<PlayerChat> mock() {
        if (chatMock == null) {
            throw new IllegalStateException("PlayerChatFixture is not started");
        }
        return chatMock;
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
        MockedStatic<PlayerChat> activeMock = chatMock;
        chatMock = null;
        clear();
        if (activeMock != null && !activeMock.isClosed()) {
            activeMock.close();
        }
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private void wireRecordingAnswers(@NotNull MockedStatic<PlayerChat> mock) {
        mock.when(() -> PlayerChat.info(anyString())).thenAnswer(invocation -> {
            String message = invocation.getArgument(0, String.class);
            infoMessages.add(new InfoCall(message, null));
            return null;
        });
        mock.when(() -> PlayerChat.info(any(Component.class))).thenAnswer(invocation -> {
            Component component = invocation.getArgument(0, Component.class);
            infoMessages.add(new InfoCall(component.getString(), component));
            return null;
        });

        mock.when(() -> PlayerChat.warn(anyString())).thenAnswer(invocation -> {
            String message = invocation.getArgument(0, String.class);
            warnMessages.add(new WarnCall(message, null));
            return null;
        });
        mock.when(() -> PlayerChat.warn(any(Component.class))).thenAnswer(invocation -> {
            Component component = invocation.getArgument(0, Component.class);
            warnMessages.add(new WarnCall(component.getString(), component));
            return null;
        });

        mock.when(() -> PlayerChat.warnThrottled(
                any(BazaarUtilsLogger.class), anyString(), any(Duration.class), anyString()))
                .thenAnswer(invocation -> {
                    throttledWarnings.add(new ThrottledWarnCall(
                            invocation.getArgument(0, BazaarUtilsLogger.class),
                            invocation.getArgument(1, String.class),
                            invocation.getArgument(2, Duration.class),
                            invocation.getArgument(3, String.class)));
                    return null;
                });

        mock.when(() -> PlayerChat.command(any(MutableComponent.class), anyString()))
                .thenAnswer(invocation -> {
                    commands.add(new CommandCall(
                            invocation.getArgument(0, MutableComponent.class),
                            invocation.getArgument(1, String.class)));
                    return null;
                });

        mock.when(() -> PlayerChat.commandThrottled(
                anyString(), any(Duration.class), any(MutableComponent.class), anyString()))
                .thenAnswer(invocation -> {
                    throttledCommands.add(new ThrottledCommandCall(
                            invocation.getArgument(0, String.class),
                            invocation.getArgument(1, Duration.class),
                            invocation.getArgument(2, MutableComponent.class),
                            invocation.getArgument(3, String.class)));
                    return null;
                });

        mock.when(() -> PlayerChat.resetThrottle(anyString())).thenAnswer(invocation -> {
            resetThrottleKeys.add(invocation.getArgument(0, String.class));
            return null;
        });

        mock.when(() -> PlayerChat.error(
                any(BazaarUtilsLogger.class), any(), anyString(), nullable(Throwable.class)))
                .thenAnswer(invocation -> {
                    errors.add(new ErrorCall(
                            ErrorKind.ERROR,
                            invocation.getArgument(0, BazaarUtilsLogger.class),
                            invocation.getArgument(1),
                            null,
                            invocation.getArgument(2, String.class),
                            invocation.getArgument(3, Throwable.class),
                            null));
                    return null;
                });

        mock.when(() -> PlayerChat.error(
                any(BazaarUtilsLogger.class), any(), anyString(), any(ErrorReport.class)))
                .thenAnswer(invocation -> {
                    errors.add(new ErrorCall(
                            ErrorKind.ERROR,
                            invocation.getArgument(0, BazaarUtilsLogger.class),
                            invocation.getArgument(1),
                            null,
                            invocation.getArgument(2, String.class),
                            null,
                            invocation.getArgument(3, ErrorReport.class)));
                    return null;
                });

        mock.when(() -> PlayerChat.error(
                any(BazaarUtilsLogger.class), any(), anyString(),
                nullable(Throwable.class), nullable(ErrorReport.class)))
                .thenAnswer(invocation -> {
                    errors.add(new ErrorCall(
                            ErrorKind.ERROR,
                            invocation.getArgument(0, BazaarUtilsLogger.class),
                            invocation.getArgument(1),
                            null,
                            invocation.getArgument(2, String.class),
                            invocation.getArgument(3, Throwable.class),
                            invocation.getArgument(4, ErrorReport.class)));
                    return null;
                });

        mock.when(() -> PlayerChat.errorSilent(
                any(BazaarUtilsLogger.class), any(), anyString(), nullable(Throwable.class)))
                .thenAnswer(invocation -> {
                    errors.add(new ErrorCall(
                            ErrorKind.SILENT,
                            invocation.getArgument(0, BazaarUtilsLogger.class),
                            invocation.getArgument(1),
                            null,
                            invocation.getArgument(2, String.class),
                            invocation.getArgument(3, Throwable.class),
                            null));
                    return null;
                });

        mock.when(() -> PlayerChat.errorSilent(
                any(BazaarUtilsLogger.class), any(), anyString(),
                nullable(Throwable.class), nullable(ErrorReport.class)))
                .thenAnswer(invocation -> {
                    errors.add(new ErrorCall(
                            ErrorKind.SILENT,
                            invocation.getArgument(0, BazaarUtilsLogger.class),
                            invocation.getArgument(1),
                            null,
                            invocation.getArgument(2, String.class),
                            invocation.getArgument(3, Throwable.class),
                            invocation.getArgument(4, ErrorReport.class)));
                    return null;
                });

        mock.when(() -> PlayerChat.errorThrottled(
                any(BazaarUtilsLogger.class), any(), any(Duration.class),
                anyString(), nullable(Throwable.class)))
                .thenAnswer(invocation -> {
                    errors.add(new ErrorCall(
                            ErrorKind.THROTTLED,
                            invocation.getArgument(0, BazaarUtilsLogger.class),
                            invocation.getArgument(1),
                            invocation.getArgument(2, Duration.class),
                            invocation.getArgument(3, String.class),
                            invocation.getArgument(4, Throwable.class),
                            null));
                    return null;
                });

        mock.when(() -> PlayerChat.errorThrottled(
                any(BazaarUtilsLogger.class), any(), any(Duration.class),
                anyString(), nullable(Throwable.class), nullable(ErrorReport.class)))
                .thenAnswer(invocation -> {
                    errors.add(new ErrorCall(
                            ErrorKind.THROTTLED,
                            invocation.getArgument(0, BazaarUtilsLogger.class),
                            invocation.getArgument(1),
                            invocation.getArgument(2, Duration.class),
                            invocation.getArgument(3, String.class),
                            invocation.getArgument(4, Throwable.class),
                            invocation.getArgument(5, ErrorReport.class)));
                    return null;
                });
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    public enum ErrorKind {
        ERROR,
        SILENT,
        THROTTLED
    }

    public record InfoCall(@NotNull String text, @Nullable Component component) {}

    public record WarnCall(@NotNull String text, @Nullable Component component) {}

    public record ThrottledWarnCall(
            @NotNull BazaarUtilsLogger logger,
            @NotNull String key,
            @NotNull Duration interval,
            @NotNull String message
    ) {}

    public record CommandCall(@NotNull MutableComponent message, @NotNull String command) {}

    public record ThrottledCommandCall(
            @NotNull String key,
            @NotNull Duration interval,
            @NotNull MutableComponent message,
            @NotNull String command
    ) {}

    public record ErrorCall(
            @NotNull ErrorKind kind,
            @NotNull BazaarUtilsLogger logger,
            @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> sourceKey,
            @Nullable Duration interval,
            @NotNull String message,
            @Nullable Throwable cause,
            @Nullable ErrorReport report
    ) {}
}
