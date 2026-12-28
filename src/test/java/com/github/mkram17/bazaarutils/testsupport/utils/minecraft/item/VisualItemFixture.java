package com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item;

import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;
import tech.thatgravyboat.skyblockapi.api.item.VisualItemAccessorKt;

import java.util.IdentityHashMap;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.nullable;

/**
 * Per-test isolation for {@link VisualItemAccessorKt} in headless tests where SkyBlockAPI's
 * {@code ItemStack} Mixin is not applied.
 */
public final class VisualItemFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private final Map<ItemStack, ItemStack> visualByOriginal = new IdentityHashMap<>();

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

    public void start() {
        if (visualItemMock != null) return;
        visualByOriginal.clear();
        MockedStatic<VisualItemAccessorKt> mock = Mockito.mockStatic(
                VisualItemAccessorKt.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        mock.when(() -> VisualItemAccessorKt.getVisualItem(any(ItemStack.class)))
                .thenAnswer(invocation -> visualByOriginal.get(invocation.getArgument(0, ItemStack.class)));
        mock.when(() -> VisualItemAccessorKt.replaceVisually(any(ItemStack.class), nullable(ItemStack.class)))
                .thenAnswer(invocation -> {
                    ItemStack original = invocation.getArgument(0, ItemStack.class);
                    ItemStack visual = invocation.getArgument(1, ItemStack.class);
                    if (visual == null) {
                        visualByOriginal.remove(original);
                    } else {
                        visualByOriginal.put(original, visual);
                    }
                    return null;
                });
        this.visualItemMock = mock;
    }

    public @NotNull VisualItemFixture setVisualItem(@NotNull ItemStack original, @Nullable ItemStack visual) {
        if (visual == null) {
            visualByOriginal.remove(original);
        } else {
            visualByOriginal.put(original, visual);
        }
        return this;
    }

    public void clear() {
        visualByOriginal.clear();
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
        visualByOriginal.clear();
        if (activeMock != null && !activeMock.isClosed()) {
            activeMock.close();
        }
    }
}
