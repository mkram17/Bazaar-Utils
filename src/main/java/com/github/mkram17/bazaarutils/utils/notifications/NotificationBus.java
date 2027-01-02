package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.core.BazaarUtilsWorkerExecutor;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerController;

import org.jspecify.annotations.NullMarked;
import org.lwjgl.util.tinyfd.TinyFileDialogs;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.time.Duration;
import java.util.concurrent.Executor;

/**
 * Single-purpose delivery sink for one {@link NotificationBusType}. Implementations annotated
 * with {@link Channel @NotificationBus.Channel} are discovered at compile time and injected into
 * {@link com.github.mkram17.bazaarutils.features.notification.NotificationEngine}.
 */
@NullMarked
public interface NotificationBus<P extends BusPayload> {
    BusPayload.Key<P> payloadKey();

    default NotificationBusType type() {
        return payloadKey().busType();
    }

    default NotificationCondition<P> condition() {
        return NotificationCondition.always();
    }

    void deliver(NotificationSubject subject, P payload);

    @Channel
    final class ToastBus implements NotificationBus<BusPayload.Toast> {
        private static final NotificationCondition<BusPayload.Toast> CONDITION = NotificationCondition.guiReady();

        @Override
        public BusPayload.Key<BusPayload.Toast> payloadKey() {
            return BusPayload.Key.TOAST;
        }

        @Override
        public NotificationCondition<BusPayload.Toast> condition() {
            return CONDITION;
        }

        @Override
        public void deliver(NotificationSubject subject, BusPayload.Toast payload) {
            PlayerController.showToast(payload.toast());
        }
    }

    @Channel
    final class ChatBus implements NotificationBus<BusPayload.Chat> {
        @Override
        public BusPayload.Key<BusPayload.Chat> payloadKey() {
            return BusPayload.Key.CHAT;
        }

        @Override
        public void deliver(NotificationSubject subject, BusPayload.Chat payload) {
            PlayerChat.info(payload.message());
        }
    }

    @Channel
    final class SoundBus implements NotificationBus<BusPayload.Sound> {
        @Override
        public BusPayload.Key<BusPayload.Sound> payloadKey() {
            return BusPayload.Key.SOUND;
        }

        @Override
        public NotificationCondition<BusPayload.Sound> condition() {
            return NotificationCondition.SOUND_PLAYABLE;
        }

        @Override
        public void deliver(NotificationSubject subject, BusPayload.Sound payload) {
            PlayerController.playSound(payload.sound());
        }
    }

    @Channel
    final class OsBus implements NotificationBus<BusPayload.Os> {
        private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OsBus.class);
        private static final Duration FAILURE_LOG_THROTTLE = Duration.ofMinutes(1);

        private final Executor executor = BazaarUtilsWorkerExecutor.newSequentialIo();

        @Override
        public BusPayload.Key<BusPayload.Os> payloadKey() {
            return BusPayload.Key.OS;
        }

        @Override
        public void deliver(NotificationSubject subject, BusPayload.Os payload) {
            executor.execute(() -> dispatchNative(payload));
        }

        private static void dispatchNative(BusPayload.Os payload) {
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
        private static String sanitize(String raw, boolean singleLine) {
            String cleaned = raw.replace("\"", "").replace("`", "");
            if (singleLine) {
                cleaned = cleaned.replace('\r', ' ').replace('\n', ' ');
            }

            return cleaned;
        }
    }

    @Channel
    final class AutoCommandBus implements NotificationBus<BusPayload.Command> {
        private static final NotificationCondition<BusPayload.Command> CONDITION =
                NotificationCondition.COMMAND_NON_EMPTY
                        .and(NotificationCondition.playerPresent())
                        .and(NotificationCondition.onSkyBlock())
                        .and(NotificationCondition.currentProfileOnly());

        @Override
        public BusPayload.Key<BusPayload.Command> payloadKey() {
            return BusPayload.Key.COMMAND;
        }

        @Override
        public NotificationCondition<BusPayload.Command> condition() {
            return CONDITION;
        }

        @Override
        public void deliver(NotificationSubject subject, BusPayload.Command payload) {
            PlayerController.runCommand(payload.normalizedCommand());
        }
    }

    /** Registers a {@link NotificationBus} delivery channel with {@link com.github.mkram17.bazaarutils.features.notification.NotificationEngine}. */
    @BazaarUtilsBinding(contract = NotificationBus.class)
    @Target({ElementType.TYPE, ElementType.FIELD, ElementType.METHOD})
    @Retention(RetentionPolicy.CLASS)
    @interface Channel {
        int priority() default 0;
    }
}
