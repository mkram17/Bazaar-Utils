package com.github.mkram17.bazaarutils.testsupport.features;

import com.github.mkram17.bazaarutils.features.ItemModifiers;
import com.github.mkram17.bazaarutils.testsupport.FixtureCleanup;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;

import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.nullable;

/**
 * Recording fixture isolating static {@link ItemModifiers#clear(ItemStack)},
 * {@link ItemModifiers#tryModify}, {@link ItemModifiers#refresh}, and
 * {@link ItemModifiers#refreshAll} calls so tests can verify visual invalidation behavior.
 */
public final class ItemModifiersFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private final List<Event> events = new CopyOnWriteArrayList<>();
    private final List<Consumer<AbstractItemModifier>> refreshListeners = new CopyOnWriteArrayList<>();

    private @Nullable MockedStatic<ItemModifiers> modifiersMock;

    public ItemModifiersFixture() {
        this(true);
    }

    private ItemModifiersFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull ItemModifiersFixture extension() {
        return new ItemModifiersFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (modifiersMock != null) return;

        clear();

        MockedStatic<ItemModifiers> mock = Mockito.mockStatic(
                ItemModifiers.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        this.modifiersMock = mock;
        try {
            mock.when(() -> ItemModifiers.clear(any(ItemStack.class))).thenAnswer(invocation -> {
                ClearCall call = new ClearCall(invocation.getArgument(0, ItemStack.class));
                events.add(call);

                return null;
            });
            mock.when(() -> ItemModifiers.tryModify(
                            any(ItemStack.class),
                            any(SlotZone.class),
                            nullable(ScreenContext.class),
                            nullable(Slot.class)))
                    .thenAnswer(invocation -> {
                        TryModifyCall call = new TryModifyCall(
                                invocation.getArgument(0, ItemStack.class),
                                invocation.getArgument(1, SlotZone.class),
                                invocation.getArgument(2, ScreenContext.class),
                                invocation.getArgument(3, Slot.class));
                        events.add(call);

                        return null;
                    });
            mock.when(() -> ItemModifiers.refresh(any(AbstractItemModifier.class)))
                    .thenAnswer(invocation -> {
                        AbstractItemModifier modifier = invocation.getArgument(0, AbstractItemModifier.class);
                        events.add(new RefreshCall(modifier));
                        for (Consumer<AbstractItemModifier> listener : refreshListeners) {
                            listener.accept(modifier);
                        }

                        return null;
                    });
            mock.when(ItemModifiers::refreshAll)
                    .thenAnswer(invocation -> {
                        events.add(new RefreshAllCall());
                        return null;
                    });
        } catch (Throwable failure) {
            this.modifiersMock = null;
            if (!mock.isClosed()) {
                mock.close();
            }

            throw failure;
        }
    }

    public @NotNull List<Event> events() {
        return List.copyOf(events);
    }

    public @NotNull List<AbstractItemModifier> refreshedModifiers() {
        return events.stream()
                .filter(RefreshCall.class::isInstance)
                .map(RefreshCall.class::cast)
                .map(RefreshCall::modifier)
                .toList();
    }

    public @NotNull ItemModifiersFixture onRefresh(@NotNull Consumer<AbstractItemModifier> listener) {
        refreshListeners.add(listener);
        return this;
    }

    public void clear() {
        events.clear();
        refreshListeners.clear();
    }

    public void assertNoInteractions() {
        assertTrue(events.isEmpty(), () -> "Expected no ItemModifiers interactions but recorded: " + events);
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
        MockedStatic<ItemModifiers> activeMock = modifiersMock;
        modifiersMock = null;
        clear();
        FixtureCleanup.closeSafely(activeMock);
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    public sealed interface Event permits ClearCall, TryModifyCall, RefreshCall, RefreshAllCall {}

    public record ClearCall(@NotNull ItemStack stack) implements Event {}

    public record TryModifyCall(
            @NotNull ItemStack stack,
            @NotNull SlotZone zone,
            @Nullable ScreenContext context,
            @Nullable Slot slot
    ) implements Event {}

    public record RefreshCall(@NotNull AbstractItemModifier modifier) implements Event {}

    public record RefreshAllCall() implements Event {}
}
