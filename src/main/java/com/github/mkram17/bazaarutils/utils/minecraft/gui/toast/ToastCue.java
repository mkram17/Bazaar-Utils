package com.github.mkram17.bazaarutils.utils.minecraft.gui.toast;

import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemRef;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Optional;
import java.util.function.BinaryOperator;
import java.util.function.LongFunction;

/**
 * Immutable value implementation of {@link ToastHolder} — exact counterpart to
 * {@link com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundCue}.
 */
public record ToastCue(
        @NotNull Component title,
        @Nullable LongFunction<Component> liveTitle,
        @Nullable Component body,
        @Nullable LongFunction<Component> liveBody,
        @NotNull ToastIcon icon,
        @NotNull ToastIcon badgeIcon,
        @NotNull ToastProgress progress,
        @NotNull ToastTheme theme,
        @NotNull Duration duration,
        boolean playVanillaSound,
        @Nullable Object token,
        boolean resetTimerOnUpdate,
        @Nullable BinaryOperator<ToastCue> merger
) implements ToastHolder {

    public ToastCue {
        if (duration.isZero() || duration.isNegative()) {
            throw new IllegalArgumentException("duration must be positive");
        }
    }

    @Override
    public @NotNull Component getTitle() {
        return title;
    }

    @Override
    public @NotNull Component getTitle(long elapsedMs) {
        if (liveTitle != null) {
            Component live = liveTitle.apply(elapsedMs);
            if (live != null) {
                return live;
            }
        }
        return title;
    }

    @Override
    public @NotNull Optional<Component> getBody() {
        return Optional.ofNullable(body);
    }

    @Override
    public @NotNull Optional<Component> getBody(long elapsedMs) {
        if (liveBody != null) {
            Component live = liveBody.apply(elapsedMs);
            if (live != null) {
                return Optional.of(live);
            }
        }
        return Optional.ofNullable(body);
    }

    @Override
    public @NotNull ToastIcon getIcon() {
        return icon;
    }

    @Override
    public @NotNull ToastIcon getBadgeIcon() {
        return badgeIcon;
    }

    @Override
    public @NotNull ToastProgress getProgress() {
        return progress;
    }

    @Override
    public @NotNull ToastTheme getTheme() {
        return theme;
    }

    @Override
    public @NotNull Duration getDuration() {
        return duration;
    }

    @Override
    public boolean playVanillaSound() {
        return playVanillaSound;
    }

    @Override
    public @NotNull ToastHolder withVanillaSound(boolean playVanillaSound) {
        if (this.playVanillaSound == playVanillaSound) {
            return this;
        }
        return new ToastCue(title, liveTitle, body, liveBody, icon, badgeIcon, progress, theme, duration, playVanillaSound, token, resetTimerOnUpdate, merger);
    }

    @Override
    public @NotNull Optional<Object> getToken() {
        return Optional.ofNullable(token);
    }

    @Override
    public boolean resetTimerOnUpdate() {
        return resetTimerOnUpdate;
    }

    @Override
    public @NotNull Optional<ToastHolder> merge(@NotNull ToastHolder incoming) {
        if (merger != null && incoming instanceof ToastCue other) {
            return Optional.ofNullable(merger.apply(this, other));
        }
        return Optional.empty();
    }

    public static @NotNull ToastCue of(@NotNull Component title, @Nullable Component body) {
        return builder(title).body(body).build();
    }

    public static @NotNull Builder builder(@NotNull Component title) {
        return new Builder(title);
    }

    public static final class Builder {
        private final @NotNull Component title;
        private @Nullable LongFunction<Component> liveTitle;
        private @Nullable Component body;
        private @Nullable LongFunction<Component> liveBody;
        private @NotNull ToastIcon icon = ToastIcon.none();
        private @NotNull ToastIcon badgeIcon = ToastIcon.none();
        private @NotNull ToastProgress progress = ToastProgress.none();
        private @NotNull ToastTheme theme = ToastTheme.DEFAULT;
        private @NotNull Duration duration = DEFAULT_DURATION;
        private boolean playVanillaSound = true;
        private @Nullable Object token;
        private boolean resetTimerOnUpdate = true;
        private @Nullable BinaryOperator<ToastCue> merger;

        private Builder(@NotNull Component title) {
            this.title = title;
        }

        public @NotNull Builder liveTitle(@Nullable LongFunction<Component> liveTitle) {
            this.liveTitle = liveTitle;
            return this;
        }

        public @NotNull Builder body(@Nullable Component body) {
            this.body = body;
            return this;
        }

        public @NotNull Builder liveBody(@Nullable LongFunction<Component> liveBody) {
            this.liveBody = liveBody;
            return this;
        }

        public @NotNull Builder icon(@NotNull ToastIcon icon) {
            this.icon = icon;
            return this;
        }

        public @NotNull Builder icon(@Nullable ItemRef ref) {
            this.icon = ToastIcon.of(ref);
            return this;
        }

        public @NotNull Builder icon(@Nullable ItemStack stack) {
            this.icon = ToastIcon.of(stack);
            return this;
        }

        public @NotNull Builder badgeIcon(@NotNull ToastIcon badgeIcon) {
            this.badgeIcon = badgeIcon;
            return this;
        }

        public @NotNull Builder badgeIcon(@Nullable ItemRef ref) {
            this.badgeIcon = ToastIcon.of(ref);
            return this;
        }

        public @NotNull Builder badgeIcon(@Nullable ItemStack stack) {
            this.badgeIcon = ToastIcon.of(stack);
            return this;
        }

        public @NotNull Builder progress(@NotNull ToastProgress progress) {
            this.progress = progress;
            return this;
        }

        public @NotNull Builder theme(@NotNull ToastTheme theme) {
            this.theme = theme;
            return this;
        }

        public @NotNull Builder duration(@NotNull Duration duration) {
            this.duration = duration;
            return this;
        }

        public @NotNull Builder playVanillaSound(boolean playVanillaSound) {
            this.playVanillaSound = playVanillaSound;
            return this;
        }

        public @NotNull Builder silent() {
            this.playVanillaSound = false;
            return this;
        }

        public @NotNull Builder token(@Nullable Object token) {
            this.token = token;
            return this;
        }

        public @NotNull Builder resetTimerOnUpdate(boolean resetTimerOnUpdate) {
            this.resetTimerOnUpdate = resetTimerOnUpdate;
            return this;
        }

        public @NotNull Builder coalesce(@NotNull Object token, @NotNull BinaryOperator<ToastCue> merger) {
            this.token = token;
            this.merger = merger;
            return this;
        }

        public @NotNull ToastCue build() {
            return new ToastCue(
                    title,
                    liveTitle,
                    body,
                    liveBody,
                    icon,
                    badgeIcon,
                    progress,
                    theme,
                    duration,
                    playVanillaSound,
                    token,
                    resetTimerOnUpdate,
                    merger
            );
        }
    }
}
