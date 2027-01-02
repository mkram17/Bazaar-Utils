package com.github.mkram17.bazaarutils.features.gui.buttons.bookmarks;

import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.data.stored.BookmarksStorage;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.ProductLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;

import java.util.Optional;

@NullMarked
@BazaarUtilsModule
public final class BookmarkUtil {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(BookmarkUtil.class);

    private static @Nullable PageContext currentPage = null;

    @Subscription
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(BazaarScreenType.PRODUCT_PAGE)
    private void onContainerLoaded(ContainerLoadedEvent event) {
        var storage = BookmarksStorage.INSTANCE.get();
        if (storage == null) return;

        var context = event.asContext();

        var info = ProductLayouts.Page.displayProduct(context).orElse(null);
        var stack = ProductLayouts.Page.INSTANCE.resolve(context, ProductLayouts.Page.ITEM_DISPLAY)
                .map(ItemInfo::itemStack)
                .filter(itemStack -> !itemStack.isEmpty())
                .orElse(null);
        var name = Optional.ofNullable(stack).map(ItemStack::getCustomName).map(Component::getString).orElse(null);
        if (info == null || name == null) {
            LOG.debug("No product info on PRODUCT_PAGE — clearing currentPage");
            currentPage = null;

            return;
        }

        Bookmark existing = storage.stream()
                .filter(bookmark -> bookmark.productId().equals(info.getProductId()))
                .findFirst().orElse(null);

        LOG.debug("{} — bookmarked={}", info, existing != null);

        currentPage = new PageContext(info, ItemStackTemplate.fromNonEmptyStack(stack), name, existing);
    }

    @Subscription
    private void onScreenChange(ScreenChangeEvent.Post event) {
        currentPage = null;
    }

    public static void setCurrentBookmark(@Nullable Bookmark bookmark) {
        if (currentPage == null) return;
        currentPage = new PageContext(currentPage.info(), currentPage.itemStack(), currentPage.name(), bookmark);
    }

    public static Optional<PageContext> currentPage() {
        return Optional.ofNullable(currentPage);
    }

    public record PageContext(ProductInfo info, ItemStackTemplate itemStack, String name, @Nullable Bookmark bookmark) {
        boolean isBookmarked() {
            return bookmark != null;
        }

        Bookmark toBookmark() {
            return new Bookmark(name, itemStack, info.getProductId());
        }
    }
}
