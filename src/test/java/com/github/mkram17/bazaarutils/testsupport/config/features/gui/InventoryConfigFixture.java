package com.github.mkram17.bazaarutils.testsupport.config.features.gui;

import com.github.mkram17.bazaarutils.config.features.gui.InventoryConfig;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.RestrictionTarget;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.DoubleRestrictionControl;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.RestrictionControl;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.StringRestrictionControl;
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
    private boolean restrictionsToggle;
    private @Nullable RestrictionTarget[] enabledFeatures;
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
        restrictionsToggle = InventoryConfig.RestrictionRules.RESTRICTIONS_TOGGLE;
        enabledFeatures = InventoryConfig.RestrictionRules.RESTRICTIONS_ENABLED_FEATURES != null
                ? InventoryConfig.RestrictionRules.RESTRICTIONS_ENABLED_FEATURES.clone()
                : null;
        clicksOverride = InventoryConfig.RestrictionRules.RESTRICTIONS_CLICKS_OVERRIDE;
        numericRules = List.copyOf(InventoryConfig.RestrictionRules.RESTRICTIONS_NUMERIC_RULES);
        stringRules = List.copyOf(InventoryConfig.RestrictionRules.RESTRICTIONS_STRING_RULES);
        saved = true;
    }

    public @NotNull InventoryConfigFixture setRestrictionsEnabled(boolean enabled) {
        InventoryConfig.RestrictionRules.RESTRICTIONS_TOGGLE = enabled;
        return this;
    }

    public @NotNull InventoryConfigFixture enableTargets(@NotNull RestrictionTarget... targets) {
        InventoryConfig.RestrictionRules.RESTRICTIONS_ENABLED_FEATURES = targets.clone();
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
