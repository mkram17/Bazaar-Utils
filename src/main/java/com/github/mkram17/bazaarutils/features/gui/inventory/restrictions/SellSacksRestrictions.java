package com.github.mkram17.bazaarutils.features.gui.inventory.restrictions;

import com.github.mkram17.bazaarutils.config.features.gui.InventoryConfig;
import com.github.mkram17.bazaarutils.data.SellableAPI;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.RestrictionControl;
import com.github.mkram17.bazaarutils.utils.bazaar.SingleRestrictionHelper;
import com.github.mkram17.bazaarutils.utils.bazaar.components.SellableItemList;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.SellableLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;

import net.minecraft.world.inventory.Slot;
import org.jspecify.annotations.NullMarked;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@NullMarked
@AbstractItemModifier.Modifier
public class SellSacksRestrictions extends SingleRestrictionHelper<SellSacksRestrictions.SellSacksState> {
    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarLayouts.screensOf(SellableLayout.class);

    public SellSacksRestrictions() {
        super("Sell Sacks Restrictions");
    }

    @Override
    public boolean isEnabled() {
        return InventoryConfig.RestrictionRules.RESTRICTIONS_TOGGLE
                && RestrictionFeature.isEnabled(RestrictionFeature.SELL_SACKS);
    }

    @Override
    public ScreenMatcher<BazaarScreenType> screenConstraints() {
        return SCREENS;
    }

    @Override
    protected int getClicksOverride() {
        return InventoryConfig.RestrictionRules.RESTRICTIONS_CLICKS_OVERRIDE;
    }

    @Override
    protected List<RestrictionControl<?>> getRestrictors() {
        return InventoryConfig.RestrictionRules.restrictors(RestrictionTarget.SELL_SACKS);
    }

    @Override
    protected String getMessagePrefix() {
        return "Sell sacks protected by rules:";
    }

    @Override
    protected boolean matchesPreloadSlot(Slot slot, ScreenContext context) {
        return BazaarLayouts.as(context, SellableLayout.class)
                .flatMap(SellableLayout::getSellSacksSpec)
                .map(spec -> spec.contains(slot.getContainerSlot(), slot.container.getContainerSize()))
                .orElse(false);
    }

    @Override
    protected Optional<SellSacksState> makeState(ContainerLoadedEvent event) {
        if (!SellableAPI.SellSacks.hasResult()) return Optional.empty();

        ScreenContext context = event.asContext();

        Optional<ItemInfo> sellSacksItem = BazaarLayouts.as(context, SellableLayout.class)
                .flatMap(layout -> layout.resolveSellSacks(context));

        if (sellSacksItem.isEmpty()) return Optional.empty();

        List<OrderInfo> items = SellableAPI.SellSacks.orders();
        Optional<SellableItemList.OtherItems> otherItems = SellableAPI.SellSacks.otherItems();

        Set<RestrictionControl<?>> triggered = new LinkedHashSet<>(getRestrictors().stream()
                .filter(control -> control.anyMatch(items))
                .toList());

        otherItems.ifPresent(other -> triggered.addAll(collectOtherItemsTriggered(other)));

        return Optional.of(new SellSacksState(sellSacksItem.get(), List.copyOf(triggered)));
    }

    public record SellSacksState(
            ItemInfo targetItem,
            List<RestrictionControl<?>> triggeredRestrictors
    ) implements SingleRestrictionHelper.RestrictionState {}
}
