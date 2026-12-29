package com.github.mkram17.bazaarutils.core.compat;

import com.github.mkram17.bazaarutils.utils.FabricEnvironment;
import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableMap;
import net.fabricmc.loader.api.Version;
import org.jetbrains.annotations.NotNull;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.function.Function;

/**
 * Discovers {@link CompatEntry} implementations via {@link ServiceLoader} without
 * referencing optional-mod bytecode outside {@code compat/<mod>/}.
 */
@BazaarUtilsModule
public final class CompatRegistry implements OnModuleInit {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(CompatRegistry.class);

    private static final Comparator<CompatEntry<?>> ENTRY_ORDER = Comparator
            .<CompatEntry<?>>comparingInt(CompatEntry::priority)
            .thenComparing(CompatEntry::modId)
            .thenComparing(CompatEntry::implementationName);

    private final Function<String, Optional<Version>> versionLookup;
    private final Iterable<CompatEntry<?>> preloadedEntries;
    private ImmutableListMultimap<Class<?>, Object> activeByService = ImmutableListMultimap.of();
    private ImmutableMap<String, CompatStatus> statuses = ImmutableMap.of();

    public CompatRegistry() {
        this.preloadedEntries = null;
        this.versionLookup = modId -> FabricEnvironment.getMod(modId).version();
    }

    CompatRegistry(
            @NotNull Iterable<CompatEntry<?>> discoveredEntries,
            @NotNull Function<String, Optional<Version>> versionLookup
    ) {
        this.preloadedEntries = discoveredEntries;
        this.versionLookup = versionLookup;
        onModuleInit();
    }

    @Override
    public void onModuleInit() {
        Iterable<CompatEntry<?>> discoveredEntries = preloadedEntries != null ? preloadedEntries : loadServiceEntries();
        ImmutableListMultimap.Builder<Class<?>, Object> activeBuilder = ImmutableListMultimap.builder();
        ImmutableMap.Builder<String, CompatStatus> statusBuilder = ImmutableMap.builder();

        List<CompatEntry<?>> sorted = ImmutableList.sortedCopyOf(ENTRY_ORDER, discoveredEntries);
        for (CompatEntry<?> entry : sorted) {
            String statusKey = entry.modId() + "/" + simpleName(entry.implementationName());
            Optional<Version> detectedOpt = versionLookup.apply(entry.modId());

            if (detectedOpt.isEmpty()) {
                statusBuilder.put(statusKey, new CompatStatus.ModAbsent(entry.modId()));
                continue;
            }

            Version detected = detectedOpt.get();
            if (!entry.versionRange().test(detected)) {
                statusBuilder.put(statusKey, new CompatStatus.VersionMismatch(entry.modId(), detected, entry.versionRange()));
                LOG.warn("Skipping compat {} for {} {}: does not satisfy {}",
                        entry.implementationName(), entry.modId(), detected.getFriendlyString(), entry.versionRange());
                continue;
            }

            try {
                Object instance = entry.factory().create();
                activeBuilder.put(entry.type(), instance);
                statusBuilder.put(statusKey, new CompatStatus.Active(entry.modId(), detected));
                LOG.info("Activated compat {} for {} {}",
                        entry.implementationName(), entry.modId(), detected.getFriendlyString());
            } catch (LinkageError | RuntimeException failure) {
                String reason = failure.getClass().getSimpleName()
                        + (failure.getMessage() != null ? ": " + failure.getMessage() : "");
                statusBuilder.put(statusKey, new CompatStatus.Failed(entry.modId(), reason));
                LOG.warn("Failed to activate compat {} for {}: {}",
                        entry.implementationName(), entry.modId(), reason, failure);
            }
        }

        this.activeByService = activeBuilder.build();
        this.statuses = statusBuilder.buildKeepingLast();
    }

    public <S> @NotNull Optional<S> get(@NotNull Class<S> serviceType) {
        List<Object> providers = activeByService.get(serviceType);
        if (providers.isEmpty()) {
            return Optional.empty();
        }

        return Optional.of(serviceType.cast(providers.getFirst()));
    }

    public <S> @NotNull List<S> all(@NotNull Class<S> serviceType) {
        List<Object> providers = activeByService.get(serviceType);
        if (providers.isEmpty()) {
            return List.of();
        }

        ImmutableList.Builder<S> result = ImmutableList.builderWithExpectedSize(providers.size());
        for (Object provider : providers) {
            result.add(serviceType.cast(provider));
        }

        return result.build();
    }

    public @NotNull Map<String, CompatStatus> statuses() {
        return statuses;
    }

    private static @NotNull String simpleName(@NotNull String implementationName) {
        int lastDot = implementationName.lastIndexOf('.');
        return lastDot >= 0 ? implementationName.substring(lastDot + 1) : implementationName;
    }

    @SuppressWarnings("rawtypes")
    private static @NotNull List<CompatEntry<?>> loadServiceEntries() {
        ImmutableList.Builder<CompatEntry<?>> builder = ImmutableList.builder();
        try {
            ServiceLoader<CompatEntry> loader = ServiceLoader.load(CompatEntry.class, CompatRegistry.class.getClassLoader());
            for (var iterator = loader.iterator(); iterator.hasNext(); ) {
                try {
                    builder.add((CompatEntry<?>) iterator.next());
                } catch (ServiceConfigurationError | LinkageError failure) {
                    LOG.warn("Failed to load a CompatEntry service provider", failure);
                }
            }
        } catch (ServiceConfigurationError failure) {
            LOG.warn("Failed to initialize CompatEntry ServiceLoader", failure);
        }

        return builder.build();
    }
}
