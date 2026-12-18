package com.github.mkram17.bazaarutils.config.util.client.components.options.types;

import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundEntry;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundsRepo;
import com.teamresourceful.resourcefulconfig.client.components.options.types.ResetableWidget;
import com.teamresourceful.resourcefulconfig.client.components.options.types.StringOptionWidget;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;

public class SoundStringOptionWidget extends StringOptionWidget implements ResetableWidget {
    private final Supplier<String> getter;
    private final AtomicBoolean syncing;

    private @Nullable String lastResolvedId;
    private String lastDisplayValue = "";

    public SoundStringOptionWidget(Supplier<String> getter, Function<String, Boolean> setter) {
        this(getter, setter, new AtomicBoolean(false));
    }

    private SoundStringOptionWidget(Supplier<String> getter, Function<String, Boolean> setter, AtomicBoolean syncing) {
        super(getter, rawInput -> syncing.get() || setter.apply(rawInput), false);
        this.getter = getter;
        this.syncing = syncing;
    }

    private void syncValueSilently(String value) {
        if (Objects.equals(getValue(), value)) return;
        syncing.set(true);
        try {
            setValue(value);
        } finally {
            syncing.set(false);
        }
    }

    @Override
    public void updateIfFocused() {
        if (!isFocused()) {
            String rawId = getter.get();

            if (!Objects.equals(rawId, lastResolvedId)) {
                lastResolvedId = rawId;

                if (rawId == null || rawId.isBlank()) {
                    lastDisplayValue = "";
                } else {
                    SoundEntry entry = SoundsRepo.findEntry(rawId);
                    lastDisplayValue = entry != null ? entry.displayLabel() : rawId;
                }
            }

            if (!Objects.equals(getValue(), lastDisplayValue)) {
                syncValueSilently(lastDisplayValue);
                setCursorPosition(0);
                setHighlightPos(0);
                setTextColor(0xFFE0E0E0);
            }
        }
    }

    @Override
    public void setFocused(boolean focused) {
        boolean wasFocused = isFocused();
        super.setFocused(focused);

        if (focused && !wasFocused) {
            String rawId = Objects.requireNonNullElse(getter.get(), "");
            syncValueSilently(rawId);
            setCursorPosition(rawId.length());
            setHighlightPos(rawId.length());
            setTextColor(0xFFE0E0E0);
        }
    }

    @Override
    public void reset() {
        lastResolvedId = null;
        if (isFocused()) {
            String rawId = Objects.requireNonNullElse(getter.get(), "");
            syncValueSilently(rawId);
            setCursorPosition(rawId.length());
            setHighlightPos(rawId.length());
            setTextColor(0xFFE0E0E0);
        } else {
            updateIfFocused();
        }
    }
}
