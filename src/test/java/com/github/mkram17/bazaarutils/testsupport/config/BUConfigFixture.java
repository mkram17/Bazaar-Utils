package com.github.mkram17.bazaarutils.testsupport.config;

import com.github.mkram17.bazaarutils.config.BUConfig;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ModifyIndicator;
import com.github.mkram17.bazaarutils.utils.update.UpdateChannel;

import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Dual-mode fixture snapshotting and restoring global {@link BUConfig} settings.
 *
 * <p>Do not combine {@link #setModifyIndicator(ModifyIndicator)} with
 * {@code DebugTooltipFixture.setModifyIndicator(ModifyIndicator)} in the same test, as both
 * fixtures snapshot and restore {@link BUConfig#MODIFY_INDICATOR}.
 */
public final class BUConfigFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private boolean prevAdvancedMode;
    private boolean prevDeveloperMode;
    private boolean prevAutomaticUpdates;
    private UpdateChannel prevUpdateChannel;
    private ModifyIndicator prevModifyIndicator;
    private int prevActivityRetentionDays;
    private boolean captured;

    public BUConfigFixture() {
        this(true);
    }

    private BUConfigFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull BUConfigFixture extension() {
        return new BUConfigFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (captured) return;

        this.prevAdvancedMode = BUConfig.ADVANCED_CONFIGURATION_TOGGLE.get();
        this.prevDeveloperMode = BUConfig.DEVELOPER_MODE_TOGGLE.get();
        this.prevAutomaticUpdates = BUConfig.AUTOMATIC_UPDATES_TOGGLE;
        this.prevUpdateChannel = BUConfig.UPDATE_CHANNEL;
        this.prevModifyIndicator = BUConfig.MODIFY_INDICATOR;
        this.prevActivityRetentionDays = BUConfig.ACTIVITY_RETENTION_DAYS;
        this.captured = true;
    }

    public @NotNull BUConfigFixture setAdvancedMode(boolean enabled) {
        BUConfig.ADVANCED_CONFIGURATION_TOGGLE.accept(enabled);
        return this;
    }

    public @NotNull BUConfigFixture setDeveloperMode(boolean enabled) {
        BUConfig.DEVELOPER_MODE_TOGGLE.accept(enabled);
        return this;
    }

    public @NotNull BUConfigFixture setAutomaticUpdates(boolean enabled) {
        BUConfig.AUTOMATIC_UPDATES_TOGGLE = enabled;
        return this;
    }

    public @NotNull BUConfigFixture setUpdateChannel(@NotNull UpdateChannel channel) {
        BUConfig.UPDATE_CHANNEL = channel;
        return this;
    }

    public @NotNull BUConfigFixture setModifyIndicator(@NotNull ModifyIndicator indicator) {
        BUConfig.MODIFY_INDICATOR = indicator;
        return this;
    }

    public @NotNull BUConfigFixture setActivityRetentionDays(int days) {
        BUConfig.ACTIVITY_RETENTION_DAYS = days;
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
        if (!captured) return;

        captured = false;
        BUConfig.ADVANCED_CONFIGURATION_TOGGLE.accept(prevAdvancedMode);
        BUConfig.DEVELOPER_MODE_TOGGLE.accept(prevDeveloperMode);
        BUConfig.AUTOMATIC_UPDATES_TOGGLE = prevAutomaticUpdates;
        BUConfig.UPDATE_CHANNEL = prevUpdateChannel;
        BUConfig.MODIFY_INDICATOR = prevModifyIndicator;
        BUConfig.ACTIVITY_RETENTION_DAYS = prevActivityRetentionDays;
    }
}
