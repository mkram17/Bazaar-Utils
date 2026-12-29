package com.github.mkram17.bazaarutils.features.gui.inventory.restrictions;

import com.github.mkram17.bazaarutils.config.features.gui.InventoryConfig;
import com.github.mkram17.bazaarutils.data.RenderedOrdersAPI;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.CoopRestrictionControl;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.RestrictionControl;
import com.github.mkram17.bazaarutils.utils.bazaar.MultiRestrictionHelper;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OrdersPageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.world.Container;
import org.jspecify.annotations.NullMarked;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@NullMarked
@AbstractItemModifier.Modifier
public class OrderCoopRestrictions extends MultiRestrictionHelper<OrderCoopRestrictions.OrderCoopState> {
    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarScreenMatcher.of(BazaarScreenType.ORDERS_PAGE);

    public OrderCoopRestrictions() {
        super("Order Coop Restrictions");
    }

    @Override
    public boolean isEnabled() {
        return InventoryConfig.RestrictionRules.RESTRICTIONS_TOGGLE
                && RestrictionFeature.isEnabled(RestrictionFeature.COOP_ORDERS);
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
        return List.of();
    }

    @Override
    protected String getMessagePrefix() {
        return "Co-op order protected:";
    }

    @Override
    protected boolean isActionGated(ContainerAction action) {
        return OrdersPageLayout.ORDER_GRID.acceptsAction(action);
    }

    @Override
    protected Optional<OrderCoopState> makeState(ContainerLoadedEvent event) {
        if (!RenderedOrdersAPI.isOpen()) return Optional.empty();

        Int2ObjectMap<Order> bySlot = RenderedOrdersAPI.bySlot();
        if (bySlot.isEmpty()) return Optional.empty();

        Container container = event.getContainer();
        Map<ItemInfo, Order> ordersByItem = new LinkedHashMap<>();
        for (int i = 0; i < container.getContainerSize(); i++) {
            Order order = bySlot.get(i);
            if (order == null) continue;

            ordersByItem.put(new ItemInfo(i, container.getItem(i)), order);
        }

        return ordersByItem.isEmpty()
                ? Optional.empty()
                : Optional.of(new OrderCoopState(Map.copyOf(ordersByItem)));
    }

    @Override
    protected Map<ItemInfo, List<RestrictionControl<?>>> computeRestrictions(OrderCoopState state) {
        Map<ItemInfo, List<RestrictionControl<?>>> restrictions = new LinkedHashMap<>();

        for (Map.Entry<ItemInfo, Order> entry : state.ordersByItem().entrySet()) {
            Order order = entry.getValue();
            List<RestrictionControl<?>> triggered = order.attribution() instanceof OrderAttribution.CoopPeer peer
                    ? List.of(CoopRestrictionControl.of(peer))
                    : List.of();

            restrictions.put(entry.getKey(), triggered);
        }

        return restrictions;
    }

    public record OrderCoopState(Map<ItemInfo, Order> ordersByItem) {}
}
