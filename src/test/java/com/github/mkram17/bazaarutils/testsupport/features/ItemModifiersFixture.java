package com.github.mkram17.bazaarutils.testsupport.features;

import com.github.mkram17.bazaarutils.features.ItemModifiers;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotAddress;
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
 * {@link ItemModifiers#retrigger(Slot)}, and {@link ItemModifiers#tryModify} calls so tests can
 * verify ordering and live state at retrigger time.
 */
public final class ItemModifiersFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private final List<Event> events = new CopyOnWriteArrayList<>();
    private final List<ClearCall> clearCalls = new CopyOnWriteArrayList<>();
    private final List<RetriggerCall> retriggerCalls = new CopyOnWriteArrayList<>();
    private final List<RetriggerAddressCall> retriggerAddressCalls = new CopyOnWriteArrayList<>();
    private final List<TryModifyCall> tryModifyCalls = new CopyOnWriteArrayList<>();

    private @Nullable Consumer<RetriggerCall> retriggerHook;
    private @Nullable Consumer<TryModifyCall> tryModifyHook;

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
        retriggerHook = null;
        tryModifyHook = null;

        MockedStatic<ItemModifiers> mock = Mockito.mockStatic(
                ItemModifiers.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        mock.when(() -> ItemModifiers.clear(any(ItemStack.class))).thenAnswer(invocation -> {
            ClearCall call = new ClearCall(invocation.getArgument(0, ItemStack.class));
            clearCalls.add(call);
            events.add(call);
            return null;
        });
        mock.when(() -> ItemModifiers.retrigger(any(Slot.class))).thenAnswer(invocation -> {
            RetriggerCall call = new RetriggerCall(invocation.getArgument(0, Slot.class));
            retriggerCalls.add(call);
            events.add(call);
            Consumer<RetriggerCall> hook = retriggerHook;
            if (hook != null) {
                hook.accept(call);
            }
            return null;
        });
        mock.when(() -> ItemModifiers.retrigger(nullable(ScreenContext.class), any(SlotAddress.class)))
                .thenAnswer(invocation -> {
                    RetriggerAddressCall call = new RetriggerAddressCall(
                            invocation.getArgument(0, ScreenContext.class),
                            invocation.getArgument(1, SlotAddress.class));
                    retriggerAddressCalls.add(call);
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
                    tryModifyCalls.add(call);
                    events.add(call);
                    Consumer<TryModifyCall> hook = tryModifyHook;
                    if (hook != null) {
                        hook.accept(call);
                    }
                    return null;
                });
        this.modifiersMock = mock;
    }

    public @NotNull ItemModifiersFixture onRetrigger(@Nullable Consumer<RetriggerCall> callback) {
        this.retriggerHook = callback;
        return this;
    }

    public @NotNull ItemModifiersFixture onTryModify(@Nullable Consumer<TryModifyCall> callback) {
        this.tryModifyHook = callback;
        return this;
    }

    public @NotNull List<Event> events() {
        return List.copyOf(events);
    }

    public @NotNull List<ClearCall> clearCalls() {
        return List.copyOf(clearCalls);
    }

    public @NotNull List<RetriggerCall> retriggerCalls() {
        return List.copyOf(retriggerCalls);
    }

    public @NotNull List<RetriggerAddressCall> retriggerAddressCalls() {
        return List.copyOf(retriggerAddressCalls);
    }

    public @NotNull List<TryModifyCall> tryModifyCalls() {
        return List.copyOf(tryModifyCalls);
    }

    public void clear() {
        events.clear();
        clearCalls.clear();
        retriggerCalls.clear();
        retriggerAddressCalls.clear();
        tryModifyCalls.clear();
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
        retriggerHook = null;
        tryModifyHook = null;
        clear();
        if (activeMock != null && !activeMock.isClosed()) {
            activeMock.close();
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    public sealed interface Event permits ClearCall, RetriggerCall, RetriggerAddressCall, TryModifyCall {}

    public record ClearCall(@NotNull ItemStack stack) implements Event {}

    public record RetriggerCall(@NotNull Slot slot) implements Event {}

    public record RetriggerAddressCall(@Nullable ScreenContext context, @NotNull SlotAddress address) implements Event {}

    public record TryModifyCall(
            @NotNull ItemStack stack,
            @NotNull SlotZone zone,
            @Nullable ScreenContext context,
            @Nullable Slot slot
    ) implements Event {}
}
