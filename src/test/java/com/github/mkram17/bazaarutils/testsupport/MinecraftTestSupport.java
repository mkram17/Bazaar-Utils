package com.github.mkram17.bazaarutils.testsupport;

import com.github.mkram17.bazaarutils.utils.TimeUtil;

import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponentInitializers;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;

import java.lang.reflect.Field;

/** Initializes item registries without launching a client, world, or mod entrypoint. */
public final class MinecraftTestSupport {
    private static volatile boolean componentsBound;

    private MinecraftTestSupport() {}

    // ── Public API ────────────────────────────────────────────────────────

    public static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        if (!componentsBound) {
            synchronized (MinecraftTestSupport.class) {
                if (!componentsBound) {
                    BuiltInRegistries.DATA_COMPONENT_INITIALIZERS
                            .build(VanillaRegistries.createLookup())
                            .forEach(DataComponentInitializers.PendingComponents::apply);
                    componentsBound = true;
                }
            }
        }
    }

    public static void ensureSessionTimerStarted() {
        if (TimeUtil.getModInitEpochMs() == 0L) {
            TimeUtil.ON_INIT.onModuleInit();
        }
    }

    public static void resetSessionTimer() {
        try {
            Field epochField = TimeUtil.class.getDeclaredField("modInitEpochMs");
            epochField.setAccessible(true);
            epochField.setLong(null, 0L);

            Field timeField = TimeUtil.class.getDeclaredField("modInitTime");
            timeField.setAccessible(true);
            timeField.set(null, null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to reset TimeUtil session timer", e);
        }
    }
}
