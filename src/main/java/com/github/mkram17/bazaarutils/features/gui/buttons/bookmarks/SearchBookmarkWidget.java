package com.github.mkram17.bazaarutils.features.gui.buttons.bookmarks;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.config.features.gui.ButtonsConfig;
import com.github.mkram17.bazaarutils.core.lifecycle.OnRegisterHudWidgets;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataQuery;
import com.github.mkram17.bazaarutils.data.stored.BookmarksStorage;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarInventoryLookup;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets.ItemSlotButtonWidget;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets.WidgetManager;
import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemButton;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerController;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.WidgetSprites;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jspecify.annotations.NullMarked;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.function.Supplier;

@NullMarked
public final class SearchBookmarkWidget {
    public static final Identifier DEFAULT_WIDGET_TEXTURE = Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, "widget/bookmark_widget_base");
    public static final Identifier HOVER_WIDGET_TEXTURE = Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, "widget/bookmark_widget_hover");

    public static final WidgetSprites SLOT_BUTTON_TEXTURES = new WidgetSprites(DEFAULT_WIDGET_TEXTURE, HOVER_WIDGET_TEXTURE);

    @BazaarUtilsBinding
    public static final OnRegisterHudWidgets WIDGETS = SearchBookmarkWidget::createWidgets;

    private SearchBookmarkWidget() {}

    private static List<? extends AbstractWidget> createWidgets() {
        var dimensions = WidgetManager.getScreenDimensions(BazaarScreenType.values());
        if (dimensions.isEmpty()) return Collections.emptyList();

        List<Bookmark> bookmarks = BookmarksStorage.INSTANCE.get();
        if (bookmarks == null || bookmarks.isEmpty()) return Collections.emptyList();

        int buttonSize = ButtonsConfig.BookmarksConfig.OPEN_BOOKMARK_BUTTON.size;
        int spacing = ButtonsConfig.BookmarksConfig.OPEN_BOOKMARK_BUTTON.spacing;
        int buttonX = dimensions.get().x() + dimensions.get().backgroundWidth() + spacing;
        int currentButtonY = dimensions.get().y() + spacing;

        List<ItemSlotButtonWidget> widgets = new ArrayList<>();

        for (Bookmark bookmark : bookmarks) {
            ItemStack configuredItem = bookmark.itemStack();
            ItemStack itemForButton = (configuredItem == null) ? Items.BARRIER.getDefaultInstance() : configuredItem;
            Supplier<Component> liveTooltip = BazaarDataQuery.generation(bookmark.productId())
                    .memoize(() -> buildTooltip(bookmark));

            ItemSlotButtonWidget button = new ItemSlotButtonWidget(
                    buttonX,
                    currentButtonY,
                    buttonSize, buttonSize,
                    SLOT_BUTTON_TEXTURES,
                    (btn) -> {
                        if (Minecraft.getInstance().hasShiftDown()) {
                            PlayerChat.info("Removed " + bookmark.name() + " bookmark.");
                            onWidgetShiftClick(bookmark);
                        } else {
                            onWidgetLeftClick(bookmark);
                        }
                    },
                    itemForButton,
                    liveTooltip
            );

            widgets.add(button);
            currentButtonY += buttonSize + spacing;
        }

        return widgets;
    }

    private static Component buildTooltip(Bookmark bookmark) {
        MutableComponent text = Component.literal(bookmark.name()).withStyle(ChatFormatting.BOLD);

        OptionalDouble instaBuy = PriceInfo.marketPrice(bookmark.productId(), TransactionType.INSTANT_BUY);
        OptionalDouble instaSell = PriceInfo.marketPrice(bookmark.productId(), TransactionType.INSTANT_SELL);

        Style style = Style.EMPTY.withColor(ChatFormatting.GRAY).withBold(false);

        text.append(Component.literal("\nInsta Buy: "
                + (instaBuy.isPresent() ? Util.getPrettyString(instaBuy.getAsDouble()) + " coins" : "N/A"))
                .setStyle(style));
        text.append(Component.literal("\nInsta Sell: "
                + (instaSell.isPresent() ? Util.getPrettyString(instaSell.getAsDouble()) + " coins" : "N/A"))
                .setStyle(style));

        return text;
    }

    /** Deletes the stored bookmark; {@link BookmarksStorage#remove} triggers {@code WidgetManager.refresh()}. */
    public static void onWidgetShiftClick(Bookmark bookmark) {
        BookmarksStorage.remove(bookmark);
    }

    public static void onWidgetLeftClick(Bookmark bookmark) {
        PlayerController.playSound(ItemButton.DEFAULT_CLICK_SOUND);

        OptionalInt inventorySlot = BazaarInventoryLookup.findScreenSlotByProductId(bookmark.productId());
        if (inventorySlot.isPresent()) {
            ContainerManager.leftClick(inventorySlot.getAsInt());
            return;
        }

        PlayerController.runCommand("bz " + bookmark.name());
    }
}
