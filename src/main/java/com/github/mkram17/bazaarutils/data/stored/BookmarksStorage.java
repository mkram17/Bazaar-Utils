package com.github.mkram17.bazaarutils.data.stored;

import com.github.mkram17.bazaarutils.features.gui.buttons.bookmarks.Bookmark;
import com.github.mkram17.bazaarutils.features.gui.buttons.bookmarks.BookmarkCodec;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets.WidgetManager;
import com.github.mkram17.bazaarutils.utils.storage.DataStorage;

import com.google.common.collect.ImmutableList;
import org.jspecify.annotations.NullMarked;

import java.util.ArrayList;
import java.util.List;

@NullMarked
public final class BookmarksStorage {
    public static final DataStorage<ImmutableList<Bookmark>> INSTANCE = new DataStorage<>(
            0,
            ImmutableList::of,
            "bookmarks",
            ignoredVersion -> BookmarkCodec.CODEC.listOf().xmap(ImmutableList::copyOf, List::copyOf)
    );

    private BookmarksStorage() {}

    public static void add(Bookmark bookmark) {
        if (INSTANCE.replaceIfChanged(current -> ImmutableList.<Bookmark>builderWithExpectedSize(current.size() + 1)
                .addAll(current)
                .add(bookmark)
                .build())) {
            WidgetManager.refresh();
        }
    }

    public static void remove(Bookmark bookmark) {
        if (INSTANCE.replaceIfChanged(current -> {
            List<Bookmark> updated = new ArrayList<>(current);
            if (!updated.remove(bookmark)) return current;
            return ImmutableList.copyOf(updated);
        })) {
            WidgetManager.refresh();
        }
    }

    public static void clear() {
        if (INSTANCE.replaceIfChanged(current -> current.isEmpty() ? current : ImmutableList.of())) {
            WidgetManager.refresh();
        }
    }
}
