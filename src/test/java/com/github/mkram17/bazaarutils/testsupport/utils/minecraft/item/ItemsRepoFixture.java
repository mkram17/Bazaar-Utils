package com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item;

import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemsRepo;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;

/**
 * Typed stubbing and recording fixture isolating static {@link ItemsRepo} lookups so item-reference
 * and rendering tests can register item templates/stacks and verify lookup behavior cleanly.
 */
public final class ItemsRepoFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private final Map<String, ItemStackTemplate> templatesById = new ConcurrentHashMap<>();
    private final Map<String, ItemStack> stacksById = new ConcurrentHashMap<>();
    private final List<String> resolveCalls = new CopyOnWriteArrayList<>();
    private final List<String> resolveTemplateCalls = new CopyOnWriteArrayList<>();

    private @Nullable MockedStatic<ItemsRepo> repoMock;

    public ItemsRepoFixture() {
        this(true);
    }

    private ItemsRepoFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull ItemsRepoFixture extension() {
        return new ItemsRepoFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (repoMock != null) return;
        clear();
        MockedStatic<ItemsRepo> mock = Mockito.mockStatic(
                ItemsRepo.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        mock.when(() -> ItemsRepo.resolveTemplate(nullable(String.class))).thenAnswer(invocation -> {
            String rawId = invocation.getArgument(0, String.class);
            resolveTemplateCalls.add(rawId == null ? "<null>" : rawId);
            return rawId == null ? null : templatesById.get(rawId);
        });
        mock.when(() -> ItemsRepo.resolve(anyString())).thenAnswer(invocation -> {
            String rawId = invocation.getArgument(0, String.class);
            resolveCalls.add(rawId);
            ItemStack explicit = stacksById.get(rawId);
            if (explicit != null) {
                return explicit.copy();
            }
            ItemStackTemplate template = templatesById.get(rawId);
            return template != null ? template.create() : null;
        });
        this.repoMock = mock;
    }

    public @NotNull ItemsRepoFixture register(@NotNull String rawId, @NotNull ItemStackTemplate template) {
        templatesById.put(rawId, template);
        return this;
    }

    public @NotNull ItemsRepoFixture registerStack(@NotNull String rawId, @NotNull ItemStack stack) {
        stacksById.put(rawId, stack);
        return this;
    }

    public @NotNull ItemsRepoFixture remove(@NotNull String rawId) {
        templatesById.remove(rawId);
        stacksById.remove(rawId);
        return this;
    }

    public @NotNull List<String> resolveCalls() {
        return List.copyOf(resolveCalls);
    }

    public @NotNull List<String> resolveTemplateCalls() {
        return List.copyOf(resolveTemplateCalls);
    }

    public void clearCalls() {
        resolveCalls.clear();
        resolveTemplateCalls.clear();
    }

    public void clear() {
        templatesById.clear();
        stacksById.clear();
        clearCalls();
    }

    public void assertNoLookups() {
        assertTrue(
                resolveCalls.isEmpty() && resolveTemplateCalls.isEmpty(),
                () -> "Expected no ItemsRepo lookups but recorded: resolve="
                        + resolveCalls + ", resolveTemplate=" + resolveTemplateCalls);
    }

    public @NotNull MockedStatic<ItemsRepo> mock() {
        if (repoMock == null) {
            throw new IllegalStateException("ItemsRepoFixture is not started");
        }
        return repoMock;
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
        MockedStatic<ItemsRepo> activeMock = repoMock;
        repoMock = null;
        clear();
        if (activeMock != null && !activeMock.isClosed()) {
            activeMock.close();
        }
    }
}
