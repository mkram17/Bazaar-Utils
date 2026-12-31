package com.github.mkram17.bazaarutils.utils.minecraft;

import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.PriorityQueue;

/** Schedules actions to run on client end-of-tick after a tick delay. */
public final class TickScheduler {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(TickScheduler.class);

    private static final PriorityQueue<ScheduledTask> tasks = new PriorityQueue<>();
    private static long currentTick = 0L;
    private static long nextSeq = 0L;

    @BazaarUtilsBinding
    public static final OnModuleInit ON_INIT = () -> ClientTickEvents.END_CLIENT_TICK.register(TickScheduler::onClientTick);

    private TickScheduler() {}

    static void onClientTick(@NotNull Minecraft client) {
        List<Runnable> actionsToRun;

        synchronized (tasks) {
            currentTick++;
            if (tasks.isEmpty() || tasks.peek().runAtTick() > currentTick) return;

            actionsToRun = new ArrayList<>();
            while (!tasks.isEmpty() && tasks.peek().runAtTick() <= currentTick) {
                actionsToRun.add(tasks.poll().action());
            }
        }

        for (Runnable action : actionsToRun) {
            try {
                action.run();
            } catch (Exception exception) {
                PlayerChat.error(
                        LOG,
                        ErrorSource.of("runtime/tick_scheduler"),
                        "Error executing scheduled task",
                        exception);
            }
        }
    }

    /** Queues an action for END_CLIENT_TICK on the client thread; delays are ticks, not milliseconds. */
    public static void schedule(int ticks, @NotNull Runnable action) {
        synchronized (tasks) {
            long runAtTick = currentTick + Math.max(1, ticks);
            tasks.add(new ScheduledTask(runAtTick, nextSeq++, action));
        }
    }

    private record ScheduledTask(long runAtTick, long seq, @NotNull Runnable action)
            implements Comparable<ScheduledTask> {
        @Override
        public int compareTo(@NotNull ScheduledTask other) {
            int byTick = Long.compare(this.runAtTick, other.runAtTick);
            return byTick != 0 ? byTick : Long.compare(this.seq, other.seq);
        }
    }
}
