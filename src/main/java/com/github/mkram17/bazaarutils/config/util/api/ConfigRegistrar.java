package com.github.mkram17.bazaarutils.config.util.api;

import com.github.mkram17.bazaarutils.config.BazaarUtilsConfig;
import com.github.mkram17.bazaarutils.config.util.ConfigShowIfEvaluator;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;

import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulconfig.api.annotations.Config;
import com.teamresourceful.resourcefulconfig.api.loader.Configurator;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfig;
import org.jspecify.annotations.NullMarked;

import java.util.Map;
import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * Registers a {@code @Config} root class with ResourcefulConfig, validating its patch version count
 * and wiring live UI refreshes onto every {@code Observable} entry in the registered tree.
 */
@NullMarked
public final class ConfigRegistrar {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(ConfigRegistrar.class);

    private ConfigRegistrar() {}

    public static ResourcefulConfig register(
            Class<?> rootClass,
            Configurator configurator,
            Map<Integer, UnaryOperator<JsonObject>> patches
    ) {
        Config configAnnotation = rootClass.getAnnotation(Config.class);
        if (configAnnotation == null) {
            throw new IllegalStateException(rootClass.getName() + " must be annotated with @Config");
        }

        if (patches.size() + 1 != configAnnotation.version()) {
            throw new IllegalStateException(
                    rootClass.getSimpleName() + " version (" + configAnnotation.version()
                            + ") is out of sync with patch count — expected version = " + (patches.size() + 1)
            );
        }

        configurator.register(rootClass, event ->
                patches.forEach((patchVersion, patch) ->
                        event.register(patchVersion, json -> {
                            LOG.info("Applying patch {}", patchVersion);
                            JsonObject result = patch.apply(json);
                            LOG.info("Patch {} applied successfully", patchVersion);

                            return result;
                        })
                )
        );

        ResourcefulConfig config = configurator.getConfig(rootClass);
        if (config != null) {
            ConfigNode.root(config).walk()
                    .filter(ConfigNode.Value.class::isInstance)
                    .map(ConfigNode.Value.class::cast)
                    .flatMap(value -> value.observable().stream())
                    .forEach(observable -> observable.addListener((previous, current) -> {
                        if (!Objects.equals(previous, current)) {
                            BazaarUtilsConfig.notifyChanged();
                            ConfigShowIfEvaluator.refreshOpenConfigScreen();
                        }
                    }));
        }

        return config;
    }
}
