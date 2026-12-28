package com.github.mkram17.bazaarutils.testsupport.utils.minecraft.components;

import com.github.mkram17.bazaarutils.utils.minecraft.components.CustomDataComponents;
import com.mojang.serialization.Codec;
import net.minecraft.core.component.DataComponentType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Snapshots and restores {@link CustomDataComponents} fields with real unregistered
 * {@link DataComponentType} instances so headless tests avoid frozen vanilla registries.
 */
public final class CustomDataComponentsFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private boolean saved;
    private @Nullable DataComponentType<String> previousCustomSize;
    private @Nullable DataComponentType<Boolean> previousShowPriceChart;
    private @Nullable DataComponentType<Boolean> previousSlotSelectorLocked;

    public CustomDataComponentsFixture() {
        this(true);
    }

    private CustomDataComponentsFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull CustomDataComponentsFixture extension() {
        return new CustomDataComponentsFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (saved) return;
        previousCustomSize = CustomDataComponents.CUSTOM_SIZE;
        previousShowPriceChart = CustomDataComponents.SHOW_PRICE_CHART;
        previousSlotSelectorLocked = CustomDataComponents.SLOT_SELECTOR_LOCKED;

        if (CustomDataComponents.CUSTOM_SIZE == null) {
            CustomDataComponents.CUSTOM_SIZE = DataComponentType.<String>builder().persistent(Codec.STRING).build();
        }
        if (CustomDataComponents.SHOW_PRICE_CHART == null) {
            CustomDataComponents.SHOW_PRICE_CHART = DataComponentType.<Boolean>builder().persistent(Codec.BOOL).build();
        }
        if (CustomDataComponents.SLOT_SELECTOR_LOCKED == null) {
            CustomDataComponents.SLOT_SELECTOR_LOCKED = DataComponentType.<Boolean>builder().persistent(Codec.BOOL).build();
        }
        saved = true;
    }

    // ── JUnit Callbacks ───────────────────────────────────────────────────

    @Override
    public void beforeEach(ExtensionContext context) {
        start();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        close();
    }

    @Override
    public void close() {
        if (!saved) return;
        saved = false;
        CustomDataComponents.CUSTOM_SIZE = previousCustomSize;
        CustomDataComponents.SHOW_PRICE_CHART = previousShowPriceChart;
        CustomDataComponents.SLOT_SELECTOR_LOCKED = previousSlotSelectorLocked;
        previousCustomSize = null;
        previousShowPriceChart = null;
        previousSlotSelectorLocked = null;
    }
}
