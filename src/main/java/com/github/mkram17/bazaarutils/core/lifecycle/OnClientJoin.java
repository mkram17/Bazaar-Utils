package com.github.mkram17.bazaarutils.core.lifecycle;

import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.core.module.InitPhase;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.NotNull;

import java.util.List;

@FunctionalInterface
public interface OnClientJoin {
    void onClientJoin(@NotNull Minecraft client);

    /** Bridges Fabric {@link ClientPlayConnectionEvents#JOIN} onto all {@link OnClientJoin} hooks. */
    @BazaarUtilsModule(phase = InitPhase.LATE_INIT)
    final class Dispatcher implements OnModuleInit {
        private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OnClientJoin.class);

        private final List<OnClientJoin> joinHooks;

        public Dispatcher(@NotNull List<OnClientJoin> joinHooks) {
            this.joinHooks = List.copyOf(joinHooks);
        }

        @Override
        public void onModuleInit() {
            ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
                for (OnClientJoin hook : joinHooks) {
                    try {
                        hook.onClientJoin(client);
                    } catch (Exception exception) {
                        LOG.error("OnClientJoin hook failed: {}", hook.getClass().getName(), exception);
                    }
                }
            });
        }
    }
}
