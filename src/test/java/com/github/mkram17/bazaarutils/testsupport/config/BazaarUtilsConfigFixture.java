package com.github.mkram17.bazaarutils.testsupport.config;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.config.BazaarUtilsConfig;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ModifyIndicator;
import com.github.mkram17.bazaarutils.utils.update.UpdateChannel;

import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.Mockito;

/**
 * Dual-mode fixture snapshotting and restoring global {@link BazaarUtilsConfig} settings.
 *
 * <p>Do not combine {@link #setModifyIndicator(ModifyIndicator)} with
 * {@code DebugTooltipFixture.setModifyIndicator(ModifyIndicator)} in the same test, as both
 * fixtures snapshot and restore {@link BazaarUtilsConfig#MODIFY_INDICATOR}.
 */
public final class BazaarUtilsConfigFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private boolean prevAdvancedMode;
    private boolean prevDeveloperMode;
    private boolean prevAutomaticUpdates;
    private UpdateChannel prevUpdateChannel;
    private ModifyIndicator prevModifyIndicator;
    private int prevActivityRetentionDays;
    private boolean captured;

    public BazaarUtilsConfigFixture() {
        this(true);
    }

    private BazaarUtilsConfigFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull BazaarUtilsConfigFixture extension() {
        return new BazaarUtilsConfigFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (captured) return;

        this.prevAdvancedMode = BazaarUtilsConfig.ADVANCED_CONFIGURATION_TOGGLE.get();
        this.prevDeveloperMode = BazaarUtilsConfig.DEVELOPER_MODE_TOGGLE.get();
        this.prevAutomaticUpdates = BazaarUtilsConfig.AUTOMATIC_UPDATES_TOGGLE.get();
        this.prevUpdateChannel = BazaarUtilsConfig.UPDATE_CHANNEL;
        this.prevModifyIndicator = BazaarUtilsConfig.MODIFY_INDICATOR;
        this.prevActivityRetentionDays = BazaarUtilsConfig.ACTIVITY_RETENTION_DAYS;
        this.captured = true;
    }

    public @NotNull BazaarUtilsConfigFixture setAdvancedMode(boolean enabled) {
        BazaarUtilsConfig.ADVANCED_CONFIGURATION_TOGGLE.accept(enabled);
        return this;
    }

    public @NotNull BazaarUtilsConfigFixture setDeveloperMode(boolean enabled) {
        BazaarUtilsConfig.DEVELOPER_MODE_TOGGLE.accept(enabled);
        return this;
    }

    public @NotNull BazaarUtilsConfigFixture setAutomaticUpdates(boolean enabled) {
        BazaarUtilsConfig.AUTOMATIC_UPDATES_TOGGLE.accept(enabled);
        return this;
    }

    public @NotNull BazaarUtilsConfigFixture setUpdateChannel(@NotNull UpdateChannel channel) {
        BazaarUtilsConfig.UPDATE_CHANNEL = channel;
        return this;
    }

    public @NotNull BazaarUtilsConfigFixture setModifyIndicator(@NotNull ModifyIndicator indicator) {
        BazaarUtilsConfig.MODIFY_INDICATOR = indicator;
        return this;
    }

    public @NotNull BazaarUtilsConfigFixture setActivityRetentionDays(int days) {
        BazaarUtilsConfig.ACTIVITY_RETENTION_DAYS = days;
        return this;
    }

    /**
     * Clears recorded Mockito invocations on {@link BazaarUtils#CONFIG} when it is a mock.
     * Call explicitly in tests running with {@code FabricRuntimeFixture}; {@link #start()} and
     * {@link #close()} do not access {@link BazaarUtils#CONFIG} so pure unit tests stay isolated
     * from {@code BazaarUtils.<clinit>}.
     */
    public @NotNull BazaarUtilsConfigFixture clearConfigInvocations() {
        if (Mockito.mockingDetails(BazaarUtils.CONFIG).isMock()) {
            Mockito.clearInvocations(BazaarUtils.CONFIG);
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
        if (!captured) return;

        captured = false;
        BazaarUtilsConfig.ADVANCED_CONFIGURATION_TOGGLE.accept(prevAdvancedMode);
        BazaarUtilsConfig.DEVELOPER_MODE_TOGGLE.accept(prevDeveloperMode);
        BazaarUtilsConfig.AUTOMATIC_UPDATES_TOGGLE.accept(prevAutomaticUpdates);
        BazaarUtilsConfig.UPDATE_CHANNEL = prevUpdateChannel;
        BazaarUtilsConfig.MODIFY_INDICATOR = prevModifyIndicator;
        BazaarUtilsConfig.ACTIVITY_RETENTION_DAYS = prevActivityRetentionDays;
    }
}
