package com.github.mkram17.bazaarutils.core.lifecycle;

import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.core.module.InitPhase;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.minecraft.client.Minecraft;
import org.jspecify.annotations.NullMarked;

import java.util.List;

@NullMarked
@FunctionalInterface
public interface OnClientStarted {
    void onClientStarted(Minecraft client);

    /** Bridges Fabric {@link ClientLifecycleEvents#CLIENT_STARTED} onto all {@link OnClientStarted} hooks. */
    @BazaarUtilsModule(phase = InitPhase.LATE_INIT)
    final class Dispatcher implements OnModuleInit {
        private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OnClientStarted.class);

        private final List<OnClientStarted> startHooks;

        public Dispatcher(List<OnClientStarted> startHooks) {
            this.startHooks = List.copyOf(startHooks);
        }

        public List<OnClientStarted> startHooks() {
            return startHooks;
        }

        @Override
        public void onModuleInit() {
            ClientLifecycleEvents.CLIENT_STARTED.register(this::dispatch);
        }

        void dispatch(Minecraft client) {
            for (OnClientStarted hook : startHooks) {
                try {
                    hook.onClientStarted(client);
                } catch (Exception exception) {
                    LOG.error("OnClientStarted hook failed: {}", hook.getClass().getName(), exception);
                }
            }
        }
    }
}
