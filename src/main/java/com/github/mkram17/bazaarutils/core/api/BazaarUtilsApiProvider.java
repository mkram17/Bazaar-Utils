package com.github.mkram17.bazaarutils.core.api;

import com.github.mkram17.bazaarutils.api.v1.BazaarUtilsAPI;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import org.jetbrains.annotations.NotNull;

import java.util.Map;
import java.util.Set;

/** Internal {@link java.util.ServiceLoader} implementation backing {@link BazaarUtilsAPI#getInstance()}. */
public final class BazaarUtilsApiProvider implements BazaarUtilsAPI {
    private static volatile boolean initialized;
    private static volatile Set<String> loadedExtensionModIds = Set.of();
    private static volatile Map<String, ExtensionStatus> extensionStatuses = Map.of();

    public BazaarUtilsApiProvider() {}

    static void markInitialized() {
        initialized = true;
    }

    static void recordExtensions(@NotNull Map<String, ExtensionStatus> statuses) {
        ImmutableMap<String, ExtensionStatus> immutableStatuses = ImmutableMap.copyOf(statuses);
        ImmutableSet.Builder<String> loadedModIds = ImmutableSet.builder();
        for (ExtensionStatus status : immutableStatuses.values()) {
            if (status instanceof ExtensionStatus.Loaded loaded) {
                loadedModIds.add(loaded.modId());
            }
        }

        extensionStatuses = immutableStatuses;
        loadedExtensionModIds = loadedModIds.build();
    }

    public static @NotNull Map<String, ExtensionStatus> extensionStatuses() {
        return extensionStatuses;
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
