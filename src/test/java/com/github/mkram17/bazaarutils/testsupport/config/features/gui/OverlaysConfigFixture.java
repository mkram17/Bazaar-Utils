package com.github.mkram17.bazaarutils.testsupport.config.features.gui;

import com.github.mkram17.bazaarutils.config.features.gui.OverlaysConfig;
import com.github.mkram17.bazaarutils.features.gui.overlays.UserOrdersOverlay;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Per-test snapshot/restore fixture isolating mutable static fields on {@link OverlaysConfig}.
 */
public final class OverlaysConfigFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private boolean saved;
    private boolean priceChartsToggle;
    private boolean priceChartsShowOutsideBazaar;
    private boolean bazaarLimitsVisualizerToggle;
    private boolean userOrdersOverlayToggle;
    private @Nullable UserOrdersOverlay.Side userOrdersOverlaySide;
    private int userOrdersOverlayMaxRows;
    private boolean watermarkToggle;

    public OverlaysConfigFixture() {
        this(true);
    }

    private OverlaysConfigFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull OverlaysConfigFixture extension() {
        return new OverlaysConfigFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (saved) return;
        priceChartsToggle = OverlaysConfig.PRICE_CHARTS_TOGGLE;
        priceChartsShowOutsideBazaar = OverlaysConfig.PRICE_CHARTS_SHOW_OUTSIDE_BAZAAR;
        bazaarLimitsVisualizerToggle = OverlaysConfig.BAZAAR_LIMITS_VISUALIZER_TOGGLE;
        userOrdersOverlayToggle = OverlaysConfig.USER_ORDERS_OVERLAY_TOGGLE;
        userOrdersOverlaySide = OverlaysConfig.USER_ORDERS_OVERLAY_SIDE;
        userOrdersOverlayMaxRows = OverlaysConfig.USER_ORDERS_OVERLAY_MAX_ROWS;
        watermarkToggle = OverlaysConfig.WATERMARK_TOGGLE;
        saved = true;
    }

    public @NotNull OverlaysConfigFixture setPriceChartsEnabled(boolean enabled) {
        OverlaysConfig.PRICE_CHARTS_TOGGLE = enabled;
        return this;
    }

    public @NotNull OverlaysConfigFixture setPriceChartsShowOutsideBazaar(boolean showOutsideBazaar) {
        OverlaysConfig.PRICE_CHARTS_SHOW_OUTSIDE_BAZAAR = showOutsideBazaar;
        return this;
    }

    public @NotNull OverlaysConfigFixture setBazaarLimitsVisualizerEnabled(boolean enabled) {
        OverlaysConfig.BAZAAR_LIMITS_VISUALIZER_TOGGLE = enabled;
        return this;
    }

    public @NotNull OverlaysConfigFixture setUserOrdersOverlayEnabled(boolean enabled) {
        OverlaysConfig.USER_ORDERS_OVERLAY_TOGGLE = enabled;
        return this;
    }

    public @NotNull OverlaysConfigFixture setUserOrdersOverlaySide(@NotNull UserOrdersOverlay.Side side) {
        OverlaysConfig.USER_ORDERS_OVERLAY_SIDE = side;
        return this;
    }

    public @NotNull OverlaysConfigFixture setUserOrdersOverlayMaxRows(int maxRows) {
        OverlaysConfig.USER_ORDERS_OVERLAY_MAX_ROWS = maxRows;
        return this;
    }

    public @NotNull OverlaysConfigFixture setWatermarkEnabled(boolean enabled) {
        OverlaysConfig.WATERMARK_TOGGLE = enabled;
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
        OverlaysConfig.PRICE_CHARTS_TOGGLE = priceChartsToggle;
        OverlaysConfig.PRICE_CHARTS_SHOW_OUTSIDE_BAZAAR = priceChartsShowOutsideBazaar;
        OverlaysConfig.BAZAAR_LIMITS_VISUALIZER_TOGGLE = bazaarLimitsVisualizerToggle;
        OverlaysConfig.USER_ORDERS_OVERLAY_TOGGLE = userOrdersOverlayToggle;
        OverlaysConfig.USER_ORDERS_OVERLAY_SIDE = userOrdersOverlaySide;
        OverlaysConfig.USER_ORDERS_OVERLAY_MAX_ROWS = userOrdersOverlayMaxRows;
        OverlaysConfig.WATERMARK_TOGGLE = watermarkToggle;
    }
}
