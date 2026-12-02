package com.github.mkram17.bazaarutils.features.gui.inventory;

import com.github.mkram17.bazaarutils.config.features.gui.InventoryConfig;
import com.github.mkram17.bazaarutils.data.RenderedOrdersAPI;
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.Result;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DeveloperTool;
import com.github.mkram17.bazaarutils.utils.annotations.modules.ItemModifier;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PricingPosition;
import com.github.mkram17.bazaarutils.features.dev.DeveloperTools;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugToggle;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.item.SlotHighlight;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.DebuggableItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.LoreModifier;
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
import tech.thatgravyboat.skyblockapi.api.item.VisualItemAccessorKt;

import java.util.*;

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
        static Optional<HighlightState> create(Order order) {
            return switch (order.status()) {
                case OrderStatus.Set _, OrderStatus.Partial _ -> order.position(RenderedOrdersAPI.orders(), InventoryConfig.ORDER_STATUS_SELF_OUTBID_TOGGLE).map(Unsettled::new);
                case OrderStatus.Filled _, OrderStatus.Expired _ -> Optional.of(new Settled((OrderStatus.Settled) order.status()));
                case OrderStatus.Cancelled _, OrderStatus.Claimed _ -> Optional.empty();
            };
        }

        /** The slot's highlight color, in whichever channel this state targets. */
        int color();

        /** The label this state contributes to the item's lore. */
        Component label();

        /** Mirrors {@link OrderStatus.BookState}: still resting in the live book. */
        record Unsettled(PricingPosition position) implements HighlightState {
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
        record Settled(OrderStatus.Settled status) implements HighlightState {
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
        return slot != null && resolveHighlight(slot.getContainerSlot()).isPresent();
    }

    @Override
    public boolean appliesTo(ItemStack stack) {
        return resolveHighlight(findSlotIndex(stack, null)).isPresent();
    }

    @Override
    public Optional<Integer> highlightColor(ItemStack stack, @Nullable Slot slot) {
        if (slot == null) return Optional.empty();

        return resolveHighlight(slot.getContainerSlot()).map(HighlightState::color);
    }

    @Override
    public Result modifyLore(ItemStack stack, List<Component> lore, @Nullable Result previous, @Nullable ScreenContext context) {
        int slotIndex = findSlotIndex(stack, context);
        if (slotIndex == -1) return Result.UNMODIFIED;

        var order = RenderedOrdersAPI.get(slotIndex).orElse(null);
        if (order == null) return Result.UNMODIFIED;

        var highlight = HighlightState.create(order).orElse(null);
        if (highlight == null) return Result.UNMODIFIED;

        return withMerger(lore, merger -> {
            merger.copy();

            merger.add(highlight.label());

            if (highlight instanceof HighlightState.Unsettled(var position) && position == PricingPosition.OUTBID) {
                var transaction = TransactionType.of(order.side(), TransactionType.Method.ORDER);

                PriceInfo.marketPrice(order.productId(), transaction)
                        .ifPresent(price -> merger.add(styledText(
                                "Market Price: " + Util.getPrettyString(price),
                                highlight.color(), false)));
            }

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
        return RenderedOrdersAPI.get(findSlotIndex(stack, context)).isPresent();
    }

    @Override
    public Result appendDebugTooltip(ItemStack stack, List<Component> tooltip, @Nullable ScreenContext context) {
        var order = RenderedOrdersAPI.get(findSlotIndex(stack, context)).orElse(null);
        if (order == null) return Result.UNMODIFIED;

        boolean expanded = DebuggableItemModifier.isAltDown();
        String shortId = order.id().toString().substring(0, 6);

        return withMerger(tooltip, merger -> {
            if (merger.canRead()) {
                Component title = merger.read();

                merger.add(title.copy().append(Component.literal(" #" + shortId)
                        .withStyle(style -> style
                                .withColor(ChatFormatting.DARK_GRAY)
                                .withBold(false)
                                .withUnderlined(false)
                                .withStrikethrough(false)
                                .withObfuscated(false)
                                .withItalic(false))));
            }

            copyAll(merger);
            space(merger);

            merger.add(DebuggableItemModifier.debugHeader("Order Data", expanded));

            if (expanded) {
                merger.add(DebuggableItemModifier.debugLine("Status", "%s (%d/%dx, claimed %d)".formatted(
                        order.status().describe(), order.filledAmount(), order.originalAmount(), order.claimedAmount())));

                String buyStr = formatMarketPrice(order.productId(), TransactionType.BUY_ORDER);
                String sellStr = formatMarketPrice(order.productId(), TransactionType.SELL_OFFER);
                merger.add(DebuggableItemModifier.debugLine("Price", "%s (Buy: %s, Sell: %s)".formatted(order.price().describe(), buyStr, sellStr)));

                merger.add(DebuggableItemModifier.debugLine("Slot", order.slotPosition().describe()));
                merger.add(DebuggableItemModifier.debugLine("Attrib", order.attribution().describe()));
            }

            return Result.HANDLED;
        });
    }

    private static String formatMarketPrice(String productId, TransactionType transaction) {
        OptionalDouble price = PriceInfo.marketPrice(productId, transaction);

        return price.isPresent() ? Describable.formatPrice(price.getAsDouble()) : "—";
    }

    private static Optional<HighlightState> resolveHighlight(int slotIndex) {
        return RenderedOrdersAPI.get(slotIndex).flatMap(HighlightState::create);
    }

    private static int findSlotIndex(ItemStack stack, @Nullable ScreenContext context) {
        var menuOpt = context != null
                ? context.as(AbstractContainerScreen.class).map(AbstractContainerScreen::getMenu)
                : ScreenManager.getMenu(AbstractContainerMenu.class);

        return menuOpt.map(menu -> {
            for (Slot slot : menu.slots) {
                if (slot.container instanceof Inventory) continue;

                ItemStack item = slot.getItem();

                if (item == stack || VisualItemAccessorKt.getVisualItem(item) == stack) {
                    return slot.getContainerSlot();
                }
            }

            return -1;
        }).orElse(-1);
    }

    private static Component styledText(String content, int rgb, boolean bold) {
        return Component.literal(content)
                .setStyle(Style.EMPTY
                        .withColor(TextColor.fromRgb(rgb))
                        .withBold(bold)
                        .withItalic(false));
    }
}