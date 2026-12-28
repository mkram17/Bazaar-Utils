package com.github.mkram17.bazaarutils.utils.bazaar.gui;

import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.BuyOrderLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.InstantLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OrderOptionsLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OrdersPageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OverviewLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.ProductLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.SellOfferLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.SettingsLayouts;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.ScreenLayout;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * External lazy registry binding every concrete {@link BazaarScreenType} 1:1 to its
 * {@link ScreenLayout} descriptor without introducing enum {@code <clinit>} circularity.
 */
public final class BazaarLayouts {
    private static final class Holder {
        static final List<ScreenLayout<BazaarScreenType>> ALL = List.of(
                OverviewLayouts.Main.INSTANCE,
                OverviewLayouts.Search.INSTANCE,
                OverviewLayouts.SearchSign.INSTANCE,
                ProductLayouts.Catalog.INSTANCE,
                ProductLayouts.Page.INSTANCE,
                ProductLayouts.Graphs.INSTANCE,
                InstantLayouts.Buy.INSTANCE,
                InstantLayouts.BuyCustomAmountSign.INSTANCE,
                InstantLayouts.Sell.INSTANCE,
                InstantLayouts.SellProductConfirm.INSTANCE,
                InstantLayouts.SellCatalogConfirm.INSTANCE,
                BuyOrderLayouts.Amount.INSTANCE,
                BuyOrderLayouts.CustomAmountSign.INSTANCE,
                BuyOrderLayouts.Price.INSTANCE,
                BuyOrderLayouts.CustomPriceSign.INSTANCE,
                BuyOrderLayouts.Confirm.INSTANCE,
                SellOfferLayouts.Amount.INSTANCE,
                SellOfferLayouts.CustomAmountSign.INSTANCE,
                SellOfferLayouts.Price.INSTANCE,
                SellOfferLayouts.CustomPriceSign.INSTANCE,
                SellOfferLayouts.Confirm.INSTANCE,
                OrdersPageLayout.INSTANCE,
                OrderOptionsLayouts.SellOffer.INSTANCE,
                OrderOptionsLayouts.PendingBuyOrder.INSTANCE,
                OrderOptionsLayouts.CompletedBuyOrder.INSTANCE,
                OrderOptionsLayouts.FlipPriceSign.INSTANCE,
                SettingsLayouts.Main.INSTANCE,
                SettingsLayouts.InstasellIgnoreList.INSTANCE);

        static final Map<BazaarScreenType, ScreenLayout<BazaarScreenType>> BY_SCREEN = buildMap();

        private static @NotNull Map<BazaarScreenType, ScreenLayout<BazaarScreenType>> buildMap() {
            EnumMap<BazaarScreenType, ScreenLayout<BazaarScreenType>> map = new EnumMap<>(BazaarScreenType.class);
            for (ScreenLayout<BazaarScreenType> layout : ALL) {
                BazaarScreenType type = layout.getScreen();
                ScreenLayout<BazaarScreenType> previous = map.put(type, layout);
                if (previous != null) {
                    throw new IllegalStateException(
                            "Duplicate ScreenLayout for " + type + ": " + previous + " and " + layout);
                }
            }
            return Map.copyOf(map);
        }
    }

    private static final Map<Class<?>, ScreenMatcher<BazaarScreenType>> SCREENS_BY_CAPABILITY = new ConcurrentHashMap<>();

    private BazaarLayouts() {}

    public static <L extends ScreenLayout<BazaarScreenType>> @NotNull ScreenMatcher<BazaarScreenType> screensOf(
            @NotNull Class<L> capability) {
        return SCREENS_BY_CAPABILITY.computeIfAbsent(capability, key -> {
            EnumSet<BazaarScreenType> matched = EnumSet.noneOf(BazaarScreenType.class);
            for (ScreenLayout<BazaarScreenType> layout : Holder.ALL) {
                if (key.isInstance(layout)) {
                    matched.add(layout.getScreen());
                }
            }
            return ScreenMatcher.of(BazaarScreenType.class, matched);
        });
    }

    public static @NotNull Optional<ScreenLayout<BazaarScreenType>> forScreen(@NotNull BazaarScreenType type) {
        return Optional.ofNullable(Holder.BY_SCREEN.get(type));
    }

    public static @NotNull Optional<ScreenLayout<BazaarScreenType>> forContext(@Nullable ScreenContext context) {
        if (context == null) return Optional.empty();
        return context.type()
                .filter(BazaarScreenType.class::isInstance)
                .map(BazaarScreenType.class::cast)
                .flatMap(BazaarLayouts::forScreen);
    }

    public static <L extends ScreenLayout<BazaarScreenType>> @NotNull Optional<L> as(
            @Nullable ScreenContext context,
            @NotNull Class<L> type) {
        return forContext(context)
                .filter(type::isInstance)
                .map(type::cast);
    }

    public static @NotNull List<ScreenLayout<BazaarScreenType>> all() {
        return Holder.ALL;
    }
}
