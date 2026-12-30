package com.github.mkram17.bazaarutils.config.util.client;

import com.github.mkram17.bazaarutils.config.util.api.ConfigNode;

import com.teamresourceful.resourcefulconfig.api.client.ResourcefulConfigScreen;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.jspecify.annotations.NullMarked;

/** Public-API client navigation helpers for opening ResourcefulConfig screens directly to a target. */
@NullMarked
public final class ConfigNavigation {
    private ConfigNavigation() {}

    public static void open(ResourcefulConfig config) {
        openQuery(config, "");
    }

    public static void openQuery(ResourcefulConfig config, String query) {
        Minecraft client = Minecraft.getInstance();
        Screen parent = client.gui.screen();

        client.schedule(() -> client.gui.setScreen(
                ResourcefulConfigScreen.make(config)
                        .withParent(parent)
                        .withQuery(query)
                        .build()
        ));
    }

    public static void openCategory(ResourcefulConfig root, Class<?> categoryClass) {
        ResourcefulConfig target = ConfigNode.root(root)
                .findCategory(categoryClass)
                .map(ConfigNode.Category::config)
                .orElse(root);

        open(target);
    }
}
