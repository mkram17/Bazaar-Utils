package com.github.mkram17.bazaarutils.config.util;

import com.github.mkram17.bazaarutils.config.util.api.annotations.ShowIf;
import com.github.mkram17.bazaarutils.config.util.api.conditions.ConfigCondition;

import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfigElement;
import com.teamresourceful.resourcefulconfig.client.ConfigScreen;
import net.minecraft.client.Minecraft;
import org.jspecify.annotations.NullMarked;

import java.util.Optional;

/**
 * Evaluates {@link ShowIf} visibility conditions for ResourcefulConfig elements and triggers
 * live {@link ConfigScreen} option refreshes when observable entries change.
 */
@NullMarked
public final class ConfigShowIfEvaluator {
    private static final LoadingCache<Class<? extends ConfigCondition>, ConfigCondition> CONDITION_CACHE =
            CacheBuilder.newBuilder().build(CacheLoader.from(ConfigCondition::of));

    private ConfigShowIfEvaluator() {}

    public static boolean isHidden(ResourcefulConfigElement element) {
        Optional<ConfigElementFieldStore.Context> context = ConfigElementFieldStore.resolve(element);
        if (context.isEmpty()) return false;

        ShowIf annotation = context.get().source().getAnnotation(ShowIf.class);
        if (annotation == null) return false;

        Optional<Object> owner = context.get().owner();
        for (Class<? extends ConfigCondition> conditionClass : annotation.value()) {
            if (!CONDITION_CACHE.getUnchecked(conditionClass).shouldShow(owner)) return true;
        }

        return false;
    }

    public static void refreshOpenConfigScreen() {
        Minecraft client = Minecraft.getInstance();
        // Config loads during Fabric client init before Minecraft.gui is constructed.
        if (client == null || client.gui == null) return;

        Runnable refresh = () -> {
            if (client.gui.screen() instanceof ConfigScreen configScreen) {
                configScreen.updateOptions();
            }
        };

        if (client.isSameThread()) {
            refresh.run();
        }
        else {
            client.execute(refresh);
        }
    }
}
