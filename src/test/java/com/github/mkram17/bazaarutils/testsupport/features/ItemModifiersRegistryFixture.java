package com.github.mkram17.bazaarutils.testsupport.features;

import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.features.ItemModifiers;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ItemModifierSource;
import com.google.common.collect.ImmutableList;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * Per-test snapshot/restore fixture for the real {@link ItemModifiers} registry, modified-items
 * map, dynamic modifier sources, and pipeline debug toggle.
 */
public final class ItemModifiersRegistryFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private static final Field MODIFIERS_FIELD = declaredField("MODIFIERS");
    private static final Field DYNAMIC_SOURCES_FIELD = declaredField("DYNAMIC_SOURCES");
    private static final Field SNAPSHOT_FIELD = declaredField("SNAPSHOT");
    private static final Object EMPTY_SNAPSHOT = emptySnapshot();

    private final FixtureModifierSource dynamicSource = new FixtureModifierSource();

    private boolean saved;
    private @NotNull ImmutableList<AbstractItemModifier> previousModifiers = ImmutableList.of();
    private @NotNull ImmutableList<ItemModifierSource> previousDynamicSources = ImmutableList.of();
    private Object previousSnapshot = EMPTY_SNAPSHOT;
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
        previousModifiers = readField(MODIFIERS_FIELD);
        previousDynamicSources = readField(DYNAMIC_SOURCES_FIELD);
        previousSnapshot = readField(SNAPSHOT_FIELD);
        previousPipelineDebug = ItemModifiers.DEBUG_TOOLTIP.get();
        dynamicSource.clear();
        writeField(MODIFIERS_FIELD, ImmutableList.of());
        writeField(DYNAMIC_SOURCES_FIELD, ImmutableList.of());
        writeField(SNAPSHOT_FIELD, EMPTY_SNAPSHOT);
        ItemModifiers.MODIFIED_ITEMS.clear();
        saved = true;
    }

    public @NotNull ItemModifiersRegistryFixture setStaticModifiers(@NotNull AbstractItemModifier... modifiers) {
        ImmutableList<AbstractItemModifier> sorted = ImmutableList.sortedCopyOf(
                Comparator.comparingInt(AbstractItemModifier::getPriority),
                List.of(modifiers));
        writeField(MODIFIERS_FIELD, sorted);
        writeField(SNAPSHOT_FIELD, EMPTY_SNAPSHOT);
        return this;
    }

    public @NotNull ItemModifiersRegistryFixture registerDynamic(@NotNull AbstractItemModifier modifier) {
        dynamicSource.add(modifier);
        writeField(DYNAMIC_SOURCES_FIELD, ImmutableList.of(dynamicSource));
        return this;
    }

    public @NotNull ItemModifiersRegistryFixture setPipelineDebugEnabled(boolean enabled) {
        if (ItemModifiers.DEBUG_TOOLTIP.get() != enabled) {
            ItemModifiers.DEBUG_TOOLTIP.toggle();
        }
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
        dynamicSource.clear();
        ItemModifiers.MODIFIED_ITEMS.clear();
        writeField(MODIFIERS_FIELD, previousModifiers);
        writeField(DYNAMIC_SOURCES_FIELD, previousDynamicSources);
        writeField(SNAPSHOT_FIELD, previousSnapshot);
        if (ItemModifiers.DEBUG_TOOLTIP.get() != previousPipelineDebug) {
            ItemModifiers.DEBUG_TOOLTIP.toggle();
        }
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private static final class FixtureModifierSource implements ItemModifierSource {
        private final GenerationKeyed.Counter generation = new GenerationKeyed.Counter();
        private final List<AbstractItemModifier> modifiers = new ArrayList<>();

        void add(@NotNull AbstractItemModifier modifier) {
            modifiers.add(modifier);
            generation.bump();
        }

        void clear() {
            modifiers.clear();
            generation.bump();
        }

        @Override
        public @NotNull Collection<? extends AbstractItemModifier> activeModifiers() {
            return List.copyOf(modifiers);
        }

        @Override
        public @NotNull GenerationKeyed.Token getGeneration() {
            return generation.getGeneration();
        }
    }

    private static Field declaredField(@NotNull String name) {
        try {
            Field field = ItemModifiers.class.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException exception) {
            throw new IllegalStateException("Missing ItemModifiers." + name + " field", exception);
        }
    }

    private static Object emptySnapshot() {
        try {
            Field field = SNAPSHOT_FIELD.getType().getDeclaredField("EMPTY");
            field.setAccessible(true);
            return field.get(null);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("Missing ItemModifiers.ModifierSnapshot.EMPTY", exception);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T readField(@NotNull Field field) {
        try {
            return (T) field.get(null);
        } catch (IllegalAccessException exception) {
            throw new IllegalStateException("Failed to read ItemModifiers." + field.getName(), exception);
        }
    }

    private static void writeField(@NotNull Field field, @NotNull Object value) {
        try {
            field.set(null, value);
        } catch (IllegalAccessException exception) {
            throw new IllegalStateException("Failed to write ItemModifiers." + field.getName(), exception);
        }
    }
}
