package com.github.mkram17.bazaarutils.config.util.client;

import com.github.mkram17.bazaarutils.config.util.api.SoundElement;
import com.github.mkram17.bazaarutils.utils.annotations.modules.PreInitModule;
import com.teamresourceful.resourcefulconfig.api.client.ResourcefulConfigUI;
import net.minecraft.resources.Identifier;

@PreInitModule
public final class SoundRendererProvider {
    public SoundRendererProvider() {
        register();
    }

    public static void register() {
        ResourcefulConfigUI.registerElementRenderer(
                Identifier.fromNamespaceAndPath("bazaarutils", "sound"),
                element -> {
                    SoundElement soundElement = SoundElement.wrap(element);
                    return soundElement != null ? new SoundRenderer(soundElement) : null;
                }
        );
    }
}
