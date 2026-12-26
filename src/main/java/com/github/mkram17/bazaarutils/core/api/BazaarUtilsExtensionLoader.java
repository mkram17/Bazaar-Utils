package com.github.mkram17.bazaarutils.core.api;

import com.github.mkram17.bazaarutils.api.BazaarExtensionContext;
import com.github.mkram17.bazaarutils.api.BazaarUtilsExtension;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.lifecycle.OnClientStarted;
import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.core.module.InitPhase;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.entrypoint.EntrypointContainer;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Discovers and initializes {@code "bazaarutils:v1"} Fabric extension entrypoints
 * in deterministic {@code (priority, modId, className)} order.
 */
@BazaarUtilsModule(phase = InitPhase.LATE_INIT, priority = Priority.LAST)
public final class BazaarUtilsExtensionLoader implements OnModuleInit, OnClientStarted {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(BazaarUtilsExtensionLoader.class);

    private static final Comparator<LoadedExtension> EXTENSION_ORDER = Comparator
            .comparingInt(LoadedExtension::priority)
            .thenComparing(LoadedExtension::modId)
            .thenComparing(loaded -> loaded.extension().getClass().getName());

    private final List<Runnable> clientReadyCallbacks = new ArrayList<>();
    private volatile boolean clientStarted;

    @Override
    public void onModuleInit() {
        List<EntrypointContainer<BazaarUtilsExtension>> containers =
                FabricLoader.getInstance().getEntrypointContainers(
                        BazaarUtilsExtension.ENTRYPOINT_KEY,
                        BazaarUtilsExtension.class
                );

        List<LoadedExtension> resolved = new ArrayList<>(containers.size());
        for (EntrypointContainer<BazaarUtilsExtension> container : containers) {
            String modId = container.getProvider().getMetadata().getId();
            try {
                BazaarUtilsExtension extension = container.getEntrypoint();
                resolved.add(new LoadedExtension(modId, extension, extension.priority()));
            } catch (LinkageError | RuntimeException failure) {
                LOG.error("Extension '{}' failed to instantiate", modId, failure);
            }
        }

        resolved.sort(EXTENSION_ORDER);

        Set<String> loadedModIds = new LinkedHashSet<>();
        for (LoadedExtension entry : resolved) {
            List<Runnable> stagedCallbacks = new ArrayList<>();
            AtomicReference<RegistrationState> state = new AtomicReference<>(RegistrationState.OPEN);
            BazaarExtensionContext context = createContext(entry.modId(), stagedCallbacks, state);

            try {
                entry.extension().onRegister(context);
                List<Runnable> immediateCallbacks = List.of();
                synchronized (clientReadyCallbacks) {
                    state.set(RegistrationState.COMMITTED);
                    if (clientStarted) {
                        immediateCallbacks = List.copyOf(stagedCallbacks);
                    } else {
                        clientReadyCallbacks.addAll(stagedCallbacks);
                    }
                    stagedCallbacks.clear();
                }
                if (!immediateCallbacks.isEmpty()) {
                    runCallbacks(immediateCallbacks);
                }

                loadedModIds.add(entry.modId());
                LOG.info("Loaded extension '{}' ({})", entry.modId(), entry.extension().getClass().getName());
            } catch (LinkageError | RuntimeException failure) {
                synchronized (clientReadyCallbacks) {
                    state.set(RegistrationState.FAILED);
                    stagedCallbacks.clear();
                }
                LOG.error("Extension '{}' ({}) failed during onRegister",
                        entry.modId(), entry.extension().getClass().getName(), failure);
            }
        }

        BazaarUtilsApiProvider.recordLoadedExtensions(loadedModIds);
        BazaarUtilsApiProvider.markInitialized();
    }

    @Override
    public void onClientStarted(@NotNull Minecraft client) {
        List<Runnable> toRun;
        synchronized (clientReadyCallbacks) {
            clientStarted = true;
            toRun = List.copyOf(clientReadyCallbacks);
            clientReadyCallbacks.clear();
        }

        runCallbacks(toRun);
    }

    private static void runCallbacks(@NotNull List<Runnable> callbacks) {
        for (Runnable callback : callbacks) {
            try {
                callback.run();
            } catch (LinkageError | RuntimeException failure) {
                LOG.error("Extension onClientReady callback failed", failure);
            }
        }
    }

    private @NotNull BazaarExtensionContext createContext(
            @NotNull String modId,
            @NotNull List<Runnable> stagedCallbacks,
            @NotNull AtomicReference<RegistrationState> state
    ) {
        return new BazaarExtensionContext() {
            @Override
            public String modId() {
                return modId;
            }

            @Override
            public String qualifyId(String path) {
                return Identifier.fromNamespaceAndPath(modId, path).toString();
            }

            @Override
            public void onClientReady(Runnable callback) {
                Objects.requireNonNull(callback, "callback");
                boolean runImmediately = false;
                synchronized (clientReadyCallbacks) {
                    switch (state.get()) {
                        case OPEN -> stagedCallbacks.add(callback);
                        case FAILED -> throw new IllegalStateException(
                                "Cannot register onClientReady callback after extension '" + modId + "' failed registration");
                        case COMMITTED -> {
                            if (clientStarted) {
                                runImmediately = true;
                            } else {
                                clientReadyCallbacks.add(callback);
                            }
                        }
                    }
                }
                if (runImmediately) {
                    runCallbacks(List.of(callback));
                }
            }
        };
    }

    private enum RegistrationState {
        OPEN,
        COMMITTED,
        FAILED
    }

    private record LoadedExtension(
            @NotNull String modId,
            @NotNull BazaarUtilsExtension extension,
            int priority
    ) {}
}
