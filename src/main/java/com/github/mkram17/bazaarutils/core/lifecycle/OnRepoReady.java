package com.github.mkram17.bazaarutils.core.lifecycle;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.core.module.InitPhase;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.repolib.api.RepoAPI;
import tech.thatgravyboat.repolib.api.RepoStatus;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.misc.RepoStatusEvent;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** Invoked on the Minecraft client thread once SkyBlockAPI's repo finishes initializing (or catch-up if already ready). */
@FunctionalInterface
public interface OnRepoReady {
    void onRepoReady(@NotNull RepoStatus status);

    static boolean isReady() {
        return Dispatcher.READY.get();
    }

    /**
     * Subscribes to {@link RepoStatusEvent} first and then checks {@link RepoAPI#isInitialized()}
     * (preventing lost-wakeup races), always marshaling {@link OnRepoReady} execution onto
     * {@link Minecraft#execute(Runnable)} so hooks never fire synchronously mid-{@code LATE_INIT}.
     */
    @BazaarUtilsModule(phase = InitPhase.LATE_INIT)
    final class Dispatcher implements OnModuleInit {
        private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OnRepoReady.class);

        private static final AtomicBoolean SCHEDULED = new AtomicBoolean(false);
        private static final AtomicBoolean READY = new AtomicBoolean(false);

        private final List<OnRepoReady> repoReadyHooks;

        public Dispatcher(@NotNull List<OnRepoReady> repoReadyHooks) {
            this.repoReadyHooks = List.copyOf(repoReadyHooks);
        }

        @Override
        public void onModuleInit() {
            BazaarUtils.EVENT_BUS.register(new RepoEventBridge(this));
            if (RepoAPI.isInitialized()) {
                scheduleOnClientThread(RepoStatus.SUCCESS);
            }
        }

        private void scheduleOnClientThread(@NotNull RepoStatus status) {
            if (!SCHEDULED.compareAndSet(false, true)) {
                return;
            }

            Runnable action = () -> {
                READY.set(true);
                for (OnRepoReady hook : repoReadyHooks) {
                    try {
                        hook.onRepoReady(status);
                    } catch (Exception exception) {
                        LOG.error("OnRepoReady hook failed: {}", hook.getClass().getName(), exception);
                    }
                }

                LOG.info("Repo-ready hooks complete (hooks={})", repoReadyHooks.size());
            };

            Minecraft client = Minecraft.getInstance();
            if (client != null) {
                client.execute(action);
            } else {
                action.run();
            }
        }

        private static final class RepoEventBridge {
            private final Dispatcher dispatcher;

            private RepoEventBridge(@NotNull Dispatcher dispatcher) {
                this.dispatcher = dispatcher;
            }

            @Subscription
            public void onRepoStatus(@NotNull RepoStatusEvent event) {
                if (event.getStatus() != RepoStatus.SUCCESS) {
                    LOG.warn("SkyblockAPI repo did not load successfully (status: {}); continuing with repo-ready hooks anyway.",
                            event.getStatus());
                }

                dispatcher.scheduleOnClientThread(event.getStatus());
            }
        }
    }
}
