package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastHolder;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundHolder;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.util.StringUtil;
import org.jspecify.annotations.NullMarked;

import java.time.Duration;
import java.util.List;

/**
 * Immutable, self-describing delivery payload for a single {@link NotificationBusType}.
 *
 * <p>Every nested record forms a 1-to-1 bijection with a canonical {@link Key} and enforces
 * its own value invariants in its compact constructor.
 */
@NullMarked
public sealed interface BusPayload extends Describable {

    /** Canonical type-safe key identifying this payload's target bus and runtime class. */
    Key<? extends BusPayload> key();

    /** Target bus type derived from {@link #key()}. */
    default NotificationBusType busType() {
        return key().busType();
    }

    /**
     * Whether this payload carries actionable content worth delivering on its target bus
     * (for example, non-blank text, positive sound volume, or a non-empty command).
     */
    boolean isDeliverable();

    /**
     * Closed, type-safe token binding each {@link NotificationBusType} to its exact {@link BusPayload} class.
     */
    final class Key<P extends BusPayload> {
        public static final Key<Toast> TOAST = new Key<>(NotificationBusType.TOAST, Toast.class);
        public static final Key<Chat> CHAT = new Key<>(NotificationBusType.CHAT, Chat.class);
        public static final Key<Sound> SOUND = new Key<>(NotificationBusType.SOUND, Sound.class);
        public static final Key<Os> OS = new Key<>(NotificationBusType.OS, Os.class);
        public static final Key<Command> COMMAND = new Key<>(NotificationBusType.COMMAND, Command.class);

        private static final List<Key<?>> ALL = List.of(TOAST, CHAT, SOUND, OS, COMMAND);

        private final NotificationBusType busType;
        private final Class<P> payloadType;

        private Key(NotificationBusType busType, Class<P> payloadType) {
            this.busType = busType;
            this.payloadType = payloadType;
        }

        public NotificationBusType busType() {
            return busType;
        }

        public Class<P> payloadType() {
            return payloadType;
        }

        public static List<Key<?>> all() {
            return ALL;
        }

        public static Key<?> forBusType(NotificationBusType busType) {
            return switch (busType) {
                case TOAST -> TOAST;
                case CHAT -> CHAT;
                case SOUND -> SOUND;
                case OS -> OS;
                case COMMAND -> COMMAND;
            };
        }

        @Override
        public String toString() {
            return "BusPayload.Key[" + busType.id() + " -> " + payloadType.getSimpleName() + "]";
        }
    }

    record Toast(ToastHolder toast) implements BusPayload {
        public static final Duration DEFAULT_DURATION = ToastHolder.DEFAULT_DURATION;

        @Override
        public Key<Toast> key() {
            return Key.TOAST;
        }

        @Override
        public boolean isDeliverable() {
            return toast.isDeliverable();
        }

        @Override
        public String describe() {
            return toast.describe();
        }
    }

    record Chat(Component message) implements BusPayload {
        @Override
        public Key<Chat> key() {
            return Key.CHAT;
        }

        @Override
        public boolean isDeliverable() {
            return !message.getString().isBlank();
        }

        @Override
        public String describe() {
            return "chat(\"" + message.getString() + "\")";
        }
    }

    record Sound(SoundHolder sound) implements BusPayload {
        @Override
        public Key<Sound> key() {
            return Key.SOUND;
        }

        @Override
        public boolean isDeliverable() {
            return sound.resolveSound().isPresent() && sound.getSoundVolume() > 0f;
        }

        @Override
        public String describe() {
            return sound.resolveSound()
                    .map(soundId -> "sound(" + soundId + ")")
                    .orElse("sound(silent)");
        }
    }

    record Os(
            String title,
            String body,
            Urgency urgency
    ) implements BusPayload {
        public Os {
            title = title.strip();
            body = body.strip();
        }

        public enum Urgency {
            LOW,
            NORMAL,
            CRITICAL
        }

        @Override
        public Key<Os> key() {
            return Key.OS;
        }

        @Override
        public boolean isDeliverable() {
            return !title.isEmpty() || !body.isEmpty();
        }

        @Override
        public String describe() {
            return "os(" + urgency.name().toLowerCase() + ", \"" + title + "\")";
        }
    }

    /**
     * Normalized Minecraft command payload stored without surrounding whitespace, leading slashes,
     * legacy {@code §} formatting codes, or illegal chat characters.
     */
    record Command(String command) implements BusPayload {
        public Command {
            command = normalize(command);
        }

        public String normalizedCommand() {
            return command;
        }

        @Override
        public Key<Command> key() {
            return Key.COMMAND;
        }

        @Override
        public boolean isDeliverable() {
            return !command.isEmpty();
        }

        @Override
        public String describe() {
            return "command(/" + command + ")";
        }

        private static String normalize(String raw) {
            String stripped = ChatFormatting.stripFormatting(raw);
            if (stripped == null) {
                return "";
            }

            String sanitized = StringUtil.filterText(stripped).strip();
            int start = 0;
            while (start < sanitized.length()
                    && (sanitized.charAt(start) == '/' || Character.isWhitespace(sanitized.charAt(start)))) {
                start++;
            }

            return sanitized.substring(start).strip();
        }
    }
}
