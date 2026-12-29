package com.github.mkram17.bazaarutils.core.api;

import com.github.mkram17.bazaarutils.api.v1.BazaarUtilsExtension;
import com.github.mkram17.bazaarutils.api.v1.BazaarUtilsExtensionContext;
import com.github.mkram17.bazaarutils.utils.FabricEnvironment;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.lifecycle.OnClientStarted;
import com.github.mkram17.bazaarutils.core.lifecycle.OnClientStopping;
import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.core.module.InitPhase;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import net.fabricmc.loader.api.entrypoint.EntrypointContainer;
import net.minecraft.IdentifierException;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/**
 * Discovers and initializes {@code "bazaarutils:v1"} Fabric extension entrypoints
 * in deterministic {@code (priority, modId, className)} order.
 */
@BazaarUtilsModule(phase = InitPhase.LATE_INIT, priority = Priority.LAST)
public final class BazaarUtilsExtensionLoader implements OnModuleInit, OnClientStarted, OnClientStopping {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(BazaarUtilsExtensionLoader.class);

    private static final Comparator<LoadedExtension> EXTENSION_ORDER = Comparator
            .comparingInt(LoadedExtension::priority)
            .thenComparing(LoadedExtension::modId)
            .thenComparing(loaded -> loaded.extension().getClass().getName());

    private final @NotNull BazaarUtilsApiProvider.State apiState;
    private final Object callbackLock = new Object();
    private final List<Runnable> clientReadyCallbacks = new ArrayList<>();
    private final List<Runnable> clientStoppingCallbacks = new ArrayList<>();
    private volatile boolean clientStarted;
    private volatile boolean clientStopping;

    public BazaarUtilsExtensionLoader() {
        this(BazaarUtilsApiProvider.GLOBAL);
    }

    BazaarUtilsExtensionLoader(@NotNull BazaarUtilsApiProvider.State apiState) {
        this.apiState = apiState;
    }

    @Override
    public void onModuleInit() {
        List<EntrypointContainer<BazaarUtilsExtension>> containers =
                FabricEnvironment.getEntrypoints(
                        BazaarUtilsExtension.ENTRYPOINT_KEY,
                        BazaarUtilsExtension.class
                );

        Map<String, ExtensionStatus> statuses = new LinkedHashMap<>();
        List<LoadedExtension> resolved = new ArrayList<>(containers.size());
        for (EntrypointContainer<BazaarUtilsExtension> container : containers) {
            String modId = container.getProvider().getMetadata().getId();
            try {
                BazaarUtilsExtension extension = container.getEntrypoint();
                resolved.add(new LoadedExtension(modId, extension, extension.priority()));
            } catch (LinkageError | RuntimeException failure) {
                String statusKey = uniqueStatusKey(statuses, modId, "<entrypoint>");
                statuses.put(statusKey, new ExtensionStatus.Failed(modId, "instantiate", formatReason(failure)));
                LOG.error("Extension '{}' failed to instantiate", modId, failure);
            }
        }

        resolved.sort(EXTENSION_ORDER);

        for (LoadedExtension entry : resolved) {
            List<Runnable> stagedReadyCallbacks = new ArrayList<>();
            List<Runnable> stagedStoppingCallbacks = new ArrayList<>();
            AtomicReference<RegistrationState> state = new AtomicReference<>(RegistrationState.OPEN);
            BazaarUtilsExtensionContext context = createContext(
                    entry.modId(),
                    stagedReadyCallbacks,
                    stagedStoppingCallbacks,
                    state
            );

            String className = entry.extension().getClass().getName();
            String statusKey = uniqueStatusKey(statuses, entry.modId(), simpleClassName(className));

            try {
                entry.extension().onRegister(context);
                List<Runnable> immediateReadyCallbacks = List.of();
                List<Runnable> immediateStoppingCallbacks = List.of();
                synchronized (callbackLock) {
                    state.set(RegistrationState.COMMITTED);
                    if (clientStarted) {
                        immediateReadyCallbacks = List.copyOf(stagedReadyCallbacks);
                    } else {
                        clientReadyCallbacks.addAll(stagedReadyCallbacks);
                    }
                    if (clientStopping) {
                        immediateStoppingCallbacks = List.copyOf(stagedStoppingCallbacks).reversed();
                    } else {
                        clientStoppingCallbacks.addAll(stagedStoppingCallbacks);
                    }
                    stagedReadyCallbacks.clear();
                    stagedStoppingCallbacks.clear();
                }

                if (!immediateReadyCallbacks.isEmpty()) {
                    runCallbacks(immediateReadyCallbacks, "onClientReady");
                }
                if (!immediateStoppingCallbacks.isEmpty()) {
                    runCallbacks(immediateStoppingCallbacks, "onClientStopping");
                }

                statuses.put(statusKey, new ExtensionStatus.Loaded(entry.modId(), className));
                LOG.info("Loaded extension '{}' ({})", entry.modId(), className);
            } catch (LinkageError | RuntimeException failure) {
                synchronized (callbackLock) {
                    state.set(RegistrationState.FAILED);
                    stagedReadyCallbacks.clear();
                    stagedStoppingCallbacks.clear();
                }
                statuses.put(statusKey, new ExtensionStatus.Failed(entry.modId(), "register", formatReason(failure)));
                LOG.error("Extension '{}' ({}) failed during onRegister", entry.modId(), className, failure);
            }
        }

        apiState.recordExtensions(statuses);
        apiState.markInitialized();
    }

    @Override
    public void onClientStarted(@NotNull Minecraft client) {
        List<Runnable> toRun;
        synchronized (callbackLock) {
            clientStarted = true;
            toRun = List.copyOf(clientReadyCallbacks);
            clientReadyCallbacks.clear();
        }

        runCallbacks(toRun, "onClientReady");
    }

    @Override
    public void onClientStopping(@NotNull Minecraft client) {
        List<Runnable> toRun;
        synchronized (callbackLock) {
            clientStopping = true;
            toRun = List.copyOf(clientStoppingCallbacks).reversed();
            clientStoppingCallbacks.clear();
        }

        runCallbacks(toRun, "onClientStopping");
    }

    private static void runCallbacks(@NotNull List<Runnable> callbacks, @NotNull String hookName) {
        for (Runnable callback : callbacks) {
            try {
                callback.run();
            } catch (LinkageError | RuntimeException failure) {
                LOG.error("Extension {} callback failed", hookName, failure);
            }
        }
    }

    private static @NotNull String uniqueStatusKey(
            @NotNull Map<String, ExtensionStatus> statuses,
            @NotNull String modId,
            @NotNull String displayName
    ) {
        String baseKey = modId + "/" + displayName;
        if (!statuses.containsKey(baseKey)) {
            return baseKey;
        }

        int suffix = 2;
        while (statuses.containsKey(baseKey + "#" + suffix)) {
            suffix++;
        }

        return baseKey + "#" + suffix;
    }

    private static @NotNull String simpleClassName(@NotNull String className) {
        int lastDot = className.lastIndexOf('.');
        return lastDot >= 0 ? className.substring(lastDot + 1) : className;
    }

    private static @NotNull String formatReason(@NotNull Throwable failure) {
        return failure.getClass().getSimpleName()
                + (failure.getMessage() != null ? ": " + failure.getMessage() : "");
    }

    private @NotNull BazaarUtilsExtensionContext createContext(
            @NotNull String modId,
            @NotNull List<Runnable> stagedReadyCallbacks,
            @NotNull List<Runnable> stagedStoppingCallbacks,
            @NotNull AtomicReference<RegistrationState> state
    ) {
        return new BazaarUtilsExtensionContext() {
            @Override
            public String modId() {
                return modId;
            }

            @Override
            public String qualifyId(String path) {
                if (path == null || path.isEmpty()) {
                    throw new IllegalArgumentException("Identifier path must not be null or empty for mod '" + modId + "'");
                }

                try {
                    return Identifier.fromNamespaceAndPath(modId, path).toString();
                } catch (IdentifierException exception) {
                    throw new IllegalArgumentException(exception.getMessage(), exception);
                }
            }

            @Override
            public void onClientReady(Runnable callback) {
                registerCallback(callback, stagedReadyCallbacks, clientReadyCallbacks, () -> clientStarted, "onClientReady");
            }

            @Override
            public void onClientStopping(Runnable callback) {
                registerCallback(callback, stagedStoppingCallbacks, clientStoppingCallbacks, () -> clientStopping, "onClientStopping");
            }

            private void registerCallback(
                    Runnable callback,
                    List<Runnable> stagedCallbacks,
                    List<Runnable> globalCallbacks,
                    BooleanSupplier alreadyDispatched,
                    String hookName
            ) {
                Objects.requireNonNull(callback, "callback");
                boolean runImmediately = false;
                synchronized (callbackLock) {
                    switch (state.get()) {
                        case OPEN -> stagedCallbacks.add(callback);
                        case FAILED -> throw new IllegalStateException(
                                "Cannot register " + hookName + " callback after extension '" + modId + "' failed registration");
                        case COMMITTED -> {
                            if (alreadyDispatched.getAsBoolean()) {
                                runImmediately = true;
                            } else {
                                globalCallbacks.add(callback);
                            }
                        }
                    }
                }
                if (runImmediately) {
                    runCallbacks(List.of(callback), hookName);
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
