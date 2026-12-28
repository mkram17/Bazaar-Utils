package com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.modifier;

import com.github.mkram17.bazaarutils.config.BUConfig;
import com.github.mkram17.bazaarutils.features.ItemModifiers;
import com.github.mkram17.bazaarutils.features.gui.inventory.highlights.OrderStatusHighlight;
import com.github.mkram17.bazaarutils.utils.bazaar.RestrictionHelper;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.DebuggableItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ModifyIndicator;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;

/**
 * Per-test control for {@link DebuggableItemModifier#isAltDown()}, {@link BUConfig#MODIFY_INDICATOR},
 * and {@link RestrictionHelper#DEBUG_TOOLTIP}.
 */
public final class DebugTooltipFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private final AtomicBoolean altDown = new AtomicBoolean(false);

    private boolean saved;
    private @Nullable ModifyIndicator previousModifyIndicator;
    private boolean previousRestrictionDebug;
    private boolean previousOrderStatusDebug;
    private boolean previousItemModifiersDebug;

    private @Nullable MockedStatic<DebuggableItemModifier> debuggableMock;

    public DebugTooltipFixture() {
        this(true);
    }

    private DebugTooltipFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull DebugTooltipFixture extension() {
        return new DebugTooltipFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (saved) return;
        altDown.set(false);
        previousModifyIndicator = BUConfig.MODIFY_INDICATOR;
        previousRestrictionDebug = RestrictionHelper.DEBUG_TOOLTIP.get();
        previousOrderStatusDebug = OrderStatusHighlight.DEBUG_TOOLTIP.get();
        previousItemModifiersDebug = ItemModifiers.DEBUG_TOOLTIP.get();

        MockedStatic<DebuggableItemModifier> mock = Mockito.mockStatic(
                DebuggableItemModifier.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        mock.when(DebuggableItemModifier::isAltDown).thenAnswer(invocation -> altDown.get());
        mock.when(() -> DebuggableItemModifier.debugHeader(anyString(), anyBoolean())).thenCallRealMethod();
        mock.when(() -> DebuggableItemModifier.debugLine(anyString(), anyString())).thenCallRealMethod();
        this.debuggableMock = mock;
        saved = true;
    }

    public @NotNull DebugTooltipFixture setAltDown(boolean expanded) {
        altDown.set(expanded);
        return this;
    }

    public @NotNull DebugTooltipFixture setModifyIndicator(@NotNull ModifyIndicator indicator) {
        BUConfig.MODIFY_INDICATOR = indicator;
        return this;
    }

    public @NotNull DebugTooltipFixture setRestrictionDebugEnabled(boolean enabled) {
        if (RestrictionHelper.DEBUG_TOOLTIP.get() != enabled) {
            RestrictionHelper.DEBUG_TOOLTIP.toggle();
        }
        return this;
    }

    public @NotNull DebugTooltipFixture setOrderStatusDebugEnabled(boolean enabled) {
        if (OrderStatusHighlight.DEBUG_TOOLTIP.get() != enabled) {
            OrderStatusHighlight.DEBUG_TOOLTIP.toggle();
        }
        return this;
    }

    public @NotNull DebugTooltipFixture setItemModifiersDebugEnabled(boolean enabled) {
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
        MockedStatic<DebuggableItemModifier> activeMock = debuggableMock;
        debuggableMock = null;
        try {
            if (saved) {
                BUConfig.MODIFY_INDICATOR = previousModifyIndicator;
                if (RestrictionHelper.DEBUG_TOOLTIP.get() != previousRestrictionDebug) {
                    RestrictionHelper.DEBUG_TOOLTIP.toggle();
                }
                if (OrderStatusHighlight.DEBUG_TOOLTIP.get() != previousOrderStatusDebug) {
                    OrderStatusHighlight.DEBUG_TOOLTIP.toggle();
                }
                if (ItemModifiers.DEBUG_TOOLTIP.get() != previousItemModifiersDebug) {
                    ItemModifiers.DEBUG_TOOLTIP.toggle();
                }
                saved = false;
                previousModifyIndicator = null;
            }
        } finally {
            altDown.set(false);
            if (activeMock != null && !activeMock.isClosed()) {
                activeMock.close();
            }
        }
    }
}
