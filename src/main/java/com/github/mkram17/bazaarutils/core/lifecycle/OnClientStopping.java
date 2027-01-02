package com.github.mkram17.bazaarutils.core.lifecycle;

import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.core.module.InitPhase;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.minecraft.client.Minecraft;
import org.jspecify.annotations.NullMarked;

import java.util.List;

/** Dispatched in reverse initialization order so {@code PRE_INIT} storage flushes last. */
@NullMarked
@FunctionalInterface
public interface OnClientStopping {
    void onClientStopping(Minecraft client);

    /** Bridges Fabric {@link ClientLifecycleEvents#CLIENT_STOPPING} onto all {@link OnClientStopping} hooks in reverse order. */
    @BazaarUtilsModule(phase = InitPhase.LATE_INIT)
    final class Dispatcher implements OnModuleInit {
        private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OnClientStopping.class);

        private final List<OnClientStopping> stopHooks;

        public Dispatcher(List<OnClientStopping> stopHooks) {
            this.stopHooks = List.copyOf(stopHooks).reversed();
        }

        public List<OnClientStopping> stopHooks() {
            return stopHooks;
        }

        @Override
        public void onModuleInit() {
            ClientLifecycleEvents.CLIENT_STOPPING.register(this::dispatch);
        }

        void dispatch(Minecraft client) {
            for (OnClientStopping hook : stopHooks) {
                try {
                    hook.onClientStopping(client);
                } catch (Exception exception) {
                    LOG.error("OnClientStopping hook failed: {}", hook.getClass().getName(), exception);
                }
            }
        }
    }
}
