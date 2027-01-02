package com.github.mkram17.bazaarutils.features.gui.inventory.highlights;

import com.github.mkram17.bazaarutils.config.features.gui.InventoryConfig;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.Result;
import com.github.mkram17.bazaarutils.data.RenderedOrdersAPI;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyCurrentProfile;
import com.github.mkram17.bazaarutils.events.predicates.OnlyWhenEnabled;
import com.github.mkram17.bazaarutils.features.ItemModifiers;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OrdersPageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import com.github.mkram17.bazaarutils.utils.minecraft.item.SlotHighlight;
import com.github.mkram17.bazaarutils.utils.minecraft.item.StackStateCache;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.DebuggableItemModifier;

import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

@NullMarked
@AbstractItemModifier.Modifier
public class OrderCoopHighlight implements SlotHighlight, DebuggableItemModifier {
    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarScreenMatcher.of(BazaarScreenType.ORDERS_PAGE);
    private static final EnumSet<SlotZone> SLOT_ZONES = EnumSet.of(SlotZone.TOP_CONTAINER);

    private final StackStateCache<Boolean> cache = StackStateCache.of(RenderedOrdersAPI.generation());

    @Subscription(priority = Priority.LOW)
    @OnlyWhenEnabled
    @OnlyOnSkyBlock
    @OnlyCurrentProfile
    private void onUserOrderClaimed(UserOrderEvent.Claimed event) {
        if (event.getOrder().isTerminal() && RenderedOrdersAPI.isOpen()) {
            ItemModifiers.refresh(this);
        }
    }

    @Override
    public int getPriority() {
        return Priority.HIGH;
    }

    @Override
    public boolean isEnabled() {
        return InventoryConfig.Highlights.ORDER_COOP_HIGHLIGHT_TOGGLE;
    }

    @Override
    public HighlightStyle getHighlightStyle() {
        return InventoryConfig.Highlights.ORDER_COOP_HIGHLIGHT_STYLE;
    }

    @Override
    public ScreenMatcher<BazaarScreenType> screenConstraints() {
        return SCREENS;
    }

    @Override
    public EnumSet<SlotZone> getSlotZones() {
        return SLOT_ZONES;
    }

    @Override
    public boolean appliesTo(ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) {
        return isCoopPeerOrder(stack, slot);
    }

    @Override
    public OptionalInt highlightColor(ItemStack stack, @Nullable Slot slot) {
        return isCoopPeerOrder(stack, slot)
                ? OptionalInt.of(InventoryConfig.Highlights.ORDER_COOP_HIGHLIGHT_COLOR)
                : OptionalInt.empty();
    }

    @Override
    public boolean isDebugEnabled() {
        return OrderStatusHighlight.isDebugTooltipEnabled();
    }

    @Override
    public boolean appliesToDebug(ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) {
        return resolveOrder(slot) != null;
    }

    @Override
    public Result appendDebugTooltip(ItemStack stack, List<Component> tooltip, @Nullable Slot slot, @Nullable ScreenContext context) {
        Order order = resolveOrder(slot);
        if (order == null) return Result.UNMODIFIED;

        boolean expanded = DebuggableItemModifier.isAltDown();
        String status = order.attribution().isConfirmedPeer()
                ? "Co-op Highlight: peer"
                : "Co-op Highlight: clear";

        tooltip.add(Component.empty());
        tooltip.add(DebuggableItemModifier.debugHeader(status, expanded));

        if (expanded) {
            tooltip.add(DebuggableItemModifier.debugLine("Attrib", order.attribution().describe()));
            tooltip.add(DebuggableItemModifier.debugLine("Style", getHighlightStyle().name()));
        }

        return Result.HANDLED;
    }

    private boolean isCoopPeerOrder(ItemStack stack, @Nullable Slot slot) {
        if (slot == null) return false;

        return cache.get(stack, slot, OrderCoopHighlight::resolveCoopPeer).orElse(false);
    }

    private static @Nullable Order resolveOrder(@Nullable Slot slot) {
        if (slot == null || !OrdersPageLayout.ORDER_GRID.contains(slot.getContainerSlot(), slot.container.getContainerSize())) {
            return null;
        }

        return RenderedOrdersAPI.get(slot.getContainerSlot());
    }

    private static Optional<Boolean> resolveCoopPeer(ItemStack ignored, @Nullable Slot slot) {
        Order order = resolveOrder(slot);
        return order != null && order.attribution().isConfirmedPeer()
                ? Optional.of(Boolean.TRUE)
                : Optional.empty();
    }
}
