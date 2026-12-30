package com.github.mkram17.bazaarutils.config.features.gui;

import com.github.mkram17.bazaarutils.config.util.api.annotations.ShowIf;
import com.github.mkram17.bazaarutils.config.util.api.conditions.AdvancedConfigurationMode;
import com.github.mkram17.bazaarutils.data.stored.BookmarksStorage;
import com.github.mkram17.bazaarutils.features.gui.buttons.inputhelper.amount.BuyOrderAmountHelper;
import com.github.mkram17.bazaarutils.features.gui.buttons.inputhelper.amount.InstantBuyAmountHelper;
import com.github.mkram17.bazaarutils.features.gui.buttons.inputhelper.amount.SellOfferAmountHelper;
import com.github.mkram17.bazaarutils.features.gui.buttons.inputhelper.price.BuyOrderPriceHelper;
import com.github.mkram17.bazaarutils.features.gui.buttons.inputhelper.price.FlipOrderPriceHelper;
import com.github.mkram17.bazaarutils.features.gui.buttons.inputhelper.price.SellOfferPriceHelper;
import com.github.mkram17.bazaarutils.utils.bazaar.SignInputHelper;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PricingPosition;

import com.teamresourceful.resourcefulconfig.api.annotations.Category;
import com.teamresourceful.resourcefulconfig.api.annotations.Comment;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigButton;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigEntry;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigInfo;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigObject;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigOption;
import lombok.Getter;
import org.jspecify.annotations.NullMarked;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@NullMarked
@Category(
        value = ButtonsConfig.ID,
        categories = {
                ButtonsConfig.BookmarksConfig.class,
                ButtonsConfig.HelpersConfig.class
        }
)
@ConfigInfo(
        title = "Buttons Config",
        titleTranslation = "bazaarutils.config.buttons.category.label",
        description = "Configurations for the buttons to be injected/handled by the mod",
        descriptionTranslation = "bazaarutils.config.buttons.category.hint",
        icon = "pointer"
)
public final class ButtonsConfig {
    private ButtonsConfig() {}

    public static final String ID = "buttons_config";

    @ConfigEntry(
            id = "open_settings",
            translation = "bazaarutils.config.buttons.open_settings.label"
    )
    @Comment(
            value = "Adds a button to selected menus/screen to quick access the mods' settings.",
            translation = "bazaarutils.config.buttons.open_settings.hint"
    )
    public static final WidgetButton OPEN_SETTINGS_BUTTON = new WidgetButton(true);

    @ConfigEntry(
            id = "open_orders",
            translation = "bazaarutils.config.buttons.open_orders.label"
    )
    @Comment(
            value = "Adds a button to selected menus/screen to quick access your orders page.\n\nRequires a Booster Cookie effect active in order to function.",
            translation = "bazaarutils.config.buttons.open_orders.hint"
    )
    @ConfigOption.SearchTerm({"orders", "booster cookie", "cookie"})
    public static final WidgetButton OPEN_ORDERS_BUTTON = new WidgetButton(true);

    @ConfigEntry(
            id = "cancel_order_and_search",
            translation = "bazaarutils.config.buttons.container_buttons.cancel_order_and_search.label"
    )
    @Comment(
            value = "Adds a button to an unfilled orders' (or offer) settings page to cancel it and search once again the item.",
            translation = "bazaarutils.config.buttons.container_buttons.cancel_order_and_search.hint"
    )
    @ConfigOption.Separator(
            value = "bazaarutils.config.buttons.container_buttons.separator.label",
            description = "bazaarutils.config.buttons.container_buttons.separator.hint"
    )
    public static final SmallContainerButton CANCEL_ORDER_AND_SEARCH = new SmallContainerButton(false, 25);

    @Category(BookmarksConfig.ID)
    @ConfigInfo(
            title = "Bookmarks",
            titleTranslation = "bazaarutils.config.buttons.bookmarks.category.label",
            icon = "bookmark"
    )
    public static final class BookmarksConfig {
        private BookmarksConfig() {}

        public static final String ID = "bookmarks";

        @ConfigEntry(
                id = "open_bookmark",
                translation = "bazaarutils.config.buttons.bookmarks.open_bookmark.label"
        )
        @Comment(
                value = "Configures the button that appears on selected menus/screen to quick search the relevant bookmark.",
                translation = "bazaarutils.config.buttons.bookmarks.open_bookmark.hint"
        )
        @ConfigOption.Separator(
                value = "bazaarutils.config.buttons.bookmarks.separator.label",
                description = "bazaarutils.config.buttons.bookmarks.separator.hint"
        )
        public static final WidgetButton OPEN_BOOKMARK_BUTTON = new WidgetButton(true);

        @ConfigButton(
                text = "bazaarutils.ui.action.reset",
                title = "bazaarutils.config.buttons.bookmarks.reset.label"
        )
        @Comment("bazaarutils.config.buttons.bookmarks.reset.hint")
        public static final Runnable RESET_BOOKMARKS_BUTTON = BookmarksStorage::clear;
    }

    @Category(HelpersConfig.ID)
    @ConfigInfo(
            title = "Input Helpers",
            titleTranslation = "bazaarutils.config.buttons.helpers.category.label"
    )
    public static final class HelpersConfig {
        private HelpersConfig() {}

        public static final String ID = "helpers";
        @ConfigEntry(
                id = "instant_buy_amount",
                translation = "bazaarutils.config.buttons.helpers.buy.instant_buy_amount.label"
        )
        @ConfigOption.Separator(
                value = "bazaarutils.config.buttons.helpers.buy.separator.label",
                description = "bazaarutils.config.buttons.helpers.buy.separator.hint"
        )
        public static final List<InstantBuyAmountHelper> HELPERS_INSTANT_BUY_AMOUNT_BUTTONS =
                new ArrayList<>(List.of(new InstantBuyAmountHelper(17)));

        @ConfigEntry(
                id = "buy_order_amount",
                translation = "bazaarutils.config.buttons.helpers.buy.buy_order_amount.label"
        )
        public static final List<BuyOrderAmountHelper> HELPERS_BUY_ORDER_AMOUNT_BUTTONS = new ArrayList<>(List.of(new BuyOrderAmountHelper(17)));

        @ConfigEntry(
                id = "buy_order_price",
                translation = "bazaarutils.config.buttons.helpers.buy.buy_order_price.label"
        )
        public static final List<BuyOrderPriceHelper> HELPERS_BUY_ORDER_PRICE_BUTTONS =
                new ArrayList<>(List.of(new BuyOrderPriceHelper(17, PricingPosition.COMPETITIVE)));

        @ConfigEntry(
                id = "flip_order_price",
                translation = "bazaarutils.config.buttons.helpers.sell.flip_order_price.label"
        )
        @ConfigOption.Separator(
                value = "bazaarutils.config.buttons.helpers.sell.separator.label",
                description = "bazaarutils.config.buttons.helpers.sell.separator.hint"
        )
        public static final List<FlipOrderPriceHelper> HELPERS_FLIP_ORDER_PRICE_BUTTONS =
                new ArrayList<>(List.of(new FlipOrderPriceHelper(17, PricingPosition.COMPETITIVE)));

        @ConfigEntry(
                id = "sell_offer_amount",
                translation = "bazaarutils.config.buttons.helpers.sell.sell_offer_amount.label"
        )
        public static final List<SellOfferAmountHelper> HELPERS_SELL_OFFER_AMOUNT_BUTTONS =
                new ArrayList<>(List.of(new SellOfferAmountHelper(17)));

        @ConfigEntry(
                id = "sell_offer_price",
                translation = "bazaarutils.config.buttons.helpers.sell.sell_offer_price.label"
        )
        public static final List<SellOfferPriceHelper> HELPERS_SELL_OFFER_PRICE_BUTTONS =
                new ArrayList<>(List.of(new SellOfferPriceHelper(17, PricingPosition.COMPETITIVE)));

        public static List<SignInputHelper.TransactionAmount> amountHelpers() {
            return Stream.of(HELPERS_INSTANT_BUY_AMOUNT_BUTTONS, HELPERS_BUY_ORDER_AMOUNT_BUTTONS, HELPERS_SELL_OFFER_AMOUNT_BUTTONS)
                    .flatMap(Collection::stream)
                    .collect(Collectors.toList());
        }

        public static List<SignInputHelper.TransactionCost> priceHelpers() {
            return Stream.of(HELPERS_FLIP_ORDER_PRICE_BUTTONS, HELPERS_BUY_ORDER_PRICE_BUTTONS, HELPERS_SELL_OFFER_PRICE_BUTTONS)
                    .flatMap(Collection::stream)
                    .collect(Collectors.toList());
        }
    }

    @ConfigObject
    public static final class WidgetButton {
        @Getter
        @ConfigEntry(
                id = "enabled",
                translation = "bazaarutils.config.schema.button.enabled.label"
        )
        @Comment(
                value = "Whether the button will be registered or not",
                translation = "bazaarutils.config.schema.button.enabled.hint"
        )
        public boolean enabled;

        @ConfigEntry(
                id = "size",
                translation = "bazaarutils.config.schema.widget_button.size.label"
        )
        @ShowIf(AdvancedConfigurationMode.class)
        public int size = 18;

        @ConfigEntry(
                id = "spacing",
                translation = "bazaarutils.config.schema.widget_button.spacing.label"
        )
        @ShowIf(AdvancedConfigurationMode.class)
        public int spacing = 4;

        public WidgetButton(boolean enabled) {
            this.enabled = enabled;
        }
    }

    @ConfigObject
    public static final class SmallContainerButton {
        @Getter
        @ConfigEntry(
                id = "enabled",
                translation = "bazaarutils.config.schema.button.enabled.label"
        )
        @Comment(
                value = "Whether the button will be registered or not",
                translation = "bazaarutils.config.schema.button.enabled.hint"
        )
        public boolean enabled;

        @Getter
        @ConfigEntry(
                id = "item_id",
                translation = "bazaarutils.config.schema.container_button.item_id.label"
        )
        @Comment(
                value = "The item that will be placed as the button.",
                translation = "bazaarutils.config.schema.container_button.item_id.hint"
        )
        @ConfigOption.Renderer("bazaarutils:item")
        @ShowIf(AdvancedConfigurationMode.class)
        public String itemId = "minecraft:green_stained_glass_pane";

        @Getter
        @ConfigEntry(
                id = "slot_index",
                translation = "bazaarutils.config.schema.container_button.slot_index.label"
        )
        @Comment(
                value = "The container slot where the button will be registered at",
                translation = "bazaarutils.config.schema.container_button.slot_index.hint"
        )
        @ConfigOption.Range(min = 0, max = 35)
        @ConfigOption.Renderer("bazaarutils:slot")
        @ShowIf(AdvancedConfigurationMode.class)
        public int slotIndex;

        public SmallContainerButton(boolean enabled, int slotIndex) {
            this.enabled = enabled;
            this.slotIndex = slotIndex;
        }
    }
}
