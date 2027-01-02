package com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item;

import com.github.mkram17.bazaarutils.testsupport.FixtureCleanup;

import kotlin.Unit;
import kotlin.jvm.functions.Function1;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;
import tech.thatgravyboat.skyblockapi.api.item.ClickConsumer;
import tech.thatgravyboat.skyblockapi.api.item.VisualItemAccessorKt;
import tech.thatgravyboat.skyblockapi.utils.builders.ItemBuilder;

import java.lang.reflect.Field;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.nullable;

/**
 * Per-test isolation for {@link VisualItemAccessorKt} in headless tests where SkyBlockAPI's
 * {@code ItemStack} Mixin is not applied, including {@link ItemBuilder}-based visual replacements
 * and click handler capture.
 */
public final class VisualItemFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private static final Field CLICK_ACTION_FIELD = declaredField(ItemBuilder.class, "clickAction");
    private static final Field COMPONENTS_FIELD = declaredField(ItemBuilder.class, "components");

    private final Map<ItemStack, ItemStack> visualByOriginal = new IdentityHashMap<>();
    private final Map<ItemStack, RecordedReplacement> replacementsByOriginal = new IdentityHashMap<>();
    private final Map<ItemStack, ClickConsumer> clickActionByStack = new IdentityHashMap<>();

    private @Nullable MockedStatic<VisualItemAccessorKt> visualItemMock;

    public VisualItemFixture() {
        this(true);
    }

    private VisualItemFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull VisualItemFixture extension() {
        return new VisualItemFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    public void start() {
        if (visualItemMock != null) return;

        clear();
        MockedStatic<VisualItemAccessorKt> mock = Mockito.mockStatic(
                VisualItemAccessorKt.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        this.visualItemMock = mock;
        try {
            mock.when(() -> VisualItemAccessorKt.getVisualItem(any(ItemStack.class)))
                    .thenAnswer(invocation -> visualByOriginal.get(invocation.getArgument(0, ItemStack.class)));
            mock.when(() -> VisualItemAccessorKt.getClickAction(any(ItemStack.class)))
                    .thenAnswer(invocation -> clickActionByStack.get(invocation.getArgument(0, ItemStack.class)));
            mock.when(() -> VisualItemAccessorKt.replaceVisually(any(ItemStack.class), nullable(ItemStack.class)))
                    .thenAnswer(invocation -> {
                        ItemStack original = invocation.getArgument(0, ItemStack.class);
                        ItemStack visual = invocation.getArgument(1, ItemStack.class);
                        if (visual == null) {
                            removeVisual(original);
                        } else {
                            visualByOriginal.put(original, visual);
                        }

                        return null;
                    });
            mock.when(() -> VisualItemAccessorKt.replaceVisually(any(ItemStack.class), any(Function1.class)))
                    .thenAnswer(invocation -> {
                        ItemStack original = invocation.getArgument(0, ItemStack.class);
                        Function1<ItemBuilder, Unit> init = invocation.getArgument(1, Function1.class);
                        recordBuilderReplacement(original, init);

                        return null;
                    });
        } catch (Throwable failure) {
            this.visualItemMock = null;
            if (!mock.isClosed()) {
                mock.close();
            }

            throw failure;
        }
    }

    public @NotNull VisualItemFixture setVisualItem(@NotNull ItemStack original, @Nullable ItemStack visual) {
        if (visual == null) {
            removeVisual(original);
        } else {
            visualByOriginal.put(original, visual);
        }

        return this;
    }

    public @NotNull Optional<RecordedReplacement> replacement(@NotNull ItemStack original) {
        return Optional.ofNullable(replacementsByOriginal.get(original));
    }

    public @Nullable ItemStack visualOf(@NotNull ItemStack original) {
        return visualByOriginal.get(original);
    }

    public void clear() {
        visualByOriginal.clear();
        replacementsByOriginal.clear();
        clickActionByStack.clear();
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
        MockedStatic<VisualItemAccessorKt> activeMock = visualItemMock;
        visualItemMock = null;
        clear();
        FixtureCleanup.closeSafely(activeMock);
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private void recordBuilderReplacement(@NotNull ItemStack original, @NotNull Function1<ItemBuilder, Unit> init) {
        ItemBuilder builder = new ItemBuilder();
        init.invoke(builder);

        Item overrideItem = builder.item;
        ItemStack visual = (overrideItem != null && overrideItem != original.getItem())
                ? new ItemStack(overrideItem, Math.max(1, builder.getCount()))
                : original.copy();

        ClickConsumer clickAction = readClickAction(builder);
        DataComponentPatch patch = readComponentPatch(builder);

        removeVisual(original);
        visualByOriginal.put(original, visual);
        replacementsByOriginal.put(original, new RecordedReplacement(original, visual, builder, clickAction, patch));
        if (clickAction != null) {
            clickActionByStack.put(original, clickAction);
            clickActionByStack.put(visual, clickAction);
        }
    }

    private void removeVisual(@NotNull ItemStack original) {
        ItemStack previous = visualByOriginal.remove(original);
        replacementsByOriginal.remove(original);
        clickActionByStack.remove(original);
        if (previous != null) {
            clickActionByStack.remove(previous);
        }
    }

    private static @Nullable ClickConsumer readClickAction(@NotNull ItemBuilder builder) {
        try {
            return (ClickConsumer) CLICK_ACTION_FIELD.get(builder);
        } catch (IllegalAccessException exception) {
            throw new IllegalStateException("Failed to read ItemBuilder.clickAction", exception);
        }
    }

    private static @NotNull DataComponentPatch readComponentPatch(@NotNull ItemBuilder builder) {
        try {
            DataComponentPatch.Builder patchBuilder = (DataComponentPatch.Builder) COMPONENTS_FIELD.get(builder);
            return patchBuilder != null ? patchBuilder.build() : DataComponentPatch.EMPTY;
        } catch (IllegalAccessException exception) {
            throw new IllegalStateException("Failed to read ItemBuilder.components", exception);
        }
    }

    private static @NotNull Field declaredField(@NotNull Class<?> owner, @NotNull String name) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);

            return field;
        } catch (NoSuchFieldException exception) {
            throw new IllegalStateException("Missing field " + owner.getSimpleName() + "." + name, exception);
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    public record RecordedReplacement(
            @NotNull ItemStack original,
            @NotNull ItemStack visual,
            @NotNull ItemBuilder builder,
            @Nullable ClickConsumer clickAction,
            @NotNull DataComponentPatch componentPatch
    ) {}
}
