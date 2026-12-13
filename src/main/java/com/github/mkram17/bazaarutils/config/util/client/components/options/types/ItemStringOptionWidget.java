package com.github.mkram17.bazaarutils.config.util.client.components.options.types;

import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemsRepo;
import com.teamresourceful.resourcefulconfig.client.components.options.types.ResetableWidget;
import com.teamresourceful.resourcefulconfig.client.components.options.types.StringOptionWidget;
import net.minecraft.ChatFormatting;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;

public class ItemStringOptionWidget extends StringOptionWidget implements ResetableWidget {
    private final Supplier<String> getter;
    private final AtomicBoolean syncing;

    private @Nullable String lastResolvedId;
    private String lastResolvedName = "";

    public ItemStringOptionWidget(Supplier<String> getter, Function<String, Boolean> setter) {
        this(getter, setter, new AtomicBoolean(false));
    }

    private ItemStringOptionWidget(Supplier<String> getter, Function<String, Boolean> setter, AtomicBoolean syncing) {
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
            String id = getter.get();

            if (!Objects.equals(id, lastResolvedId)) {
                lastResolvedId = id;

                if (id == null || id.isBlank()) {
                    lastResolvedName = "";
                } else {
                    ItemStack stack = ItemsRepo.resolve(id);
                    lastResolvedName = stack != null
                            ? ChatFormatting.stripFormatting(stack.getHoverName().getString())
                            : id;
                }
            }

            if (!Objects.equals(getValue(), lastResolvedName)) {
                syncValueSilently(lastResolvedName);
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
