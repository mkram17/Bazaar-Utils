package com.github.mkram17.bazaarutils.config.util.client;

import com.github.mkram17.bazaarutils.config.util.api.ItemElement;
import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.core.module.InitPhase;

import com.teamresourceful.resourcefulconfig.api.client.ResourcefulConfigUI;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.NullMarked;

@NullMarked
@BazaarUtilsModule(phase = InitPhase.PRE_INIT)
public final class ItemRendererProvider implements OnModuleInit {
    private static final Component JOIN_SKYBLOCK_ITEM = Component.translatable("bazaarutils.ui.selector.join_skyblock_item");

    @Override
    public void onModuleInit() {
        register();
    }

    public static void register() {
        ResourcefulConfigUI.registerElementRenderer(
                Identifier.fromNamespaceAndPath("bazaarutils", "item"),
                SkyBlockElementRenderer.requiringSkyBlock(
                        ItemElement::wrap,
                        ItemRenderer::new,
                        JOIN_SKYBLOCK_ITEM
                )
        );
    }
}
