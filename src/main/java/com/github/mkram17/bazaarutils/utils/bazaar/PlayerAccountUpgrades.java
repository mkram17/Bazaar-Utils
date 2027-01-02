package com.github.mkram17.bazaarutils.utils.bazaar;

import com.github.mkram17.bazaarutils.config.util.api.TranslatableEnum;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRate;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;

import lombok.Getter;
import org.jspecify.annotations.NullMarked;

@NullMarked
public class PlayerAccountUpgrades {

    @GenerateCodec
    public enum BazaarFlipper implements TranslatableEnum.WithLabelTooltip {
        NOT_UPGRADED(TaxRate.ofPercent(1.25), 14),
        FIRST_TIER(TaxRate.ofPercent(1.125), 21),
        SECOND_TIER(TaxRate.ofPercent(1.0), 28);

        @Getter
        public final TaxRate baseTax;

        @Getter
        public final int maxBazaarOrders;

        BazaarFlipper(TaxRate baseTax, int maxBazaarOrders) {
            this.baseTax = baseTax;
            this.maxBazaarOrders = maxBazaarOrders;
        }

        @Override
        public String translationPrefix() {
            return "bazaarutils.hypixel.account_upgrades.bazaar_flipper";
        }
    }
}
