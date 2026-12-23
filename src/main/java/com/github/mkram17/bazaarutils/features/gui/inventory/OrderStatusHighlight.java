package com.github.mkram17.bazaarutils.features.gui.inventory;

import com.github.mkram17.bazaarutils.config.features.gui.InventoryConfig;
import com.github.mkram17.bazaarutils.data.RenderedOrdersAPI;
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.GenerationKeyed;
import com.github.mkram17.bazaarutils.utils.Result;
import com.github.mkram17.bazaarutils.utils.debug.DeveloperTool;
import com.github.mkram17.bazaarutils.utils.annotations.modules.ItemModifier;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PricingPosition;
import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.item.SlotHighlight;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.DebuggableItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.LoreModifier;
import com.google.common.collect.MapMaker;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.item.VisualItemAccessorKt;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugToggle;

import java.util.*;
import java.util.concurrent.ConcurrentMap;

@ItemModifier
public class OrderStatusHighlight implements LoreModifier, SlotHighlight, DebuggableItemModifier {
    @DeveloperTool
    public static final DebugToggle DEBUG_TOOLTIP = DeveloperTools.toggle(
            "tooltips/order_status",
            "Shows debug order matching details on order item tooltips."
    );

    private sealed interface HighlightState permits
            HighlightState.Unsettled,
            HighlightState.Settled {
        static @NotNull Optional<HighlightState> create(@NotNull Order order) {
            return switch (order.status()) {
                case OrderStatus.Set _, OrderStatus.Partial _ -> order.position(RenderedOrdersAPI.orders(), InventoryConfig.ORDER_STATUS_SELF_OUTBID_TOGGLE).map(Unsettled::new);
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
                    case COMPETITIVE -> InventoryConfig.ORDER_STATUS_HIGHLIGHT_COMPETITIVE_COLOR;
                    case MATCHED -> InventoryConfig.ORDER_STATUS_HIGHLIGHT_MATCHED_COLOR;
                    case OUTBID -> InventoryConfig.ORDER_STATUS_HIGHLIGHT_OUTBID_COLOR;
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
                return InventoryConfig.ORDER_STATUS_HIGHLIGHT_SETTLED_COLOR;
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

    private record CachedState(
            @NotNull GenerationKeyed.Token generation,
            @Nullable Order order,
            @NotNull Optional<HighlightState> highlight,
            @NotNull OptionalDouble outbidMarketPrice
    ) {
        static final CachedState EMPTY = new CachedState(GenerationKeyed.Token.initial(), null, Optional.empty(), OptionalDouble.empty());
    }

    private final ConcurrentMap<ItemStack, CachedState> cache = new MapMaker().weakKeys().makeMap();

    @Override
    public boolean isEnabled() {
        return InventoryConfig.ORDER_STATUS_HIGHLIGHT_TOGGLE;
    }

    @Override
    public HighlightStyle getHighlightStyle() {
        return InventoryConfig.ORDER_STATUS_HIGHLIGHT_STYLE;
    }

    public final ScreenMatcher<BazaarScreenType> SCREENS = BazaarScreenMatcher.of(BazaarScreenType.ORDERS_PAGE);

    @Override
    public ScreenMatcher<BazaarScreenType> screenConstraints() {
        return SCREENS;
    }

    public final EnumSet<ModifierSource> MODIFIER_SOURCES = EnumSet.of(ModifierSource.CONTAINER);

    @Override
    public EnumSet<ModifierSource> getModifierSources() {
        return MODIFIER_SOURCES;
    }

    public OrderStatusHighlight() {}

    @Override
    public boolean appliesTo(ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) {
        return resolve(slot).highlight().isPresent();
    }

    @Override
    public boolean appliesTo(ItemStack stack) {
        return resolve(findSlot(stack, null)).highlight().isPresent();
    }

    @Override
    public Optional<Integer> highlightColor(ItemStack stack, @Nullable Slot slot) {
        return resolve(slot).highlight().map(HighlightState::color);
    }

    @Override
    public Result modifyLore(ItemStack stack, List<Component> lore, @Nullable Result previous, @Nullable ScreenContext context) {
        var entry = resolve(findSlot(stack, context));
        var order = entry.order();
        var highlight = entry.highlight().orElse(null);
        if (order == null || highlight == null) return Result.UNMODIFIED;

        return withMerger(lore, merger -> {
            merger.copy();

            merger.add(highlight.label());

            entry.outbidMarketPrice().ifPresent(price -> merger.add(styledText(
                    "Market Price: " + Util.getPrettyString(price),
                    highlight.color(), false)));

            return Result.HANDLED;
        });
    }

    public static boolean isDebugTooltipEnabled() {
        return DEBUG_TOOLTIP.get();
    }

    @Override
    public boolean isDebugEnabled() {
        return isDebugTooltipEnabled();
    }

    @Override
    public boolean appliesToDebug(ItemStack stack, @Nullable ScreenContext context) {
        return resolve(findSlot(stack, context)).order() != null;
    }

    @Override
    public Result appendDebugTooltip(ItemStack stack, List<Component> tooltip, @Nullable ScreenContext context) {
        var order = resolve(findSlot(stack, context)).order();
        if (order == null) return Result.UNMODIFIED;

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

    private static @NotNull String formatMarketPrice(@NotNull String productId, @NotNull TransactionType transaction) {
        OptionalDouble price = PriceInfo.marketPrice(productId, transaction);

        return price.isPresent() ? Describable.formatPrice(price.getAsDouble()) : "—";
    }

    private @Nullable CachedState resolve(@Nullable Slot slot) {
        if (slot == null) return CachedState.EMPTY;

        ItemStack key = slot.getItem();
        if (key.isEmpty()) return CachedState.EMPTY;

        GenerationKeyed.Token generation = RenderedOrdersAPI.generation();
        CachedState cached = cache.get(key);
        if (cached != null && cached.generation() == generation) return cached;

        Order order = RenderedOrdersAPI.get(slot.getContainerSlot()).orElse(null);
        if (cached != null && order != null && cached.order() != null
                && cached.order().id().equals(order.id())
                && cached.order().status().equals(order.status())) {
            CachedState carried = new CachedState(generation, order, cached.highlight(), cached.outbidMarketPrice());
            cache.put(key, carried);
            return carried;
        }

        Optional<HighlightState> highlight = order != null ? HighlightState.create(order) : Optional.empty();
        OptionalDouble outbidMarketPrice = highlight
                .filter(state -> state instanceof HighlightState.Unsettled(var pos) && pos == PricingPosition.OUTBID)
                .map(ignored -> PriceInfo.marketPrice(
                        order.productId(),
                        TransactionType.of(order.side(), TransactionType.Method.ORDER)))
                .orElse(OptionalDouble.empty());

        CachedState computed = new CachedState(generation, order, highlight, outbidMarketPrice);
        cache.put(key, computed);
        return computed;
    }

    private static @Nullable Slot findSlot(@NotNull ItemStack stack, @Nullable ScreenContext context) {
        var menuOpt = context != null
                ? context.as(AbstractContainerScreen.class).map(AbstractContainerScreen::getMenu)
                : ScreenManager.getMenu(AbstractContainerMenu.class);

        return menuOpt.map(menu -> {
            for (Slot slot : menu.slots) {
                if (slot.container instanceof Inventory) continue;

                ItemStack item = slot.getItem();

                if (item == stack || VisualItemAccessorKt.getVisualItem(item) == stack) {
                    return slot;
                }
            }

            return null;
        }).orElse(null);
    }

    private static @NotNull Component styledText(@NotNull String content, int rgb, boolean bold) {
        return Component.literal(content)
                .setStyle(Style.EMPTY
                        .withColor(TextColor.fromRgb(rgb))
                        .withBold(bold)
                        .withItalic(false));
    }
}