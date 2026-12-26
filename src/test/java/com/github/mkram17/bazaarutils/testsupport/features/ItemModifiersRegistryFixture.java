package com.github.mkram17.bazaarutils.testsupport.features;

import com.github.mkram17.bazaarutils.features.ItemModifiers;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Per-test snapshot/restore fixture for the real {@link ItemModifiers} registry, modified-items
 * map, dynamic modifier set, and pipeline debug toggle.
 */
public final class ItemModifiersRegistryFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private static final Field MODIFIERS_FIELD = modifiersField();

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
        previousModifiers = List.copyOf(readModifiers());
        previousPipelineDebug = ItemModifiers.DEBUG_TOOLTIP.get();
        writeModifiers(List.of());
        ItemModifiers.MODIFIED_ITEMS.clear();
        registeredDynamic.clear();
        saved = true;
    }

    public @NotNull ItemModifiersRegistryFixture setStaticModifiers(@NotNull AbstractItemModifier... modifiers) {
        List<AbstractItemModifier> sorted = new ArrayList<>(List.of(modifiers));
        sorted.sort(Comparator.comparingInt(AbstractItemModifier::getPriority));
        writeModifiers(List.copyOf(sorted));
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
        writeModifiers(previousModifiers);
        if (ItemModifiers.DEBUG_TOOLTIP.get() != previousPipelineDebug) {
            ItemModifiers.DEBUG_TOOLTIP.toggle();
        }
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private static Field modifiersField() {
        try {
            Field field = ItemModifiers.class.getDeclaredField("MODIFIERS");
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException exception) {
            throw new IllegalStateException("Missing ItemModifiers.MODIFIERS field", exception);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<AbstractItemModifier> readModifiers() {
        try {
            return (List<AbstractItemModifier>) MODIFIERS_FIELD.get(null);
        } catch (IllegalAccessException exception) {
            throw new IllegalStateException("Failed to read ItemModifiers.MODIFIERS", exception);
        }
    }

    private static void writeModifiers(@NotNull List<AbstractItemModifier> modifiers) {
        try {
            MODIFIERS_FIELD.set(null, modifiers);
        } catch (IllegalAccessException exception) {
            throw new IllegalStateException("Failed to write ItemModifiers.MODIFIERS", exception);
        }
    }
}
