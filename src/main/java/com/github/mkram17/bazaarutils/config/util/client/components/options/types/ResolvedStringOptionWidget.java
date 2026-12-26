package com.github.mkram17.bazaarutils.config.util.client.components.options.types;

import com.teamresourceful.resourcefulconfig.client.components.options.types.ResetableWidget;
import com.teamresourceful.resourcefulconfig.client.components.options.types.StringOptionWidget;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * {@link StringOptionWidget} that renders a human-friendly display label while unfocused
 * and switches to the raw persisted ID while focused for editing.
 */
public final class ResolvedStringOptionWidget extends StringOptionWidget implements ResetableWidget {
    private static final int VALID_TEXT_COLOR = 0xFFE0E0E0;

    private final @NotNull Supplier<String> getter;
    private final @NotNull UnaryOperator<String> displayFormatter;
    private final @NotNull AtomicBoolean syncing;

    private @Nullable String lastResolvedId;
    private @NotNull String lastDisplayValue = "";

    public ResolvedStringOptionWidget(
            @NotNull Supplier<String> getter,
            @NotNull Function<String, Boolean> setter,
            @NotNull UnaryOperator<String> displayFormatter
    ) {
        this(getter, setter, displayFormatter, new AtomicBoolean(false));
    }

    private ResolvedStringOptionWidget(
            @NotNull Supplier<String> getter,
            @NotNull Function<String, Boolean> setter,
            @NotNull UnaryOperator<String> displayFormatter,
            @NotNull AtomicBoolean syncing
    ) {
        super(getter, rawInput -> syncing.get() || setter.apply(rawInput), false);
        this.getter = getter;
        this.displayFormatter = displayFormatter;
        this.syncing = syncing;
    }

    private void syncValueSilently(@NotNull String value) {
        if (Objects.equals(getValue(), value)) return;
        syncing.set(true);
        try {
            setValue(value);
        } finally {
            syncing.set(false);
        }
    }

    private void showRawValue() {
        String raw = getter.get();
        String value = raw != null ? raw : "";
        syncValueSilently(value);
        setCursorPosition(value.length());
        setHighlightPos(value.length());
        setTextColor(VALID_TEXT_COLOR);
    }

    @Override
    public void updateIfFocused() {
        if (!isFocused()) {
            String rawId = getter.get();

            if (!Objects.equals(rawId, lastResolvedId)) {
                lastResolvedId = rawId;
                lastDisplayValue = (rawId == null || rawId.isBlank()) ? "" : displayFormatter.apply(rawId);
            }

            if (!Objects.equals(getValue(), lastDisplayValue)) {
                syncValueSilently(lastDisplayValue);
                setCursorPosition(0);
                setHighlightPos(0);
                setTextColor(VALID_TEXT_COLOR);
            }
        }
    }

    @Override
    public void setFocused(boolean focused) {
        boolean wasFocused = isFocused();
        super.setFocused(focused);

        if (focused && !wasFocused) {
            showRawValue();
        }
    }

    @Override
    public void reset() {
        lastResolvedId = null;
        if (isFocused()) {
            showRawValue();
        } else {
            updateIfFocused();
        }
    }
}
