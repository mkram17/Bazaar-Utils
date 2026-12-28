package com.github.mkram17.bazaarutils.testsupport.features;

import com.github.mkram17.bazaarutils.features.ItemModifiers;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.util.ArrayList;
import java.util.List;

/**
 * Per-test snapshot/restore fixture for the real {@link ItemModifiers} registry, modified-items
 * map, dynamic modifier set, and pipeline debug toggle.
 */
public final class ItemModifiersRegistryFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private final List<AbstractItemModifier> registeredDynamic = new ArrayList<>();

    private boolean saved;
    private @NotNull List<AbstractItemModifier> previousModifiers = List.of();
    private boolean previousPipelineDebug;

    public ItemModifiersRegistryFixture() {
        this(true);
    }

    private ItemModifiersRegistryFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull ItemModifiersRegistryFixture extension() {
        return new ItemModifiersRegistryFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (saved) return;
        previousModifiers = List.copyOf(ItemModifiers.MODIFIERS);
        previousPipelineDebug = ItemModifiers.DEBUG_TOOLTIP.get();
        ItemModifiers.MODIFIERS = List.of();
        ItemModifiers.MODIFIED_ITEMS.clear();
        registeredDynamic.clear();
        saved = true;
    }

    public @NotNull ItemModifiersRegistryFixture setStaticModifiers(@NotNull AbstractItemModifier... modifiers) {
        ItemModifiers.MODIFIERS = List.of(modifiers);
        return this;
    }

    public @NotNull ItemModifiersRegistryFixture registerDynamic(@NotNull AbstractItemModifier modifier) {
        ItemModifiers.registerDynamic(modifier);
        registeredDynamic.add(modifier);
        return this;
    }

    public @NotNull ItemModifiersRegistryFixture setPipelineDebugEnabled(boolean enabled) {
        if (ItemModifiers.DEBUG_TOOLTIP.get() != enabled) {
            ItemModifiers.DEBUG_TOOLTIP.toggle();
        }
        return this;
    }

    public @NotNull ItemModifiersRegistryFixture clearModifiedItems() {
        ItemModifiers.MODIFIED_ITEMS.clear();
        return this;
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
        for (AbstractItemModifier modifier : registeredDynamic) {
            ItemModifiers.unregisterDynamic(modifier);
        }
        registeredDynamic.clear();
        ItemModifiers.MODIFIED_ITEMS.clear();
        ItemModifiers.MODIFIERS = previousModifiers;
        if (ItemModifiers.DEBUG_TOOLTIP.get() != previousPipelineDebug) {
            ItemModifiers.DEBUG_TOOLTIP.toggle();
        }
    }
}
