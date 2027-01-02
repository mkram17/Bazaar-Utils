package com.github.mkram17.bazaarutils.utils.minecraft.components;

import net.minecraft.network.chat.Component;
import org.jspecify.annotations.NullMarked;

import java.util.List;

@NullMarked
public final class TextSearch {

    private TextSearch() {}

    public static int indexOf(List<Component> lines, String contains) {
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).getString().contains(contains)) return i;
        }

        return -1;
    }

    public static int lastIndexOf(List<Component> lines, String contains) {
        for (int i = lines.size() - 1; i >= 0; i--) {
            if (lines.get(i).getString().contains(contains)) return i;
        }

        return -1;
    }
}
