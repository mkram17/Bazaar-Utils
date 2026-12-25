package com.github.mkram17.bazaarutils.data.stored;

import com.github.mkram17.bazaarutils.features.gui.buttons.bookmarks.Bookmark;
import com.github.mkram17.bazaarutils.features.gui.buttons.bookmarks.BookmarkCodec;
import com.github.mkram17.bazaarutils.utils.codecs.CodecUtils;
import com.github.mkram17.bazaarutils.utils.storage.DataStorage;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

public final class BookmarksStorage {
    public static final DataStorage<List<Bookmark>> INSTANCE = new DataStorage<>(
            0,
            ArrayList::new,
            "bookmarks",
            ignoredVersion -> CodecUtils.mutableList(BookmarkCodec.CODEC)
    );

    private BookmarksStorage() { }

    public static void add(@NotNull Bookmark bookmark) {
        INSTANCE.edit(list -> list.add(bookmark));
    }

    public static void remove(@NotNull Bookmark bookmark) {
        INSTANCE.edit(list -> list.remove(bookmark));
    }

    public static void clear() {
        INSTANCE.edit(List::clear);
    }
}
