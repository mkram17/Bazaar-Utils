package com.github.mkram17.bazaarutils.core.api;

import com.github.mkram17.bazaarutils.api.v1.BazaarUtilsAPI;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import org.jetbrains.annotations.NotNull;

import java.util.Map;
import java.util.Set;

/** Internal {@link java.util.ServiceLoader} implementation backing {@link BazaarUtilsAPI#getInstance()}. */
public final class BazaarUtilsApiProvider implements BazaarUtilsAPI {
    static final State GLOBAL = new State();

    private final @NotNull State state;

    public BazaarUtilsApiProvider() {
        this(GLOBAL);
    }

    BazaarUtilsApiProvider(@NotNull State state) {
        this.state = state;
    }

    static void markInitialized() {
        GLOBAL.markInitialized();
    }

    static void recordExtensions(@NotNull Map<String, ExtensionStatus> statuses) {
        GLOBAL.recordExtensions(statuses);
    }

    public static @NotNull Map<String, ExtensionStatus> extensionStatuses() {
        return GLOBAL.extensionStatuses();
    }

    @Override
    public int apiVersion() {
        return BazaarUtilsAPI.API_VERSION;
    }

    @Override
    public boolean isInitialized() {
        return state.isInitialized();
    }

    @Override
    public @NotNull Set<String> loadedExtensionModIds() {
        return state.loadedExtensionModIds();
    }

    static final class State {
        private volatile boolean initialized;
        private volatile Set<String> loadedExtensionModIds = Set.of();
        private volatile Map<String, ExtensionStatus> extensionStatuses = Map.of();

        void markInitialized() {
            initialized = true;
        }

        void recordExtensions(@NotNull Map<String, ExtensionStatus> statuses) {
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

        boolean isInitialized() {
            return initialized;
        }

        @NotNull Set<String> loadedExtensionModIds() {
            return loadedExtensionModIds;
        }

        @NotNull Map<String, ExtensionStatus> extensionStatuses() {
            return extensionStatuses;
        }
    }
}
