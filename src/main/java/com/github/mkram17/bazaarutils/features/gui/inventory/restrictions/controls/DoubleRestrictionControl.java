package com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls;

import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.RestrictionTarget;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.teamresourceful.resourcefulconfig.api.annotations.Comment;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigEntry;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigObject;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigOption;
import com.teamresourceful.resourcefulconfig.api.types.info.ListEntryInfoProvider;
import lombok.Getter;
import lombok.Setter;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.NullMarked;

import java.util.Arrays;
import java.util.Locale;

@NullMarked
@Getter
@Setter
@ConfigObject
public final class DoubleRestrictionControl implements RestrictionControl<NumericRestrictBy>, ListEntryInfoProvider {
    @ConfigEntry(
            id = "rule",
            translation = "bazaarutils.config.inventory.restrictions.rule.numeric.type.label"
    )
    @Comment(
            value = "Whether the restriction triggers on total coin value or item quantity",
            translation = "bazaarutils.config.inventory.restrictions.rule.numeric.type.hint"
    )
    @ConfigOption.SearchTerm({"price", "volume", "coins", "quantity", "restriction", "type"})
    public NumericRestrictBy rule;

    @ConfigEntry(
            id = "amount",
            translation = "bazaarutils.config.inventory.restrictions.rule.numeric.threshold.label"
    )
    @Comment(
            value = "The threshold value above which the restriction will trigger",
            translation = "bazaarutils.config.inventory.restrictions.rule.numeric.threshold.hint"
    )
    public double amount;

    @ConfigEntry(
            id = "targets",
            translation = "bazaarutils.config.inventory.restrictions.rule.targets.label"
    )
    @Comment(
            value = "The features for which this rule is enabled",
            translation = "bazaarutils.config.inventory.restrictions.rule.targets.hint"
    )
    @ConfigOption.Select("bazaarutils.ui.selector.select")
    public RestrictionTarget[] targets = new RestrictionTarget[] {
            RestrictionTarget.INSTANT_SELL,
            RestrictionTarget.SELL_SACKS
    };

    public DoubleRestrictionControl(NumericRestrictBy rule, double amount) {
        this.rule = rule;
        this.amount = amount;
    }

    public DoubleRestrictionControl() {
        this(NumericRestrictBy.PRICE, 0);
    }

    /** Uses total coin value or item quantity; equality with the threshold does not restrict. */
    @Override
    public boolean shouldRestrict(OrderInfo item) {
        return switch (rule) {
            case PRICE -> item.getPricePerItem() * item.getVolume() > amount;
            case VOLUME -> item.getVolume() > amount;
        };
    }

    @Override
    public String describeRule() {
        return switch (rule) {
            case PRICE -> "PRICE > " + amount;
            case VOLUME -> "VOLUME > " + amount;
        };
    }

    @Override
    public Component getTitle(int index) {
        return Component.literal(switch (rule) {
            case PRICE -> "Blocks if total price > " + amount;
            case VOLUME -> "Blocks if volume held > " + amount;
        });
    }

    @Override
    public Component getDescription(int index) {
        return Component.literal("Applies to: " + formatTargets());
    }
}