package com.github.mkram17.bazaarutils.features.gui.overlays;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.config.features.gui.OverlaysConfig;
import com.github.mkram17.bazaarutils.core.ToggleableFeature;
import com.github.mkram17.bazaarutils.core.lifecycle.OnRegisterHudWidgets;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets.LogoDisplayWidget;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.NullMarked;

import java.util.Collections;
import java.util.List;

/**
 * Marks Bazaar screens with the mod's logo and name in the top left corner.
 */
@NullMarked
@BazaarUtilsModule
public class BazaarUtilsWatermark implements ToggleableFeature, OnRegisterHudWidgets {
    public static final Identifier LOGO = Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, "logo");

    private static final int MARGIN = 4;
    private static final int LOGO_SIZE = 16;

    @Override
    public boolean isEnabled() {
        return OverlaysConfig.WATERMARK_TOGGLE;
    }

    @Override
    public List<? extends AbstractWidget> createWidgets() {
        if (!this.isEnabled()) {
            return Collections.emptyList();
        }

        // Anchored to the screen corner rather than to the container, so unlike the other overlays
        // this only needs to know a Bazaar screen is open — not where its GUI sits.
        if (!ScreenManager.getInstance().isCurrent(BazaarScreenType.values())) {
            return Collections.emptyList();
        }

        return List.of(new LogoDisplayWidget(
                MARGIN,
                MARGIN,
                LOGO_SIZE,
                LOGO,
                Component.literal(BazaarUtils.MOD_NAME).withStyle(ChatFormatting.GOLD)
        ));
    }
}
