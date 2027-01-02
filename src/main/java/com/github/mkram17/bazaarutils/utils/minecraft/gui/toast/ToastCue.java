package com.github.mkram17.bazaarutils.utils.minecraft.gui.toast;

import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemRef;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.Optional;
import java.util.function.BinaryOperator;
import java.util.function.LongFunction;

/**
 * Immutable value implementation of {@link ToastHolder} — exact counterpart to
 * {@link com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundCue}.
 */
@NullMarked
public record ToastCue(
        Component title,
        @Nullable LongFunction<Component> liveTitle,
        @Nullable Component body,
        @Nullable LongFunction<Component> liveBody,
        ToastIcon icon,
        ToastIcon badgeIcon,
        ToastProgress progress,
        ToastTheme theme,
        Duration duration,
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
    public Component getTitle() {
        return title;
    }

    @Override
    public Component getTitle(long elapsedMs) {
        if (liveTitle != null) {
            Component live = liveTitle.apply(elapsedMs);
            if (live != null) {
                return live;
            }
        }

        return title;
    }

    @Override
    public Optional<Component> getBody() {
        return Optional.ofNullable(body);
    }

    @Override
    public Optional<Component> getBody(long elapsedMs) {
        if (liveBody != null) {
            Component live = liveBody.apply(elapsedMs);
            if (live != null) {
                return Optional.of(live);
            }
        }

        return Optional.ofNullable(body);
    }

    @Override
    public ToastIcon getIcon() {
        return icon;
    }

    @Override
    public ToastIcon getBadgeIcon() {
        return badgeIcon;
    }

    @Override
    public ToastProgress getProgress() {
        return progress;
    }

    @Override
    public ToastTheme getTheme() {
        return theme;
    }

    @Override
    public Duration getDuration() {
        return duration;
    }

    @Override
    public boolean playVanillaSound() {
        return playVanillaSound;
    }

    @Override
    public ToastHolder withVanillaSound(boolean playVanillaSound) {
        if (this.playVanillaSound == playVanillaSound) {
            return this;
        }

        return new ToastCue(title, liveTitle, body, liveBody, icon, badgeIcon, progress, theme, duration, playVanillaSound, token, resetTimerOnUpdate, merger);
    }

    @Override
    public Optional<Object> getToken() {
        return Optional.ofNullable(token);
    }

    @Override
    public boolean resetTimerOnUpdate() {
        return resetTimerOnUpdate;
    }

    @Override
    public Optional<ToastHolder> merge(ToastHolder incoming) {
        if (merger != null && incoming instanceof ToastCue other) {
            return Optional.ofNullable(merger.apply(this, other));
        }

        return Optional.empty();
    }

    public static ToastCue of(Component title, @Nullable Component body) {
        return builder(title).body(body).build();
    }

    public static Builder builder(Component title) {
        return new Builder(title);
    }

    public static final class Builder {
        private final Component title;
        private @Nullable LongFunction<Component> liveTitle;
        private @Nullable Component body;
        private @Nullable LongFunction<Component> liveBody;
        private ToastIcon icon = ToastIcon.none();
        private ToastIcon badgeIcon = ToastIcon.none();
        private ToastProgress progress = ToastProgress.none();
        private ToastTheme theme = ToastTheme.DEFAULT;
        private Duration duration = DEFAULT_DURATION;
        private boolean playVanillaSound = true;
        private @Nullable Object token;
        private boolean resetTimerOnUpdate = true;
        private @Nullable BinaryOperator<ToastCue> merger;

        private Builder(Component title) {
            this.title = title;
        }

        public Builder liveTitle(@Nullable LongFunction<Component> liveTitle) {
            this.liveTitle = liveTitle;
            return this;
        }

        public Builder body(@Nullable Component body) {
            this.body = body;
            return this;
        }

        public Builder liveBody(@Nullable LongFunction<Component> liveBody) {
            this.liveBody = liveBody;
            return this;
        }

        public Builder icon(ToastIcon icon) {
            this.icon = icon;
            return this;
        }

        public Builder icon(@Nullable ItemRef ref) {
            this.icon = ToastIcon.of(ref);
            return this;
        }

        public Builder icon(@Nullable ItemStack stack) {
            this.icon = ToastIcon.of(stack);
            return this;
        }

        public Builder badgeIcon(ToastIcon badgeIcon) {
            this.badgeIcon = badgeIcon;
            return this;
        }

        public Builder badgeIcon(@Nullable ItemRef ref) {
            this.badgeIcon = ToastIcon.of(ref);
            return this;
        }

        public Builder badgeIcon(@Nullable ItemStack stack) {
            this.badgeIcon = ToastIcon.of(stack);
            return this;
        }

        public Builder progress(ToastProgress progress) {
            this.progress = progress;
            return this;
        }

        public Builder theme(ToastTheme theme) {
            this.theme = theme;
            return this;
        }

        public Builder duration(Duration duration) {
            this.duration = duration;
            return this;
        }

        public Builder playVanillaSound(boolean playVanillaSound) {
            this.playVanillaSound = playVanillaSound;
            return this;
        }

        public Builder silent() {
            this.playVanillaSound = false;
            return this;
        }

        public Builder token(@Nullable Object token) {
            this.token = token;
            return this;
        }

        public Builder resetTimerOnUpdate(boolean resetTimerOnUpdate) {
            this.resetTimerOnUpdate = resetTimerOnUpdate;
            return this;
        }

        public Builder coalesce(Object token, BinaryOperator<ToastCue> merger) {
            this.token = token;
            this.merger = merger;

            return this;
        }

        public ToastCue build() {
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
