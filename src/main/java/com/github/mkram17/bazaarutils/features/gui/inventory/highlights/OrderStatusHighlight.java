package com.github.mkram17.bazaarutils.features.gui.inventory.highlights;

import com.github.mkram17.bazaarutils.config.features.gui.InventoryConfig;
import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.core.Result;
import com.github.mkram17.bazaarutils.data.RenderedOrdersAPI;
import com.github.mkram17.bazaarutils.utils.debug.DeveloperTool;
import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OrdersPageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PricingPosition;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import com.github.mkram17.bazaarutils.utils.minecraft.item.SlotHighlight;
import com.github.mkram17.bazaarutils.utils.minecraft.item.StackStateCache;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.DebuggableItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.LoreModifier;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugToggle;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;

@ItemModifier
public class OrderStatusHighlight implements LoreModifier, SlotHighlight, DebuggableItemModifier {
    @DeveloperTool
    public static final DebugToggle DEBUG_TOOLTIP = DeveloperTools.toggle(
            "tooltips/order_status",
            "Shows debug order matching and co-op highlight details on order item tooltips."
    );

    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarScreenMatcher.of(BazaarScreenType.ORDERS_PAGE);
    private static final EnumSet<SlotZone> SLOT_ZONES = EnumSet.of(SlotZone.TOP_CONTAINER);

    private final StackStateCache<ResolvedOrder> cache = StackStateCache.of(
            Generation.of(RenderedOrdersAPI::generation)
                    .and(() -> InventoryConfig.Highlights.ORDER_STATUS_SELF_OUTBID_TOGGLE));

    @Override
    public boolean isEnabled() {
        return InventoryConfig.Highlights.ORDER_STATUS_HIGHLIGHT_TOGGLE;
    }

    @Override
    public HighlightStyle getHighlightStyle() {
        return InventoryConfig.Highlights.ORDER_STATUS_HIGHLIGHT_STYLE;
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
        return resolve(stack, slot).flatMap(ResolvedOrder::highlight).isPresent();
    }

    @Override
    public OptionalInt highlightColor(ItemStack stack, @Nullable Slot slot) {
        var highlight = resolve(stack, slot).flatMap(ResolvedOrder::highlight).orElse(null);
        return highlight != null ? OptionalInt.of(highlight.color()) : OptionalInt.empty();
    }

    @Override
    public Result modifyLore(
            ItemStack stack,
            List<Component> lore,
            @Nullable Result previous,
            @Nullable Slot slot,
            @Nullable ScreenContext context
    ) {
        var entry = resolve(stack, slot).orElse(null);
        if (entry == null) return Result.UNMODIFIED;
        var highlight = entry.highlight().orElse(null);
        if (highlight == null) return Result.UNMODIFIED;

        return withMerger(lore, merger -> {
            merger.copy();

            merger.add(highlight.label());

            entry.outbidMarketPrice().ifPresent(price -> merger.add(styledText(
                    "Market Price: " + Util.getPrettyString(price),
                    highlight.color(), false)));

            return Result.HANDLED;
        });
    }

    @Override
    public boolean isDebugEnabled() {
        return isDebugTooltipEnabled();
    }

    @Override
    public boolean appliesToDebug(ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) {
        return resolve(stack, slot).isPresent();
    }

    @Override
    public Result appendDebugTooltip(ItemStack stack, List<Component> tooltip, @Nullable Slot slot, @Nullable ScreenContext context) {
        var entry = resolve(stack, slot).orElse(null);
        if (entry == null) return Result.UNMODIFIED;
        var order = entry.order();

        boolean expanded = DebuggableItemModifier.isAltDown();

        if (!tooltip.isEmpty()) {
            tooltip.set(0, tooltip.getFirst().copy().append(Component.literal(" #" + order.shortId())
                    .withStyle(style -> style
                            .withColor(ChatFormatting.DARK_GRAY)
                            .withBold(false)
                            .withUnderlined(false)
                            .withStrikethrough(false)
                            .withObfuscated(false)
                            .withItalic(false))));
        }

        tooltip.add(Component.empty());
        tooltip.add(DebuggableItemModifier.debugHeader("Order Data", expanded));

        if (expanded) {
            tooltip.add(DebuggableItemModifier.debugLine("Status", "%s (%d/%dx, claimed %d)".formatted(
                    order.status().describe(), order.filledAmount(), order.originalAmount(), order.claimedAmount())));

            String buyStr = formatMarketPrice(order.productId(), TransactionType.BUY_ORDER);
            String sellStr = formatMarketPrice(order.productId(), TransactionType.SELL_OFFER);
            tooltip.add(DebuggableItemModifier.debugLine("Price", "%s (Buy: %s, Sell: %s)".formatted(order.price().describe(), buyStr, sellStr)));

            tooltip.add(DebuggableItemModifier.debugLine("Slot", order.slotPosition().describe()));
            tooltip.add(DebuggableItemModifier.debugLine("Attrib", order.attribution().describe()));
        }

        return Result.HANDLED;
    }

    public static boolean isDebugTooltipEnabled() {
        return DEBUG_TOOLTIP.get();
    }

    private @NotNull Optional<ResolvedOrder> resolve(@NotNull ItemStack stack, @Nullable Slot slot) {
        if (slot == null) return Optional.empty();
        return cache.resolve(stack, slot, OrderStatusHighlight::computeState);
    }

    private static @NotNull String formatMarketPrice(@NotNull String productId, @NotNull TransactionType transaction) {
        OptionalDouble price = PriceInfo.marketPrice(productId, transaction);

        return price.isPresent() ? Describable.formatPrice(price.getAsDouble()) : "—";
    }

    private static @Nullable Optional<ResolvedOrder> computeState(@NotNull ItemStack ignored, @NotNull Slot slot, @NotNull Optional<ResolvedOrder> previous) {
        if (!OrdersPageLayout.ORDER_GRID.contains(slot.getContainerSlot(), slot.container.getContainerSize())) {
            return Optional.empty();
        }
        Order order = RenderedOrdersAPI.get(slot.getContainerSlot()).orElse(null);
        if (order == null) return Optional.empty();

        boolean selfOutbid = InventoryConfig.Highlights.ORDER_STATUS_SELF_OUTBID_TOGGLE;
        if (previous.isPresent()
                && previous.get().selfOutbid() == selfOutbid
                && previous.get().order().id().equals(order.id())
                && previous.get().order().status().equals(order.status())) {
            return Optional.of(previous.get().withOrder(order));
        }

        Optional<HighlightState> highlight = HighlightState.create(order);
        OptionalDouble outbidMarketPrice = highlight
                .filter(state -> state instanceof HighlightState.Unsettled(var pos) && pos == PricingPosition.OUTBID)
                .map(ignoredState -> PriceInfo.marketPrice(
                        order.productId(),
                        TransactionType.of(order.side(), TransactionType.Method.ORDER)))
                .orElse(OptionalDouble.empty());

        return Optional.of(new ResolvedOrder(order, selfOutbid, highlight, outbidMarketPrice));
    }

    private static @NotNull Component styledText(@NotNull String content, int rgb, boolean bold) {
        return Component.literal(content)
                .setStyle(Style.EMPTY
                        .withColor(TextColor.fromRgb(rgb))
                        .withBold(bold)
                        .withItalic(false));
    }

    private sealed interface HighlightState permits
            HighlightState.Unsettled,
            HighlightState.Settled {
        static @NotNull Optional<HighlightState> create(@NotNull Order order) {
            return switch (order.status()) {
                case OrderStatus.Set _, OrderStatus.Partial _ -> order.position(RenderedOrdersAPI.orders(), InventoryConfig.Highlights.ORDER_STATUS_SELF_OUTBID_TOGGLE).map(Unsettled::new);
                case OrderStatus.Settled settled -> Optional.of(new Settled(settled));
                case OrderStatus.Cancelled _, OrderStatus.Claimed _ -> Optional.empty();
            };
        }

        /** The slot's highlight color, in whichever channel this state targets. */
        int color();

        /** The label this state contributes to the item's lore. */
        Component label();

        /** Mirrors {@link OrderStatus.BookState}: still resting in the live book. */
        record Unsettled(@NotNull PricingPosition position) implements HighlightState {
            @Override
            public int color() {
                return switch (position) {
                    case COMPETITIVE -> InventoryConfig.Highlights.ORDER_STATUS_HIGHLIGHT_COMPETITIVE_COLOR;
                    case MATCHED -> InventoryConfig.Highlights.ORDER_STATUS_HIGHLIGHT_MATCHED_COLOR;
                    case OUTBID -> InventoryConfig.Highlights.ORDER_STATUS_HIGHLIGHT_OUTBID_COLOR;
                };
            }

            @Override
            public Component label() {
                return switch (position) {
                    case COMPETITIVE -> styledText("COMPETITIVE", color(), true);
                    case MATCHED -> styledText("MATCHED", color(), true);
                    case OUTBID -> styledText("OUTBID", color(), true);
                };
            }
        }

        /** Mirrors {@link OrderStatus.Settled}: left the live book, still actionable. */
        record Settled(@NotNull OrderStatus.Settled status) implements HighlightState {
            @Override
            public int color() {
                return InventoryConfig.Highlights.ORDER_STATUS_HIGHLIGHT_SETTLED_COLOR;
            }

            @Override
            public Component label() {
                return switch (status) {
                    case OrderStatus.Filled _ -> styledText("FILLED", color(), true);
                    case OrderStatus.Expired _ -> styledText("EXPIRED", color(), true);
                };
            }
        }
    }

    private record ResolvedOrder(
            @NotNull Order order,
            boolean selfOutbid,
            @NotNull Optional<HighlightState> highlight,
            @NotNull OptionalDouble outbidMarketPrice
    ) {
        @NotNull ResolvedOrder withOrder(@NotNull Order updated) {
            return new ResolvedOrder(updated, selfOutbid, highlight, outbidMarketPrice);
        }
    }
}
