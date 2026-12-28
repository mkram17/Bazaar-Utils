package com.github.mkram17.bazaarutils.testsupport.config.features.gui;

import com.github.mkram17.bazaarutils.config.features.gui.InventoryConfig;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.RestrictionFeature;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.CoopRestrictionControl;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.DoubleRestrictionControl;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.RestrictionControl;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.StringRestrictionControl;
import com.github.mkram17.bazaarutils.utils.minecraft.item.SlotHighlight;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.util.Arrays;
import java.util.List;

/**
 * Per-test snapshot/restore fixture isolating mutable static fields on
 * {@link InventoryConfig.RestrictionRules}.
 */
public final class InventoryConfigFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private boolean saved;
    private boolean instantSellHighlightToggle;
    private @Nullable SlotHighlight.HighlightStyle instantSellHighlightStyle;
    private int instantSellHighlightColor;
    private boolean orderStatusHighlightToggle;
    private @Nullable SlotHighlight.HighlightStyle orderStatusHighlightStyle;
    private int orderStatusSettledColor;
    private int orderStatusCompetitiveColor;
    private int orderStatusMatchedColor;
    private int orderStatusOutbidColor;
    private boolean orderStatusSelfOutbid;
    private boolean orderCoopHighlightToggle;
    private @Nullable SlotHighlight.HighlightStyle orderCoopHighlightStyle;
    private int orderCoopHighlightColor;
    private boolean restrictionsToggle;
    private @Nullable RestrictionFeature[] enabledFeatures;
    private int clicksOverride;
    private @NotNull List<DoubleRestrictionControl> numericRules = List.of();
    private @NotNull List<StringRestrictionControl> stringRules = List.of();

    public InventoryConfigFixture() {
        this(true);
    }

    private InventoryConfigFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull InventoryConfigFixture extension() {
        return new InventoryConfigFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (saved) return;
        instantSellHighlightToggle = InventoryConfig.INSTANT_SELL_HIGHLIGHT_TOGGLE;
        instantSellHighlightStyle = InventoryConfig.INSTANT_SELL_HIGHLIGHT_STYLE;
        instantSellHighlightColor = InventoryConfig.INSTANT_SELL_HIGHLIGHT_COLOR;
        orderStatusHighlightToggle = InventoryConfig.ORDER_STATUS_HIGHLIGHT_TOGGLE;
        orderStatusHighlightStyle = InventoryConfig.ORDER_STATUS_HIGHLIGHT_STYLE;
        orderStatusSettledColor = InventoryConfig.ORDER_STATUS_HIGHLIGHT_SETTLED_COLOR;
        orderStatusCompetitiveColor = InventoryConfig.ORDER_STATUS_HIGHLIGHT_COMPETITIVE_COLOR;
        orderStatusMatchedColor = InventoryConfig.ORDER_STATUS_HIGHLIGHT_MATCHED_COLOR;
        orderStatusOutbidColor = InventoryConfig.ORDER_STATUS_HIGHLIGHT_OUTBID_COLOR;
        orderStatusSelfOutbid = InventoryConfig.ORDER_STATUS_SELF_OUTBID_TOGGLE;
        orderCoopHighlightToggle = InventoryConfig.ORDER_COOP_HIGHLIGHT_TOGGLE;
        orderCoopHighlightStyle = InventoryConfig.ORDER_COOP_HIGHLIGHT_STYLE;
        orderCoopHighlightColor = InventoryConfig.ORDER_COOP_HIGHLIGHT_COLOR;
        restrictionsToggle = InventoryConfig.RestrictionRules.RESTRICTIONS_TOGGLE;
        enabledFeatures = InventoryConfig.RestrictionRules.RESTRICTIONS_ENABLED_FEATURES != null
                ? InventoryConfig.RestrictionRules.RESTRICTIONS_ENABLED_FEATURES.clone()
                : null;
        clicksOverride = InventoryConfig.RestrictionRules.RESTRICTIONS_CLICKS_OVERRIDE;
        numericRules = List.copyOf(InventoryConfig.RestrictionRules.RESTRICTIONS_NUMERIC_RULES);
        stringRules = List.copyOf(InventoryConfig.RestrictionRules.RESTRICTIONS_STRING_RULES);
        saved = true;
    }

    public @NotNull InventoryConfigFixture setInstantSellHighlightEnabled(boolean enabled) {
        InventoryConfig.INSTANT_SELL_HIGHLIGHT_TOGGLE = enabled;
        return this;
    }

    public @NotNull InventoryConfigFixture setInstantSellHighlightStyle(@NotNull SlotHighlight.HighlightStyle style) {
        InventoryConfig.INSTANT_SELL_HIGHLIGHT_STYLE = style;
        return this;
    }

    public @NotNull InventoryConfigFixture setInstantSellHighlightColor(int color) {
        InventoryConfig.INSTANT_SELL_HIGHLIGHT_COLOR = color;
        return this;
    }

    public @NotNull InventoryConfigFixture setOrderStatusHighlightEnabled(boolean enabled) {
        InventoryConfig.ORDER_STATUS_HIGHLIGHT_TOGGLE = enabled;
        return this;
    }

    public @NotNull InventoryConfigFixture setOrderStatusHighlightStyle(@NotNull SlotHighlight.HighlightStyle style) {
        InventoryConfig.ORDER_STATUS_HIGHLIGHT_STYLE = style;
        return this;
    }

    public @NotNull InventoryConfigFixture setOrderStatusSelfOutbid(boolean selfOutbid) {
        InventoryConfig.ORDER_STATUS_SELF_OUTBID_TOGGLE = selfOutbid;
        return this;
    }

    public @NotNull InventoryConfigFixture setOrderStatusColors(
            int settled,
            int competitive,
            int matched,
            int outbid
    ) {
        InventoryConfig.ORDER_STATUS_HIGHLIGHT_SETTLED_COLOR = settled;
        InventoryConfig.ORDER_STATUS_HIGHLIGHT_COMPETITIVE_COLOR = competitive;
        InventoryConfig.ORDER_STATUS_HIGHLIGHT_MATCHED_COLOR = matched;
        InventoryConfig.ORDER_STATUS_HIGHLIGHT_OUTBID_COLOR = outbid;
        return this;
    }

    public @NotNull InventoryConfigFixture setOrderCoopHighlightEnabled(boolean enabled) {
        InventoryConfig.ORDER_COOP_HIGHLIGHT_TOGGLE = enabled;
        return this;
    }

    public @NotNull InventoryConfigFixture setOrderCoopHighlightStyle(@NotNull SlotHighlight.HighlightStyle style) {
        InventoryConfig.ORDER_COOP_HIGHLIGHT_STYLE = style;
        return this;
    }

    public @NotNull InventoryConfigFixture setOrderCoopHighlightColor(int color) {
        InventoryConfig.ORDER_COOP_HIGHLIGHT_COLOR = color;
        return this;
    }

    public @NotNull InventoryConfigFixture setRestrictionsEnabled(boolean enabled) {
        InventoryConfig.RestrictionRules.RESTRICTIONS_TOGGLE = enabled;
        return this;
    }

    public @NotNull InventoryConfigFixture enableFeatures(@NotNull RestrictionFeature... features) {
        InventoryConfig.RestrictionRules.RESTRICTIONS_ENABLED_FEATURES = features.clone();
        return this;
    }

    public @NotNull InventoryConfigFixture setEnabledFeatures(@Nullable RestrictionFeature[] features) {
        InventoryConfig.RestrictionRules.RESTRICTIONS_ENABLED_FEATURES = features != null ? features.clone() : null;
        return this;
    }

    public @NotNull InventoryConfigFixture setClicksOverride(int clicksOverride) {
        InventoryConfig.RestrictionRules.RESTRICTIONS_CLICKS_OVERRIDE = clicksOverride;
        return this;
    }

    public @NotNull InventoryConfigFixture clearRules() {
        InventoryConfig.RestrictionRules.RESTRICTIONS_NUMERIC_RULES.clear();
        InventoryConfig.RestrictionRules.RESTRICTIONS_STRING_RULES.clear();
        return this;
    }

    public @NotNull InventoryConfigFixture setNumericRules(@NotNull DoubleRestrictionControl... rules) {
        InventoryConfig.RestrictionRules.RESTRICTIONS_NUMERIC_RULES.clear();
        InventoryConfig.RestrictionRules.RESTRICTIONS_NUMERIC_RULES.addAll(Arrays.asList(rules));
        return this;
    }

    public @NotNull InventoryConfigFixture setStringRules(@NotNull StringRestrictionControl... rules) {
        InventoryConfig.RestrictionRules.RESTRICTIONS_STRING_RULES.clear();
        InventoryConfig.RestrictionRules.RESTRICTIONS_STRING_RULES.addAll(Arrays.asList(rules));
        return this;
    }

    public @NotNull InventoryConfigFixture addRule(@NotNull RestrictionControl<?> rule) {
        switch (rule) {
            case DoubleRestrictionControl numeric -> InventoryConfig.RestrictionRules.RESTRICTIONS_NUMERIC_RULES.add(numeric);
            case StringRestrictionControl string -> InventoryConfig.RestrictionRules.RESTRICTIONS_STRING_RULES.add(string);
            case CoopRestrictionControl _ -> throw new IllegalArgumentException(
                    "CoopRestrictionControl is runtime-synthesized and not stored in InventoryConfig");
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
        InventoryConfig.INSTANT_SELL_HIGHLIGHT_TOGGLE = instantSellHighlightToggle;
        InventoryConfig.INSTANT_SELL_HIGHLIGHT_STYLE = instantSellHighlightStyle;
        InventoryConfig.INSTANT_SELL_HIGHLIGHT_COLOR = instantSellHighlightColor;
        InventoryConfig.ORDER_STATUS_HIGHLIGHT_TOGGLE = orderStatusHighlightToggle;
        InventoryConfig.ORDER_STATUS_HIGHLIGHT_STYLE = orderStatusHighlightStyle;
        InventoryConfig.ORDER_STATUS_HIGHLIGHT_SETTLED_COLOR = orderStatusSettledColor;
        InventoryConfig.ORDER_STATUS_HIGHLIGHT_COMPETITIVE_COLOR = orderStatusCompetitiveColor;
        InventoryConfig.ORDER_STATUS_HIGHLIGHT_MATCHED_COLOR = orderStatusMatchedColor;
        InventoryConfig.ORDER_STATUS_HIGHLIGHT_OUTBID_COLOR = orderStatusOutbidColor;
        InventoryConfig.ORDER_STATUS_SELF_OUTBID_TOGGLE = orderStatusSelfOutbid;
        InventoryConfig.ORDER_COOP_HIGHLIGHT_TOGGLE = orderCoopHighlightToggle;
        InventoryConfig.ORDER_COOP_HIGHLIGHT_STYLE = orderCoopHighlightStyle;
        InventoryConfig.ORDER_COOP_HIGHLIGHT_COLOR = orderCoopHighlightColor;
        InventoryConfig.RestrictionRules.RESTRICTIONS_TOGGLE = restrictionsToggle;
        InventoryConfig.RestrictionRules.RESTRICTIONS_ENABLED_FEATURES = enabledFeatures != null
                ? enabledFeatures.clone()
                : null;
        InventoryConfig.RestrictionRules.RESTRICTIONS_CLICKS_OVERRIDE = clicksOverride;
        InventoryConfig.RestrictionRules.RESTRICTIONS_NUMERIC_RULES.clear();
        InventoryConfig.RestrictionRules.RESTRICTIONS_NUMERIC_RULES.addAll(numericRules);
        InventoryConfig.RestrictionRules.RESTRICTIONS_STRING_RULES.clear();
        InventoryConfig.RestrictionRules.RESTRICTIONS_STRING_RULES.addAll(stringRules);
    }
}
