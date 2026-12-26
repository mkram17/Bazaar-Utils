package com.github.mkram17.bazaarutils.utils.minecraft;

import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import lombok.AllArgsConstructor;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;

/** Schedules actions to run on client end-of-tick after a tick delay. */
public final class TickScheduler {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(TickScheduler.class);

    private static final LinkedList<ScheduledTask> tasks = new LinkedList<>();

    @BazaarUtilsBinding
    public static final OnModuleInit ON_INIT = () -> ClientTickEvents.END_CLIENT_TICK.register(TickScheduler::onClientTick);

    private TickScheduler() {}

    private static void onClientTick(@NotNull Minecraft client) {
        List<Runnable> actionsToRun = null;

        synchronized (tasks) {
            if (tasks.isEmpty()) return;

            Iterator<ScheduledTask> iterator = tasks.iterator();
            while (iterator.hasNext()) {
                ScheduledTask task = iterator.next();
                task.ticksLeft--;
                if (task.ticksLeft <= 0) {
                    if (actionsToRun == null) actionsToRun = new ArrayList<>();
                    actionsToRun.add(task.action);
                    iterator.remove();
                }
            }
        }

        if (actionsToRun == null) return;

        for (Runnable action : actionsToRun) {
            try {
                action.run();
            } catch (Exception exception) {
                PlayerChat.error(
                        LOG,
                        "tick-scheduler",
                        "Error executing scheduled task",
                        exception,
                        ErrorReport.create());
            }
        }
    }

    @AllArgsConstructor
    private static class ScheduledTask {
        int ticksLeft;
        Runnable action;
    }

    /** Queues an action for END_CLIENT_TICK on the client thread; delays are ticks, not milliseconds. */
    public static void schedule(int ticks, @NotNull Runnable action) {
        synchronized (tasks) {
            tasks.add(new ScheduledTask(ticks, action));
        }
    }
}
