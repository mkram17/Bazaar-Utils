package com.github.mkram17.bazaarutils.testsupport.features.gui.inventory.restrictions;

import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.RestrictionTarget;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.DoubleRestrictionControl;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.NumericRestrictBy;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.StringRestrictionControl;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.components.SellableItemList;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** Shared fluent builders and Bazaar button fixtures for restriction helper and feature tests. */
public final class RestrictionFixtures {
    private RestrictionFixtures() {}

    // ── Public API ────────────────────────────────────────────────────────

    public static @NotNull DoubleRuleBuilder priceAbove(double threshold) {
        return new DoubleRuleBuilder(NumericRestrictBy.PRICE, threshold);
    }

    public static @NotNull DoubleRuleBuilder volumeAbove(double threshold) {
        return new DoubleRuleBuilder(NumericRestrictBy.VOLUME, threshold);
    }

    public static @NotNull StringRuleBuilder named(@NotNull String itemName) {
        return new StringRuleBuilder(itemName);
    }

    public static @NotNull OrderInfo order(
            @NotNull String displayName,
            @NotNull String productId,
            double pricePerItem,
            int volume
    ) {
        return OrderInfo.of(displayName, productId, TransactionType.Side.BUY, pricePerItem, volume, true);
    }

    public static @NotNull SellableItemList.OtherItems otherItems(int volume, double totalValue) {
        return new SellableItemList.OtherItems(volume, totalValue);
    }

    public static @NotNull ItemStack instantSellChest(String... lore) {
        return ItemInfoFixtures.itemStack(Items.CHEST, "Sell Inventory Now", lore);
    }

    public static @NotNull ItemStack instantSellEssenceChest(String... lore) {
        return ItemInfoFixtures.itemStack(Items.CHEST, "Sell Essence Now", lore);
    }

    public static @NotNull ItemStack productSellInstantlyHopper(String... lore) {
        return ItemInfoFixtures.itemStack(Items.HOPPER, "Sell Instantly", lore);
    }

    public static @NotNull ItemStack sellSacksCauldron(String... lore) {
        return ItemInfoFixtures.itemStack(Items.CAULDRON, "Sell Sacks Now", lore);
    }

    public static @NotNull List<Component> mutableLore(String... lines) {
        List<Component> lore = new ArrayList<>(lines.length);
        for (String line : lines) {
            lore.add(Component.literal(line));
        }

        return lore;
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    public static final class DoubleRuleBuilder {
        private final NumericRestrictBy rule;
        private final double threshold;

        private @Nullable RestrictionTarget[] targets;

        private DoubleRuleBuilder(@NotNull NumericRestrictBy rule, double threshold) {
            this.rule = rule;
            this.threshold = threshold;
        }

        public @NotNull DoubleRuleBuilder targets(@NotNull RestrictionTarget... targets) {
            this.targets = targets.clone();
            return this;
        }

        public @NotNull DoubleRestrictionControl build() {
            DoubleRestrictionControl control = new DoubleRestrictionControl(rule, threshold);
            if (targets != null) {
                control.setTargets(targets.clone());
            }

            return control;
        }
    }

    public static final class StringRuleBuilder {
        private final String itemName;

        private @Nullable RestrictionTarget[] targets;

        private StringRuleBuilder(@NotNull String itemName) {
            this.itemName = itemName;
        }

        public @NotNull StringRuleBuilder targets(@NotNull RestrictionTarget... targets) {
            this.targets = targets.clone();
            return this;
        }

        public @NotNull StringRestrictionControl build() {
            StringRestrictionControl control = new StringRestrictionControl(itemName);
            if (targets != null) {
                control.setTargets(targets.clone());
            }

            return control;
        }
    }
}
