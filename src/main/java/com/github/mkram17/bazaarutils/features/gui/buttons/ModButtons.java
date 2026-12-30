package com.github.mkram17.bazaarutils.features.gui.buttons;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.config.BazaarUtilsConfig;
import com.github.mkram17.bazaarutils.config.features.gui.ButtonsConfig;
import com.github.mkram17.bazaarutils.core.ToggleableFeature;
import com.github.mkram17.bazaarutils.core.lifecycle.OnRegisterHudWidgets;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets.ItemSlotButtonWidget;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets.WidgetManager;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerController;

import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.WidgetSprites;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jspecify.annotations.NullMarked;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@NullMarked
@BazaarUtilsModule
public class ModButtons implements ToggleableFeature, OnRegisterHudWidgets {
    private static final Identifier DEFAULT_ORDERS = Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, "widget/generic_widget_base");
    private static final Identifier HOVERED_ORDERS = Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, "widget/generic_widget_hover");

    public static final WidgetSprites SLOT_ORDERS_BUTTON_TEXTURES = new WidgetSprites(
            DEFAULT_ORDERS,
            HOVERED_ORDERS
    );

    private static final Identifier DEFAULT_SETTINGS = Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, "widget/settings_widget_base");
    private static final Identifier HOVERED_SETTINGS = Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, "widget/settings_widget_hover");

    public static final WidgetSprites SLOT_SETTINGS_BUTTON_TEXTURES = new WidgetSprites(
            DEFAULT_SETTINGS,
            HOVERED_SETTINGS
    );

    @Override
    public boolean isEnabled() {
        return ButtonsConfig.OPEN_ORDERS_BUTTON.enabled || ButtonsConfig.OPEN_SETTINGS_BUTTON.enabled;
    }

    @Override
    public List<? extends AbstractWidget> createWidgets() {
        if (!isEnabled()) return Collections.emptyList();

        var dimensions = WidgetManager.getScreenDimensions(BazaarScreenType.values());
        if (dimensions.isEmpty()) return Collections.emptyList();

        List<ItemSlotButtonWidget> result = new ArrayList<>();

        if (ButtonsConfig.OPEN_SETTINGS_BUTTON.isEnabled()) {
            result.add(createModSettingsButtonWidget(dimensions.get()));
        }

        if (ButtonsConfig.OPEN_ORDERS_BUTTON.isEnabled()) {
            result.add(createBazaarOrdersButtonWidget(dimensions.get()));
        }

        return result;
    }

    private static ItemSlotButtonWidget createModSettingsButtonWidget(WidgetManager.ScreenWidgetDimensions dimensions) {
        ButtonsConfig.WidgetButton config = ButtonsConfig.OPEN_SETTINGS_BUTTON;

        int buttonX = dimensions.x() - config.size - config.spacing;
        int currentButtonY = dimensions.y() + config.spacing;

        return new ItemSlotButtonWidget(
                buttonX,
                currentButtonY,
                config.size, config.size,
                SLOT_SETTINGS_BUTTON_TEXTURES,
                (widget) -> BazaarUtilsConfig.open(),
                ItemStack.EMPTY,
                Component.literal("Bazaar Utils Settings")
        );
    }

    private static ItemSlotButtonWidget createBazaarOrdersButtonWidget(WidgetManager.ScreenWidgetDimensions dimensions) {
        ButtonsConfig.WidgetButton config = ButtonsConfig.OPEN_ORDERS_BUTTON;

        int buttonX = dimensions.x() - config.size - config.spacing;
        int currentButtonY = dimensions.y() + config.spacing
                + ((ButtonsConfig.OPEN_SETTINGS_BUTTON.enabled ? ButtonsConfig.OPEN_SETTINGS_BUTTON.size : 0)
                        + config.spacing);

        return new ItemSlotButtonWidget(
                buttonX,
                currentButtonY,
                config.size, config.size,
                SLOT_ORDERS_BUTTON_TEXTURES,
                (widget) -> PlayerController.runCommand("managebazaarorders"),
                Items.BOOK.getDefaultInstance(),
                Component.literal("Go to Orders (Requires Cookie)")
        );
    }
}
