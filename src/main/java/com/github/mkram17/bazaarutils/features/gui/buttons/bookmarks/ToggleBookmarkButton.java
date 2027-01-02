package com.github.mkram17.bazaarutils.features.gui.buttons.bookmarks;

import com.github.mkram17.bazaarutils.core.Result;
import com.github.mkram17.bazaarutils.data.stored.BookmarksStorage;
import com.github.mkram17.bazaarutils.features.ItemModifiers;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.components.CustomDataComponents;
import com.github.mkram17.bazaarutils.utils.minecraft.components.CustomSize;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemButton;
import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemRef;
import com.github.mkram17.bazaarutils.utils.minecraft.item.groups.ItemGroups;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerController;

import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Optional;

@NullMarked
@AbstractItemModifier.Modifier
public class ToggleBookmarkButton implements ItemButton {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(ToggleBookmarkButton.class);
    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarScreenMatcher.of(BazaarScreenType.PRODUCT_PAGE);

    @Override
    public ScreenMatcher<BazaarScreenType> screenConstraints() {
        return SCREENS;
    }

    @Override
    public int getSlotIndex() {
        return 0;
    }

    @Override
    public ItemRef getItemRef() {
        return ItemRef.of(
                () -> BookmarkUtil.currentPage().map(BookmarkUtil.PageContext::isBookmarked).orElse(false),
                ItemGroups.BOOKMARKED_STATE_GROUP);
    }

    @Override
    public boolean appliesTo(ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) {
        return BookmarkUtil.currentPage().isPresent() && ItemButton.super.appliesTo(stack, slot, context);
    }

    @Override
    public Optional<Component> nameOverride(ItemStack stack, @Nullable Slot slot) {
        return BookmarkUtil.currentPage().map(page -> Component.literal(
                page.isBookmarked()
                        ? "Remove " + page.name() + " Bookmark"
                        : "Bookmark " + page.name()));
    }

    @Override
    public Optional<DataComponentPatch> patchComponents(ItemStack stack, @Nullable Slot slot) {
        return BookmarkUtil.currentPage().map(page -> DataComponentPatch.builder()
                .set(CustomDataComponents.CUSTOM_SIZE, CustomSize.literal(page.isBookmarked() ? "⃠ " : "★"))
                .build());
    }

    @Override
    public Result onButtonClicked(ContainerAction action) {
        PlayerController.playSound(this);

        BookmarkUtil.currentPage().ifPresent(this::toggleBookmark);

        return Result.CONSUMED;
    }

    private void toggleBookmark(BookmarkUtil.PageContext page) {
        Bookmark existing = page.bookmark();
        if (existing != null) {
            BookmarksStorage.remove(existing);
            BookmarkUtil.setCurrentBookmark(null);
        } else {
            Bookmark bookmark = page.toBookmark();
            BookmarksStorage.add(bookmark);
            BookmarkUtil.setCurrentBookmark(bookmark);
        }

        ItemModifiers.refresh(this);
        LOG.debug("{} bookmark: {}", existing != null ? "removed" : "added", page.name());
    }
}
