package com.github.mkram17.bazaarutils.utils.bazaar;

import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRate;
import com.github.mkram17.bazaarutils.utils.codecs.EnumCodec;
import com.mojang.serialization.Codec;
import com.teamresourceful.resourcefulconfig.api.types.info.TooltipProvider;
import com.teamresourceful.resourcefulconfig.api.types.info.Translatable;
import lombok.Getter;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

public class PlayerAccountUpgrades {

    public enum BazaarFlipper implements TooltipProvider, Translatable {
        NOT_UPGRADED(TaxRate.ofPercent(1.25), 14) {
            @Override
            public @NotNull String getTranslationKey() {
                return "bazaarutils.hypixel.account_upgrades.bazaar_flipper.not_upgraded.label";
            }
            @Override
            public @NotNull Component getTooltip() {
                return Component.translatable("bazaarutils.hypixel.account_upgrades.bazaar_flipper.not_upgraded.label");
            }
        },
        FIRST_TIER(TaxRate.ofPercent(1.125), 21) {
            @Override
            public @NotNull String getTranslationKey() {
                return "bazaarutils.hypixel.account_upgrades.bazaar_flipper.first_tier.label";
            }
            @Override
            public @NotNull Component getTooltip() {
                return Component.translatable("bazaarutils.hypixel.account_upgrades.bazaar_flipper.first_tier.label");
            }
        },
        SECOND_TIER(TaxRate.ofPercent(1.0), 28) {
            @Override
            public @NotNull String getTranslationKey() {
                return "bazaarutils.hypixel.account_upgrades.bazaar_flipper.second_tier.label";
            }
            @Override
            public @NotNull Component getTooltip() {
                return Component.translatable("bazaarutils.hypixel.account_upgrades.bazaar_flipper.second_tier.label");
            }
        };

        @Getter
        public final @NotNull TaxRate baseTax;

        @Getter
        public final int maxBazaarOrders;

        BazaarFlipper(@NotNull TaxRate baseTax, int maxBazaarOrders) {
            this.baseTax = baseTax;
            this.maxBazaarOrders = maxBazaarOrders;
        }

        @Override
        public abstract @NotNull String getTranslationKey();

        public static final Codec<BazaarFlipper> CODEC = EnumCodec.of(BazaarFlipper.class);
    }
}