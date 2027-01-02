package com.github.mkram17.bazaarutils.utils.minecraft.gui.toast;

import com.github.mkram17.bazaarutils.core.Describable;

import net.minecraft.util.ARGB;
import org.jspecify.annotations.NullMarked;

import java.util.function.DoubleSupplier;

/**
 * Closed sum type describing an optional progress or timer bar inset along the bottom edge
 * of a toast (matching vanilla {@code TutorialToast}'s 1px inset bar).
 */
@NullMarked
public sealed interface ToastProgress extends Describable
        permits ToastProgress.None, ToastProgress.Countdown, ToastProgress.Determinate, ToastProgress.Live {

    int DEFAULT_BAR_COLOR = 0xFFFFD166;

    None NONE = new None();

    default boolean isVisible() {
        return true;
    }

    int barColor();

    float sample(long elapsedMs, double effectiveDurationMs);

    static None none() {
        return NONE;
    }

    /** Draining timer bar (1.0 -> 0.0) tied to the toast's display duration. */
    static Countdown countdown(int barColor) {
        return new Countdown(opaque(barColor), true);
    }

    /** Filling timer bar (0.0 -> 1.0) tied to the toast's display duration. */
    static Countdown elapsed(int barColor) {
        return new Countdown(opaque(barColor), false);
    }

    /** Fixed or in-place-updatable progress fraction clamped to {@code [0.0, 1.0]}. */
    static Determinate determinate(float value, int barColor) {
        return new Determinate(Math.clamp(value, 0f, 1f), opaque(barColor));
    }

    /** Per-frame live progress supplier clamped to {@code [0.0, 1.0]}. */
    static Live live(String description, DoubleSupplier supplier, int barColor) {
        return new Live(description, supplier, opaque(barColor));
    }

    private static int opaque(int color) {
        return ARGB.alpha(color) == 0 ? ARGB.opaque(color) : color;
    }

    record None() implements ToastProgress {
        @Override
        public boolean isVisible() {
            return false;
        }

        @Override
        public int barColor() {
            return 0;
        }

        @Override
        public float sample(long elapsedMs, double effectiveDurationMs) {
            return 0f;
        }

        @Override
        public String describe() {
            return "none";
        }
    }

    record Countdown(int barColor, boolean draining) implements ToastProgress {
        public Countdown {
            barColor = opaque(barColor);
        }

        @Override
        public float sample(long elapsedMs, double effectiveDurationMs) {
            if (effectiveDurationMs <= 0.0) {
                return draining ? 0f : 1f;
            }

            float ratio = Math.clamp((float) (elapsedMs / effectiveDurationMs), 0f, 1f);

            return draining ? (1f - ratio) : ratio;
        }

        @Override
        public String describe() {
            return draining ? "countdown" : "elapsed";
        }
    }

    record Determinate(float value, int barColor) implements ToastProgress {
        public Determinate {
            value = Math.clamp(value, 0f, 1f);
            barColor = opaque(barColor);
        }

        @Override
        public float sample(long elapsedMs, double effectiveDurationMs) {
            return value;
        }

        @Override
        public String describe() {
            return Math.round(value * 100f) + "%";
        }
    }

    record Live(
            String description,
            DoubleSupplier supplier,
            int barColor
    ) implements ToastProgress {
        public Live {
            barColor = opaque(barColor);
        }

        @Override
        public float sample(long elapsedMs, double effectiveDurationMs) {
            double raw = supplier.getAsDouble();
            if (!Double.isFinite(raw)) {
                return 0f;
            }

            return Math.clamp((float) raw, 0f, 1f);
        }

        @Override
        public String describe() {
            return "live(" + description + ")";
        }
    }
}
