package com.github.mkram17.bazaarutils.testsupport.data.bazaar.conversions;

import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversions;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversionsTestBridge;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Snapshots and restores the global {@link BazaarConversions} lookup cache around each test so
 * seeded product mappings never leak across test classes.
 */
public final class BazaarConversionsFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private @Nullable Map<String, String> snapshot;
    private @NotNull Map<String, String> current = new LinkedHashMap<>();
    private boolean active;

    public BazaarConversionsFixture() {
        this(true);
    }

    private BazaarConversionsFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull BazaarConversionsFixture extension() {
        return new BazaarConversionsFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (active) return;
        snapshot = BazaarConversions.isLoaded()
                ? new LinkedHashMap<>(BazaarConversions.getProductIdToNameCache())
                : Map.of();
        current = new LinkedHashMap<>(snapshot);
        active = true;
    }

    public @NotNull BazaarConversionsFixture seedDefaults() {
        return seedDefaults(Map.of());
    }

    public @NotNull BazaarConversionsFixture seedDefaults(@NotNull Map<String, String> extras) {
        ensureStarted();
        BazaarConversionsTestBridge.seedDefaults(extras);
        current = new LinkedHashMap<>(BazaarConversions.getProductIdToNameCache());

        return this;
    }

    public @NotNull BazaarConversionsFixture seed(@NotNull String productId, @NotNull String displayName) {
        ensureStarted();
        current.put(productId, displayName);
        BazaarConversionsTestBridge.load(current);

        return this;
    }

    public @NotNull BazaarConversionsFixture load(@NotNull Map<String, String> idToDisplayName) {
        ensureStarted();
        current = new LinkedHashMap<>(idToDisplayName);
        BazaarConversionsTestBridge.load(current);

        return this;
    }

    public @NotNull BazaarConversionsFixture clear() {
        ensureStarted();
        current.clear();
        BazaarConversionsTestBridge.load(Map.of());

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
        if (!active) return;

        Map<String, String> toRestore = snapshot != null ? snapshot : Map.of();
        snapshot = null;
        current = new LinkedHashMap<>();
        active = false;
        BazaarConversionsTestBridge.load(toRestore);
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private void ensureStarted() {
        if (!active) {
            throw new IllegalStateException("BazaarConversionsFixture is not started");
        }
    }
}
