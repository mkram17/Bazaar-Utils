package com.github.mkram17.bazaarutils.features.gui.inventory;

import com.github.mkram17.bazaarutils.config.features.gui.InventoryConfig;
import com.github.mkram17.bazaarutils.utils.Result;
import com.github.mkram17.bazaarutils.data.RenderedOrdersAPI;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.annotations.modules.ItemModifier;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OrdersPageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import com.github.mkram17.bazaarutils.utils.minecraft.item.SlotHighlight;
import com.github.mkram17.bazaarutils.utils.minecraft.item.StackStateCache;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.DebuggableItemModifier;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.NotNull;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;

@ItemModifier
public class OrderCoopHighlight implements SlotHighlight, DebuggableItemModifier {
    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarScreenMatcher.of(BazaarScreenType.ORDERS_PAGE);
    private static final EnumSet<SlotZone> SLOT_ZONES = EnumSet.of(SlotZone.TOP_CONTAINER);

    private final StackStateCache<Boolean> cache = StackStateCache.of(RenderedOrdersAPI::generation);

    public OrderCoopHighlight() {}

    @Override
    public int getPriority() {
        return Priority.HIGH;
    }

    @Override
    public boolean isEnabled() {
        return InventoryConfig.ORDER_COOP_HIGHLIGHT_TOGGLE;
    }

    @Override
    public HighlightStyle getHighlightStyle() {
        return InventoryConfig.ORDER_COOP_HIGHLIGHT_STYLE;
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
    public Optional<Integer> highlightColor(ItemStack stack, @Nullable Slot slot) {
        return isCoopPeerOrder(stack, slot)
                ? Optional.of(InventoryConfig.ORDER_COOP_HIGHLIGHT_COLOR)
                : Optional.empty();
    }

    @Override
    public boolean isDebugEnabled() {
        return OrderStatusHighlight.isDebugTooltipEnabled();
    }

    @Override
    public boolean appliesToDebug(ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) {
        return resolveOrder(slot).isPresent();
    }

    @Override
    public Result appendDebugTooltip(ItemStack stack, List<Component> tooltip, @Nullable Slot slot, @Nullable ScreenContext context) {
        Order order = resolveOrder(slot).orElse(null);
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

    private boolean isCoopPeerOrder(@NotNull ItemStack stack, @Nullable Slot slot) {
        if (slot == null) return false;

        return cache.get(stack, slot, OrderCoopHighlight::resolveCoopPeer).orElse(false);
    }

    private static @NotNull Optional<Order> resolveOrder(@Nullable Slot slot) {
        if (slot == null || !OrdersPageLayout.ORDER_GRID.contains(slot.getContainerSlot(), slot.container.getContainerSize())) {
            return Optional.empty();
        }
        return RenderedOrdersAPI.get(slot.getContainerSlot());
    }

    private static @NotNull Optional<Boolean> resolveCoopPeer(@NotNull ItemStack ignored, @NotNull Slot slot) {
        return resolveOrder(slot)
                .filter(order -> order.attribution().isConfirmedPeer())
                .map(_ -> Boolean.TRUE);
    }
}
