package com.github.mkram17.bazaarutils.features.gui.overlays;

import com.github.mkram17.bazaarutils.config.features.gui.ButtonsConfig;
import com.github.mkram17.bazaarutils.config.features.gui.InventoryConfig;
import com.github.mkram17.bazaarutils.config.features.gui.OverlaysConfig;
import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.core.ToggleableFeature;
import com.github.mkram17.bazaarutils.core.lifecycle.OnRegisterHudWidgets;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.data.stored.BookmarksStorage;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderPositionEvent;
import com.github.mkram17.bazaarutils.features.gui.buttons.bookmarks.Bookmark;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PricingPosition;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets.TextAlignment;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets.TextColumnWidget;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets.WidgetManager;
import com.github.mkram17.bazaarutils.config.util.api.TranslatableEnum;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;

/**
 * Lists the player's tracked orders beside the main Bazaar screen, so their status is readable
 * without opening the orders menu.
 */
@BazaarUtilsModule
public class UserOrdersOverlay implements ToggleableFeature, OnRegisterHudWidgets {
    /** Which flank of the Bazaar GUI the list is anchored to. */
    public enum Side implements TranslatableEnum {
        LEFT,
        RIGHT;

        @Override
        public @NotNull String translationPrefix() {
            return "bazaarutils.overlays.user_orders.side";
        }
    }

    private static final int LINE_HEIGHT = 10;
    private static final int OVERLAY_WIDTH = 220;
    private static final int SPACING = 4;
    private static final int MAX_NAME_LENGTH = 14;

    private final GenerationKeyed.Counter positionGeneration = GenerationKeyed.counter();

    /** An order paired with its current competitive standing, computed on generation change. */
    private record Tracked(@NotNull Order order, @Nullable PricingPosition position) {
        /** {@code position} is only meaningful while the order still rests in the book; {@code null} otherwise. */
        static @NotNull Tracked of(@NotNull Order order, @NotNull List<Order> userOrders, boolean selfOutbid) {
            PricingPosition position = order.isOpen()
                    ? order.position(userOrders, selfOutbid).orElse(null)
                    : null;

            return new Tracked(order, position);
        }
    }

    /** Needs attention first: outbid, then anything with goods waiting, then closest to filling. */
    private static final Comparator<Tracked> BY_URGENCY =
            Comparator.<Tracked>comparingInt(UserOrdersOverlay::rank)
                    .thenComparing(Comparator.<Tracked>comparingDouble(tracked -> fillFraction(tracked.order())).reversed());

    @Subscription
    private void onOrderPosition(@NotNull UserOrderPositionEvent event) {
        positionGeneration.bump();
    }

    @Override
    public boolean isEnabled() {
        return OverlaysConfig.USER_ORDERS_OVERLAY_TOGGLE;
    }

    @Override
    public @NotNull List<? extends AbstractWidget> createWidgets() {
        if (!this.isEnabled()) {
            return Collections.emptyList();
        }

        var dimensions = WidgetManager.getScreenDimensions(BazaarScreenType.values());
        if (dimensions.isEmpty()) return Collections.emptyList();

        var profileKey = ProfileKey.current();
        if (profileKey.isEmpty()) return Collections.emptyList();

        ProfileKey key = profileKey.get();
        int maxRows = Math.max(1, OverlaysConfig.USER_ORDERS_OVERLAY_MAX_ROWS);

        Supplier<List<Component>> lines = Generation.of(UserOrdersStorage::generation)
                .and(positionGeneration)
                .and(() -> InventoryConfig.Highlights.ORDER_STATUS_SELF_OUTBID_TOGGLE)
                .memoize(() -> buildLines(key, maxRows));

        int x = originX(dimensions.get());
        int y = dimensions.get().y() + SPACING;
        TextAlignment alignment = OverlaysConfig.USER_ORDERS_OVERLAY_SIDE == Side.LEFT
                ? TextAlignment.RIGHT
                : TextAlignment.LEFT;

        return List.of(new TextColumnWidget(x, y, OVERLAY_WIDTH, LINE_HEIGHT, lines, alignment));
    }

    private static @NotNull List<Component> buildLines(@NotNull ProfileKey profileKey, int maxRows) {
        List<Order> userOrders = UserOrdersStorage.active(profileKey);
        if (userOrders.isEmpty()) return List.of();

        boolean selfOutbid = InventoryConfig.Highlights.ORDER_STATUS_SELF_OUTBID_TOGGLE;
        List<Tracked> orders = userOrders.stream()
                .map(order -> Tracked.of(order, userOrders, selfOutbid))
                .sorted(BY_URGENCY)
                .toList();

        int shown = Math.min(orders.size(), maxRows);
        int hidden = orders.size() - shown;
        int total = orders.size();

        List<Component> lines = new ArrayList<>(1 + shown + (hidden > 0 ? 1 : 0));
        lines.add(header(total));
        for (int i = 0; i < shown; i++) {
            lines.add(describe(orders.get(i)));
        }
        if (hidden > 0) {
            lines.add(Component.literal("… +" + hidden + " more").withStyle(ChatFormatting.DARK_GRAY));
        }
        return List.copyOf(lines);
    }

    private static int originX(@NotNull WidgetManager.ScreenWidgetDimensions dimensions) {
        if (OverlaysConfig.USER_ORDERS_OVERLAY_SIDE == Side.LEFT) {
            return dimensions.x() - SPACING - modButtonColumnWidth() - OVERLAY_WIDTH;
        }

        return dimensions.x() + dimensions.backgroundWidth() + SPACING + bookmarkColumnWidth();
    }

    /** Horizontal space {@code ModButtons} already claims on the left flank. */
    private static int modButtonColumnWidth() {
        ButtonsConfig.WidgetButton settings = ButtonsConfig.OPEN_SETTINGS_BUTTON;
        ButtonsConfig.WidgetButton orders = ButtonsConfig.OPEN_ORDERS_BUTTON;

        int width = 0;
        if (settings.isEnabled()) width = Math.max(width, settings.size + settings.spacing);
        if (orders.isEnabled()) width = Math.max(width, orders.size + orders.spacing);

        return width;
    }

    /** Horizontal space the bookmark column already claims on the right flank. */
    private static int bookmarkColumnWidth() {
        ButtonsConfig.WidgetButton bookmark = ButtonsConfig.BookmarksConfig.OPEN_BOOKMARK_BUTTON;
        List<Bookmark> bookmarks = BookmarksStorage.INSTANCE.get();

        if (!bookmark.isEnabled() || bookmarks == null || bookmarks.isEmpty()) return 0;

        return bookmark.size + bookmark.spacing;
    }

    private static @NotNull Component header(int total) {
        return Component.literal("Your Orders ").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                .append(Component.literal("(" + total + ")")
                        .setStyle(Style.EMPTY.withColor(ChatFormatting.GRAY).withBold(false)));
    }

    private static @NotNull Component describe(@NotNull Tracked tracked) {
        Order order = tracked.order();
        boolean buying = order.isBuyOrder();

        MutableComponent line = Component.literal(buying ? "BUY " : "SELL ")
                .withStyle(buying ? ChatFormatting.GREEN : ChatFormatting.GOLD);

        line.append(Component.literal(String.format("%,d", order.originalAmount()) + "x ").withStyle(ChatFormatting.DARK_GRAY));

        String name = ProductInfo.fromProductId(order.productId()).map(ProductInfo::getName).orElse(order.productId());
        line.append(Component.literal(shorten(name)).setStyle(styleOf(tracked)));

        line.append(Component.literal(" " + Math.round(fillFraction(order) * 100) + "%")
                .withStyle(order.unclaimedFilled() > 0 ? ChatFormatting.GOLD : ChatFormatting.GRAY));

        String priceText = order.hasKnownPrice() ? Util.getPrettyString(order.pricePerItem()) : "?";
        line.append(Component.literal(" @" + priceText).withStyle(ChatFormatting.DARK_GRAY));

        return line;
    }

    /**
     * Reuses the order-status highlight colours so a row reads the same as the slot it stands for.
     * Masked to 24 bits — those config values carry an alpha byte that {@link TextColor} would
     * otherwise fold into the hue.
     */
    private static @NotNull Style styleOf(@NotNull Tracked tracked) {
        if (tracked.order().isFilled() || tracked.order().hasExpired()) {
            return Style.EMPTY.withColor(TextColor.fromRgb(InventoryConfig.Highlights.ORDER_STATUS_HIGHLIGHT_SETTLED_COLOR & 0xFFFFFF));
        }

        PricingPosition position = tracked.position();
        if (position == null) return Style.EMPTY.withColor(ChatFormatting.WHITE);

        int argb = switch (position) {
            case COMPETITIVE -> InventoryConfig.Highlights.ORDER_STATUS_HIGHLIGHT_COMPETITIVE_COLOR;
            case MATCHED -> InventoryConfig.Highlights.ORDER_STATUS_HIGHLIGHT_MATCHED_COLOR;
            case OUTBID -> InventoryConfig.Highlights.ORDER_STATUS_HIGHLIGHT_OUTBID_COLOR;
        };

        return Style.EMPTY.withColor(TextColor.fromRgb(argb & 0xFFFFFF));
    }

    private static @NotNull String shorten(@Nullable String name) {
        if (name == null) return "?";
        if (name.length() <= MAX_NAME_LENGTH) return name;

        return name.substring(0, MAX_NAME_LENGTH - 1) + "…";
    }

    private static int rank(@NotNull Tracked tracked) {
        if (tracked.position() == PricingPosition.OUTBID) return 0;
        if (tracked.order().hasExpired() || tracked.order().unclaimedFilled() > 0) return 1;

        return 2;
    }

    private static double fillFraction(@NotNull Order order) {
        int volume = order.originalAmount();
        if (volume <= 0) return 0;

        return (double) order.filledAmount() / volume;
    }
}
