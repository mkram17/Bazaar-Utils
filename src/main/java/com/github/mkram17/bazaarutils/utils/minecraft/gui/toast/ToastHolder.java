package com.github.mkram17.bazaarutils.utils.minecraft.gui.toast;

import com.github.mkram17.bazaarutils.utils.Describable;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

import java.time.Duration;
import java.util.Optional;

/**
 * Contract for any toast-bearing feature, notification, or domain object — analogous to
 * {@link com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundHolder}.
 *
 * <p>Implementors override only the facets they customize (body, icon, progress bar, theme,
 * duration, replacement token, or typed {@link #merge(ToastHolder)} coalescing). For one-shot
 * toasts without a custom class, construct an immutable {@link ToastCue}.
 */
public interface ToastHolder extends Describable {
    @NotNull Duration DEFAULT_DURATION = Duration.ofSeconds(5);

    @NotNull Component getTitle();

    /** Per-frame title hook; defaults to {@link #getTitle()}. */
    default @NotNull Component getTitle(long elapsedMs) {
        return getTitle();
    }

    default @NotNull Optional<Component> getBody() {
        return Optional.empty();
    }

    /** Per-frame body hook (e.g. live countdown text); defaults to {@link #getBody()}. */
    default @NotNull Optional<Component> getBody(long elapsedMs) {
        return getBody();
    }

    default @NotNull ToastIcon getIcon() {
        return ToastIcon.none();
    }

    /**
     * Optional secondary corner badge rendered in the top-left at {@code 0.6x} scale
     * (matching vanilla {@link net.minecraft.client.gui.components.toasts.RecipeToast}).
     */
    default @NotNull ToastIcon getBadgeIcon() {
        return ToastIcon.none();
    }

    default @NotNull ToastProgress getProgress() {
        return ToastProgress.none();
    }

    default @NotNull ToastTheme getTheme() {
        return ToastTheme.DEFAULT;
    }

    default @NotNull Duration getDuration() {
        return DEFAULT_DURATION;
    }

    /**
     * Whether vanilla {@link net.minecraft.client.gui.components.toasts.ToastManager} should play
     * its {@code UI_TOAST_IN} / {@code UI_TOAST_OUT} sound for this toast.
     */
    default boolean playVanillaSound() {
        return true;
    }

    /** Returns a holder with {@link #playVanillaSound()} set to {@code playVanillaSound}. */
    default @NotNull ToastHolder withVanillaSound(boolean playVanillaSound) {
        if (this.playVanillaSound() == playVanillaSound) {
            return this;
        }
        ToastHolder delegate = this;
        return new ToastHolder() {
            @Override public @NotNull Component getTitle() { return delegate.getTitle(); }
            @Override public @NotNull Component getTitle(long elapsedMs) { return delegate.getTitle(elapsedMs); }
            @Override public @NotNull Optional<Component> getBody() { return delegate.getBody(); }
            @Override public @NotNull Optional<Component> getBody(long elapsedMs) { return delegate.getBody(elapsedMs); }
            @Override public @NotNull ToastIcon getIcon() { return delegate.getIcon(); }
            @Override public @NotNull ToastIcon getBadgeIcon() { return delegate.getBadgeIcon(); }
            @Override public @NotNull ToastProgress getProgress() { return delegate.getProgress(); }
            @Override public @NotNull ToastTheme getTheme() { return delegate.getTheme(); }
            @Override public @NotNull Duration getDuration() { return delegate.getDuration(); }
            @Override public boolean playVanillaSound() { return playVanillaSound; }
            @Override public @NotNull Optional<Object> getToken() { return delegate.getToken(); }
            @Override public boolean resetTimerOnUpdate() { return delegate.resetTimerOnUpdate(); }
            @Override public @NotNull Optional<ToastHolder> merge(@NotNull ToastHolder incoming) {
                return delegate.merge(incoming).map(merged -> merged.withVanillaSound(playVanillaSound));
            }
            @Override public boolean isDeliverable() { return delegate.isDeliverable(); }
            @Override public @NotNull String describe() { return delegate.describe(); }
        };
    }

    /**
     * Optional deduplication token. When empty, every delivery stacks in a fresh toast slot.
     * When present, matches an active or queued toast with the same token and updates it in place.
     */
    default @NotNull Optional<Object> getToken() {
        return Optional.empty();
    }

    /** Whether an in-place update on a matching {@link #getToken()} resets the display timer. */
    default boolean resetTimerOnUpdate() {
        return true;
    }

    /**
     * Called on an already-active or queued toast when an incoming toast shares its {@link #getToken()}.
     * Return {@link Optional#empty()} to replace in-place with {@code incoming}, or return a merged
     * {@link ToastHolder} to accumulate state across rapid flushes.
     */
    default @NotNull Optional<ToastHolder> merge(@NotNull ToastHolder incoming) {
        return Optional.empty();
    }

    default boolean isDeliverable() {
        return !getTitle().getString().isBlank();
    }

    @Override
    default @NotNull String describe() {
        return "toast(\"" + getTitle().getString() + "\", " + getDuration().toMillis() + "ms)";
    }
}
