package com.github.mkram17.bazaarutils.core.api;

import com.github.mkram17.bazaarutils.api.BazaarUtilsAPI;
import com.google.common.collect.ImmutableSet;
import org.jetbrains.annotations.NotNull;

import java.util.Set;

/** Internal {@link java.util.ServiceLoader} implementation backing {@link BazaarUtilsAPI#getInstance()}. */
public final class BazaarUtilsApiProvider implements BazaarUtilsAPI.Provider, BazaarUtilsAPI {
    private static final BazaarUtilsApiProvider INSTANCE = new BazaarUtilsApiProvider();

    private static volatile boolean initialized;
    private static volatile Set<String> loadedExtensionModIds = Set.of();

    public static void markInitialized() {
        initialized = true;
    }

    public static void recordLoadedExtensions(@NotNull Set<String> modIds) {
        loadedExtensionModIds = ImmutableSet.copyOf(modIds);
    }

    @Override
    public @NotNull BazaarUtilsAPI get() {
        return INSTANCE;
    }

    @Override
    public int apiVersion() {
        return BazaarUtilsAPI.API_VERSION;
    }

    @Override
    public boolean isInitialized() {
        return initialized;
    }

    @Override
    public @NotNull Set<String> loadedExtensionModIds() {
        return loadedExtensionModIds;
    }
}
