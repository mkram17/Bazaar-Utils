package com.github.mkram17.bazaarutils.testsupport.config;

import com.github.mkram17.bazaarutils.config.BUConfig;
import com.github.mkram17.bazaarutils.config.hidden.MetadataConfig;
import com.github.mkram17.bazaarutils.utils.update.UpdateChannel;
import com.github.mkram17.bazaarutils.utils.update.UpdateManager;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugToggle;

/**
 * Dual-mode fixture snapshotting and restoring {@code BUConfig} update fields,
 * {@link MetadataConfig} version tracking fields, and {@link UpdateManager.Debug} overrides.
 */
public final class UpdateConfigFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private boolean prevAutoUpdates;
    private UpdateChannel prevChannel;
    private String prevModVersion;
    private String prevUpdateNotes;
    private boolean prevSignificantUpgrade;
    private boolean captured;

    public UpdateConfigFixture() {
        this(true);
    }

    private UpdateConfigFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull UpdateConfigFixture extension() {
        return new UpdateConfigFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (captured) {
            return;
        }
        this.prevAutoUpdates = BUConfig.AUTOMATIC_UPDATES_TOGGLE;
        this.prevChannel = BUConfig.UPDATE_CHANNEL;
        this.prevModVersion = MetadataConfig.MOD_VERSION;
        this.prevUpdateNotes = MetadataConfig.UPDATE_NOTES;
        this.prevSignificantUpgrade = MetadataConfig.SIGNIFICANT_VERSION_UPGRADE;
        this.captured = true;
        resetDebugOverrides();
    }

    public void resetDebugOverrides() {
        UpdateManager.Debug.SOURCE_OVERRIDE.reset();
        UpdateManager.Debug.CHANNEL_OVERRIDE.reset();
        setToggle(UpdateManager.Debug.ALWAYS_OUTDATED, false);
        setToggle(UpdateManager.Debug.ALLOW_IN_DEV, false);
        setToggle(UpdateManager.Debug.DRY_RUN_INSTALL, false);
    }

    public static void setToggle(@NotNull DebugToggle toggle, boolean enabled) {
        if (toggle.get() != enabled) {
            toggle.toggle();
        }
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
        if (!captured) {
            return;
        }
        captured = false;
        BUConfig.AUTOMATIC_UPDATES_TOGGLE = prevAutoUpdates;
        BUConfig.UPDATE_CHANNEL = prevChannel;
        MetadataConfig.MOD_VERSION = prevModVersion;
        MetadataConfig.UPDATE_NOTES = prevUpdateNotes;
        MetadataConfig.SIGNIFICANT_VERSION_UPGRADE = prevSignificantUpgrade;
        resetDebugOverrides();
    }
}
