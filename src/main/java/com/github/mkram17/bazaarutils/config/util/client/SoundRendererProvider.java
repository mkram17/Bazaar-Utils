package com.github.mkram17.bazaarutils.config.util.client;

import com.github.mkram17.bazaarutils.config.util.api.SoundElement;
import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.core.module.InitPhase;

import com.teamresourceful.resourcefulconfig.api.client.ResourcefulConfigUI;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.NullMarked;

@NullMarked
@BazaarUtilsModule(phase = InitPhase.PRE_INIT)
public final class SoundRendererProvider implements OnModuleInit {
    @Override
    public void onModuleInit() {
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
