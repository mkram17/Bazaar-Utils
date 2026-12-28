package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerController;
import org.jetbrains.annotations.NotNull;
import org.lwjgl.util.tinyfd.TinyFileDialogs;

import java.time.Duration;
import java.util.List;

/**
 * Single-purpose delivery sink for one {@link NotificationBusType}, together with the five built-in
 * Minecraft / desktop buses returned by {@link #builtIn()}.
 */
public interface NotificationBus<P extends BusPayload> {
    @NotNull BusPayload.Key<P> payloadKey();

    default @NotNull NotificationBusType type() {
        return payloadKey().busType();
    }

    default @NotNull NotificationCondition<P> condition() {
        return NotificationCondition.always();
    }

    void deliver(@NotNull NotificationSubject subject, @NotNull P payload);

    /** Returns the canonical built-in buses registered by {@link NotificationEngine}. */
    static @NotNull List<NotificationBus<?>> builtIn() {
        return List.of(
                new ToastBus(),
                new ChatBus(),
                new SoundBus(),
                new OsBus(),
                new AutoCommandBus()
        );
    }

    final class ToastBus implements NotificationBus<BusPayload.Toast> {
        private static final NotificationCondition<BusPayload.Toast> CONDITION = NotificationCondition.guiReady();

        @Override
        public @NotNull BusPayload.Key<BusPayload.Toast> payloadKey() {
            return BusPayload.Key.TOAST;
        }

        @Override
        public @NotNull NotificationCondition<BusPayload.Toast> condition() {
            return CONDITION;
        }

        @Override
        public void deliver(@NotNull NotificationSubject subject, @NotNull BusPayload.Toast payload) {
            PlayerController.showToast(payload.toast());
        }
    }

    final class ChatBus implements NotificationBus<BusPayload.Chat> {
        @Override
        public @NotNull BusPayload.Key<BusPayload.Chat> payloadKey() {
            return BusPayload.Key.CHAT;
        }

        @Override
        public void deliver(@NotNull NotificationSubject subject, @NotNull BusPayload.Chat payload) {
            PlayerChat.info(payload.message());
        }
    }

    final class SoundBus implements NotificationBus<BusPayload.Sound> {
        @Override
        public @NotNull BusPayload.Key<BusPayload.Sound> payloadKey() {
            return BusPayload.Key.SOUND;
        }

        @Override
        public @NotNull NotificationCondition<BusPayload.Sound> condition() {
            return NotificationCondition.SOUND_PLAYABLE;
        }

        @Override
        public void deliver(@NotNull NotificationSubject subject, @NotNull BusPayload.Sound payload) {
            PlayerController.playSound(payload.sound());
        }
    }

    final class OsBus implements NotificationBus<BusPayload.Os> {
        private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OsBus.class);
        private static final Duration FAILURE_LOG_THROTTLE = Duration.ofMinutes(1);

        @Override
        public @NotNull BusPayload.Key<BusPayload.Os> payloadKey() {
            return BusPayload.Key.OS;
        }

        @Override
        public void deliver(@NotNull NotificationSubject subject, @NotNull BusPayload.Os payload) {
            BazaarUtils.BUExecutorService.execute(() -> dispatchNative(payload));
        }

        private static void dispatchNative(@NotNull BusPayload.Os payload) {
            try {
                String title = sanitize(payload.title(), true);
                String body = sanitize(payload.body(), false);
                String iconType = switch (payload.urgency()) {
                    case LOW, NORMAL -> "info";
                    case CRITICAL -> "warning";
                };
                TinyFileDialogs.tinyfd_notifyPopup(title, body, iconType);
            } catch (Throwable throwable) {
                LOG.warnThrottled("os-notification-failed", FAILURE_LOG_THROTTLE,
                        "Failed to send OS notification via LWJGL TinyFileDialogs: {}", throwable.getMessage());
            }
        }

        /** {@code tinyfd_notifyPopup} forbids double quotes and backticks on several native backends. */
        private static @NotNull String sanitize(@NotNull String raw, boolean singleLine) {
            String cleaned = raw.replace("\"", "").replace("`", "");
            if (singleLine) {
                cleaned = cleaned.replace('\r', ' ').replace('\n', ' ');
            }
            return cleaned;
        }
    }

    final class AutoCommandBus implements NotificationBus<BusPayload.Command> {
        private static final NotificationCondition<BusPayload.Command> CONDITION =
                NotificationCondition.COMMAND_NON_EMPTY
                        .and(NotificationCondition.playerPresent())
                        .and(NotificationCondition.onSkyBlock())
                        .and(NotificationCondition.currentProfileOnly());

        @Override
        public @NotNull BusPayload.Key<BusPayload.Command> payloadKey() {
            return BusPayload.Key.COMMAND;
        }

        @Override
        public @NotNull NotificationCondition<BusPayload.Command> condition() {
            return CONDITION;
        }

        @Override
        public void deliver(@NotNull NotificationSubject subject, @NotNull BusPayload.Command payload) {
            PlayerController.runCommand(payload.normalizedCommand());
        }
    }
}
