package com.github.mkram17.bazaarutils.config.features.gui;

import com.github.mkram17.bazaarutils.config.util.api.annotations.ShowIf;
import com.github.mkram17.bazaarutils.config.util.api.conditions.AdvancedConfigurationMode;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.RestrictionFeature;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.RestrictionTarget;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.DoubleRestrictionControl;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.NumericRestrictBy;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.RestrictionControl;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.StringRestrictionControl;
import com.github.mkram17.bazaarutils.utils.minecraft.item.SlotHighlight;

import com.teamresourceful.resourcefulconfig.api.annotations.Category;
import com.teamresourceful.resourcefulconfig.api.annotations.Comment;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigEntry;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigInfo;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigOption;
import org.jspecify.annotations.NullMarked;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@NullMarked
@Category(
        value = InventoryConfig.ID,
        categories = {
                InventoryConfig.RestrictionRules.class,
                InventoryConfig.Highlights.class
        }
)
@ConfigInfo(
        title = "Inventory Config",
        titleTranslation = "bazaarutils.config.inventory.category.label",
        description = "Configurations for the inventory features of the mod",
        descriptionTranslation = "bazaarutils.config.inventory.category.hint",
        icon = "box"
)
public final class InventoryConfig {
    private InventoryConfig() {}

    public static final String ID = "inventory_config";
    @ConfigEntry(
            id = "price_charts",
            translation = "bazaarutils.config.inventory.price_charts.enabled.label"
    )
    @Comment(
            value = "Injects a link to every Bazaar Items' tooltip to quick access relevant market charts.",
            translation = "bazaarutils.config.inventory.price_charts.enabled.hint"
    )
    @ConfigOption.Separator(value = "bazaarutils.config.inventory.price_charts.separator.label")
    public static boolean PRICE_CHARTS_TOGGLE = false;

    @ConfigEntry(
            id = "price_charts:show_outside_bazaar",
            translation = "bazaarutils.config.inventory.price_charts.show_outside_bazaar.label"
    )
    @Comment(
            value = "Whether to render the charts on items when outside of a Bazaar screen.",
            translation = "bazaarutils.config.inventory.price_charts.show_outside_bazaar.hint"
    )
    public static boolean PRICE_CHARTS_SHOW_OUTSIDE_BAZAAR = true;

    @Category(Highlights.ID)
    @ConfigInfo(
            title = "Inventory Highlights",
            titleTranslation = "bazaarutils.config.inventory.highlights.category.label"
    )
    public static final class Highlights {
        private Highlights() {}

        public static final String ID = "highlights";
        @ConfigEntry(
                id = "instant_sell_highlight",
                translation = "bazaarutils.config.inventory.highlights.instant_sell_highlight.enabled.label"
        )
        @Comment(
                value = "Highlights the items on your inventory that would be sold by the Bazaars' §aInstant Sell§r button.",
                translation = "bazaarutils.config.inventory.highlights.instant_sell_highlight.enabled.hint"
        )
        @ConfigOption.Separator(value = "bazaarutils.config.inventory.highlights.instant_sell_highlight.separator.label")
        @ConfigOption.SearchTerm({"instant sell", "insta sell", "highlight"})
        public static boolean INSTANT_SELL_HIGHLIGHT_TOGGLE = true;

        @ConfigEntry(
                id = "instant_sell_highlight:style",
                translation = "bazaarutils.config.inventory.highlights.instant_sell_highlight.style.label"
        )
        @Comment(
                value = "Determines how the highlight color is rendered on matching inventory slots.",
                translation = "bazaarutils.config.inventory.highlights.instant_sell_highlight.style.hint"
        )
        public static SlotHighlight.HighlightStyle INSTANT_SELL_HIGHLIGHT_STYLE = SlotHighlight.HighlightStyle.BACKGROUND;

        @ConfigEntry(
                id = "instant_sell_highlight:color",
                translation = "bazaarutils.config.inventory.highlights.instant_sell_highlight.color.label"
        )
        @ConfigOption.Color(
                alpha = true,
                presets = {
                        0xB2FF5555, 0xB2FF55FF, 0xB2FFFF55, 0xB2FFFFFF,
                        0xB2FF0000, 0xB2AA0000, 0xB255FF55, 0xB2AAAAAA,
                        0xB2FFAA00, 0xB2FFFF00
                }
        )
        public static int INSTANT_SELL_HIGHLIGHT_COLOR = 0xB2FFFF00;

        @ConfigEntry(
                id = "order_status_highlight",
                translation = "bazaarutils.config.inventory.highlights.order_status_highlight.enabled.label"
        )
        @Comment(
                value = "Highlights the status of your Bazaar Orders by colouring their item of a representative color.",
                translation = "bazaarutils.config.inventory.highlights.order_status_highlight.enabled.hint"
        )
        @ConfigOption.Separator(value = "bazaarutils.config.inventory.highlights.order_status_highlight.separator.label")
        public static boolean ORDER_STATUS_HIGHLIGHT_TOGGLE = true;

        @ConfigEntry(
                id = "order_status_highlight:style",
                translation = "bazaarutils.config.inventory.highlights.order_status_highlight.style.label"
        )
        @Comment(
                value = "Determines how the status colors are rendered on your order slots.",
                translation = "bazaarutils.config.inventory.highlights.order_status_highlight.style.hint"
        )
        public static SlotHighlight.HighlightStyle ORDER_STATUS_HIGHLIGHT_STYLE = SlotHighlight.HighlightStyle.BACKGROUND;

        @ConfigEntry(
                id = "order_status_highlight:settled_color",
                translation = "bazaarutils.config.inventory.highlights.order_status_highlight.color.settled.label"
        )
        @Comment(
                value = "The color to highlight orders which have been fully filled or have expired and are awaiting flip or claim.",
                translation = "bazaarutils.config.inventory.highlights.order_status_highlight.color.settled.hint"
        )
        @ConfigOption.Color(alpha = true)
        public static int ORDER_STATUS_HIGHLIGHT_SETTLED_COLOR = 0xFFEEEEEE;

        @ConfigEntry(
                id = "order_status_highlight:competitive_color",
                translation = "bazaarutils.config.inventory.highlights.order_status_highlight.color.competitive.label"
        )
        @Comment(
                value = "The color to highlight orders which are the best offer to the market.",
                translation = "bazaarutils.config.inventory.highlights.order_status_highlight.color.competitive.hint"
        )
        @ConfigOption.Color(alpha = true)
        public static int ORDER_STATUS_HIGHLIGHT_COMPETITIVE_COLOR = 0xFF55FF55;

        @ConfigEntry(
                id = "order_status_highlight:matched_color",
                translation = "bazaarutils.config.inventory.highlights.order_status_highlight.color.matched.label"
        )
        @Comment(
                value = "The color to highlight orders which match the market price.",
                translation = "bazaarutils.config.inventory.highlights.order_status_highlight.color.matched.hint"
        )
        @ConfigOption.Color(alpha = true)
        public static int ORDER_STATUS_HIGHLIGHT_MATCHED_COLOR = 0xFFFFFF55;

        @ConfigEntry(
                id = "order_status_highlight:outbid_color",
                translation = "bazaarutils.config.inventory.highlights.order_status_highlight.color.outbid.label"
        )
        @Comment(
                value = "The color to highlight orders which are below the market price.",
                translation = "bazaarutils.config.inventory.highlights.order_status_highlight.color.outbid.hint"
        )
        @ConfigOption.Color(alpha = true)
        public static int ORDER_STATUS_HIGHLIGHT_OUTBID_COLOR = 0xFFFF5555;

        @ConfigEntry(
                id = "order_status_highlight:self_outbid",
                translation = "bazaarutils.config.inventory.highlights.order_status_highlight.self_outbid.label"
        )
        @Comment(
                value = """
                    By default, your own volume at a price level doesn't count against you — so a spot you hold alone still shows as COMPETITIVE.
                    Enable this if you'd rather any shared price level report MATCHED regardless of who owns the volume.
                    """,
                translation = "bazaarutils.config.inventory.highlights.order_status_highlight.self_outbid.hint"
        )
        @ConfigOption.SearchTerm({"self outbid", "competitive", "matched"})
        @ShowIf(AdvancedConfigurationMode.class)
        public static boolean ORDER_STATUS_SELF_OUTBID_TOGGLE = false;

        @ConfigEntry(
                id = "order_coop_highlight",
                translation = "bazaarutils.config.inventory.highlights.order_coop_highlight.enabled.label"
        )
        @Comment(
                value = "Highlights Bazaar Orders placed by co-op members so they stand out from your own.",
                translation = "bazaarutils.config.inventory.highlights.order_coop_highlight.enabled.hint"
        )
        @ConfigOption.Separator(value = "bazaarutils.config.inventory.highlights.order_coop_highlight.separator.label")
        public static boolean ORDER_COOP_HIGHLIGHT_TOGGLE = true;

        @ConfigEntry(
                id = "order_coop_highlight:style",
                translation = "bazaarutils.config.inventory.highlights.order_coop_highlight.style.label"
        )
        @Comment(
                value = "Determines how the co-op highlight color is rendered on matching order slots.",
                translation = "bazaarutils.config.inventory.highlights.order_coop_highlight.style.hint"
        )
        @ShowIf(AdvancedConfigurationMode.class)
        public static SlotHighlight.HighlightStyle ORDER_COOP_HIGHLIGHT_STYLE = SlotHighlight.HighlightStyle.BORDER;

        @ConfigEntry(
                id = "order_coop_highlight:color",
                translation = "bazaarutils.config.inventory.highlights.order_coop_highlight.color.label"
        )
        @Comment(
                value = "The color used to highlight orders placed by co-op members.",
                translation = "bazaarutils.config.inventory.highlights.order_coop_highlight.color.hint"
        )
        @ConfigOption.Color(alpha = true)
        public static int ORDER_COOP_HIGHLIGHT_COLOR = 0xFF55FFFF;
    }

    @Category(RestrictionRules.ID)
    @ConfigInfo(
            title = "Restrictions Rules",
            titleTranslation = "bazaarutils.config.inventory.restrictions.category.label"
    )
    public static final class RestrictionRules {
        private RestrictionRules() {}

        public static final String ID = "restrictions";
        @ConfigEntry(
                id = "enabled",
                translation = "bazaarutils.config.inventory.restrictions.enabled.label"
        )
        @Comment(
                value = "Locks selected Bazaar buttons based on inventory or action criteria to prevent accidental market actions.",
                translation = "bazaarutils.config.inventory.restrictions.enabled.hint"
        )
        @ConfigOption.Separator(value = "bazaarutils.config.inventory.restrictions.separator.label")
        public static boolean RESTRICTIONS_TOGGLE = true;

        @ConfigEntry(
                id = "features",
                translation = "bazaarutils.config.inventory.restrictions.features.label"
        )
        @Comment(
                value = "The inventory buttons for which restrictions are enabled.",
                translation = "bazaarutils.config.inventory.restrictions.features.hint"
        )
        @ConfigOption.Select("bazaarutils.ui.selector.select")
        public static RestrictionFeature[] RESTRICTIONS_ENABLED_FEATURES = new RestrictionFeature[]{};

        @ConfigEntry(
                id = "clicks_required",
                translation = "bazaarutils.config.inventory.restrictions.clicks_required.label"
        )
        @Comment(
                value = "The number of clicks required on the feature button to confirm the action.",
                translation = "bazaarutils.config.inventory.restrictions.clicks_required.hint"
        )
        public static int RESTRICTIONS_CLICKS_OVERRIDE = 3;

        @ConfigEntry(
                id = "numeric_restrictions",
                translation = "bazaarutils.config.inventory.restrictions.rules.numeric.label"
        )
        @Comment(
                value = "Rules checking numeric conditions (e.g., total items or coins) to restrict targeted actions.",
                translation = "bazaarutils.config.inventory.restrictions.rules.numeric.hint"
        )
        @ConfigOption.Separator(
                value = "bazaarutils.config.inventory.restrictions.rules.separator.label",
                description = "bazaarutils.config.inventory.restrictions.rules.separator.hint"
        )
        public static final List<DoubleRestrictionControl> RESTRICTIONS_NUMERIC_RULES =
                new ArrayList<>(List.of((new DoubleRestrictionControl(NumericRestrictBy.PRICE, 0))));

        @ConfigEntry(
                id = "string_restrictions",
                translation = "bazaarutils.config.inventory.restrictions.rules.string.label"
        )
        @Comment(
                value = "Rules checking specific item names or types to restrict targeted actions.",
                translation = "bazaarutils.config.inventory.restrictions.rules.string.hint"
        )
        public static final List<StringRestrictionControl> RESTRICTIONS_STRING_RULES = new ArrayList<>();

        public static List<RestrictionControl<?>> restrictors(RestrictionTarget target) {
            return Stream.concat(RESTRICTIONS_NUMERIC_RULES.stream(), RESTRICTIONS_STRING_RULES.stream())
                    .filter(rule -> rule.appliesTo(target))
                    .collect(Collectors.toList());
        }
    }
}
