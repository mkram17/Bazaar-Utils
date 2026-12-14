package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastHolder;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundHolder;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.util.StringUtil;
import org.jetbrains.annotations.NotNull;

import java.time.Duration;
import java.util.List;

/**
 * Immutable, self-describing delivery payload for a single {@link NotificationBusType}.
 *
 * <p>Every nested record forms a 1-to-1 bijection with a canonical {@link Key} and enforces
 * its own value invariants in its compact constructor.
 */
public sealed interface BusPayload extends Describable {

    /** Canonical type-safe key identifying this payload's target bus and runtime class. */
    @NotNull Key<? extends BusPayload> key();

    /** Target bus type derived from {@link #key()}. */
    default @NotNull NotificationBusType busType() {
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
        public static final @NotNull Key<Toast> TOAST = new Key<>(NotificationBusType.TOAST, Toast.class);
        public static final @NotNull Key<Chat> CHAT = new Key<>(NotificationBusType.CHAT, Chat.class);
        public static final @NotNull Key<Sound> SOUND = new Key<>(NotificationBusType.SOUND, Sound.class);
        public static final @NotNull Key<Os> OS = new Key<>(NotificationBusType.OS, Os.class);
        public static final @NotNull Key<Command> COMMAND = new Key<>(NotificationBusType.COMMAND, Command.class);

        private static final @NotNull List<Key<?>> ALL = List.of(TOAST, CHAT, SOUND, OS, COMMAND);

        private final @NotNull NotificationBusType busType;
        private final @NotNull Class<P> payloadType;

        private Key(@NotNull NotificationBusType busType, @NotNull Class<P> payloadType) {
            this.busType = busType;
            this.payloadType = payloadType;
        }

        public @NotNull NotificationBusType busType() {
            return busType;
        }

        public @NotNull Class<P> payloadType() {
            return payloadType;
        }

        public static @NotNull List<Key<?>> all() {
            return ALL;
        }

        public static @NotNull Key<?> forBusType(@NotNull NotificationBusType busType) {
            return switch (busType) {
                case TOAST -> TOAST;
                case CHAT -> CHAT;
                case SOUND -> SOUND;
                case OS -> OS;
                case COMMAND -> COMMAND;
            };
        }

        @Override
        public @NotNull String toString() {
            return "BusPayload.Key[" + busType.id() + " -> " + payloadType.getSimpleName() + "]";
        }
    }

    record Toast(@NotNull ToastHolder toast) implements BusPayload {
        public static final @NotNull Duration DEFAULT_DURATION = ToastHolder.DEFAULT_DURATION;

        @Override
        public @NotNull Key<Toast> key() {
            return Key.TOAST;
        }

        @Override
        public boolean isDeliverable() {
            return toast.isDeliverable();
        }

        @Override
        public @NotNull String describe() {
            return toast.describe();
        }
    }

    record Chat(@NotNull Component message) implements BusPayload {
        @Override
        public @NotNull Key<Chat> key() {
            return Key.CHAT;
        }

        @Override
        public boolean isDeliverable() {
            return !message.getString().isBlank();
        }

        @Override
        public @NotNull String describe() {
            return "chat(\"" + message.getString() + "\")";
        }
    }

    record Sound(@NotNull SoundHolder sound) implements BusPayload {
        @Override
        public @NotNull Key<Sound> key() {
            return Key.SOUND;
        }

        @Override
        public boolean isDeliverable() {
            return sound.resolveSound().isPresent() && sound.getSoundVolume() > 0f;
        }

        @Override
        public @NotNull String describe() {
            return sound.resolveSound()
                    .map(soundId -> "sound(" + soundId + ")")
                    .orElse("sound(silent)");
        }
    }

    record Os(
            @NotNull String title,
            @NotNull String body,
            @NotNull Urgency urgency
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
        public @NotNull Key<Os> key() {
            return Key.OS;
        }

        @Override
        public boolean isDeliverable() {
            return !title.isEmpty() || !body.isEmpty();
        }

        @Override
        public @NotNull String describe() {
            return "os(" + urgency.name().toLowerCase() + ", \"" + title + "\")";
        }
    }

    /**
     * Normalized Minecraft command payload stored without surrounding whitespace, leading slashes,
     * legacy {@code §} formatting codes, or illegal chat characters.
     */
    record Command(@NotNull String command) implements BusPayload {
        public Command {
            command = normalize(command);
        }

        public @NotNull String normalizedCommand() {
            return command;
        }

        @Override
        public @NotNull Key<Command> key() {
            return Key.COMMAND;
        }

        @Override
        public boolean isDeliverable() {
            return !command.isEmpty();
        }

        @Override
        public @NotNull String describe() {
            return "command(/" + command + ")";
        }

        private static @NotNull String normalize(@NotNull String raw) {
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
