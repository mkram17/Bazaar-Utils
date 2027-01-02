package com.github.mkram17.bazaarutils.testsupport.features;

import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.features.ItemModifiers;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ItemModifierSource;

import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Per-test snapshot/restore fixture for the real {@link ItemModifiers} registry, modified-items
 * map, dynamic modifier sources, and pipeline debug toggle.
 */
public final class ItemModifiersRegistryFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private static final Field ACTIVE_FIELD = declaredField("active");
    private static final ItemModifiers EMPTY = readField(declaredField("EMPTY"));

    private final FixtureModifierSource dynamicSource = new FixtureModifierSource();

    private boolean saved;
    private @NotNull ItemModifiers previousActive = EMPTY;
    private @NotNull List<AbstractItemModifier> staticModifiers = List.of();
    private boolean dynamicRegistered;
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

        previousActive = readField(ACTIVE_FIELD);
        previousPipelineDebug = ItemModifiers.DEBUG_TOOLTIP.get();
        staticModifiers = List.of();
        dynamicRegistered = false;
        dynamicSource.clear();
        writeField(ACTIVE_FIELD, EMPTY);
        ItemModifiers.MODIFIED_ITEMS.clear();
        saved = true;
    }

    public @NotNull ItemModifiersRegistryFixture setStaticModifiers(@NotNull AbstractItemModifier... modifiers) {
        staticModifiers = List.of(modifiers);
        publishActive();

        return this;
    }

    public @NotNull ItemModifiersRegistryFixture registerDynamic(@NotNull AbstractItemModifier modifier) {
        dynamicSource.add(modifier);
        if (!dynamicRegistered) {
            dynamicRegistered = true;
            publishActive();
        }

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
        staticModifiers = List.of();
        dynamicRegistered = false;
        dynamicSource.clear();
        ItemModifiers.MODIFIED_ITEMS.clear();
        writeField(ACTIVE_FIELD, previousActive);
        if (ItemModifiers.DEBUG_TOOLTIP.get() != previousPipelineDebug) {
            ItemModifiers.DEBUG_TOOLTIP.toggle();
        }
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private void publishActive() {
        List<ItemModifierSource> sources = dynamicRegistered ? List.of(dynamicSource) : List.of();
        writeField(ACTIVE_FIELD, new ItemModifiers(staticModifiers, sources));
    }

    private static final class FixtureModifierSource implements ItemModifierSource {
        private final GenerationKeyed.Counter generation = GenerationKeyed.counter();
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
