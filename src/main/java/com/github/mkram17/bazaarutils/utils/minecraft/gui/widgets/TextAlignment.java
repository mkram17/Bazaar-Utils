package com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets;

import org.jspecify.annotations.NullMarked;

/** Horizontal text alignment within a fixed-width widget box. */
@NullMarked
public enum TextAlignment {
    LEFT {
        @Override
        public int alignX(int x, int width, int textWidth) {
            return x;
        }
    },
    CENTER {
        @Override
        public int alignX(int x, int width, int textWidth) {
            return x + (width - textWidth) / 2;
        }
    },
    RIGHT {
        @Override
        public int alignX(int x, int width, int textWidth) {
            return x + width - textWidth;
        }
    };

    public abstract int alignX(int x, int width, int textWidth);

    public boolean needsWidth() {
        return this != LEFT;
    }
}
