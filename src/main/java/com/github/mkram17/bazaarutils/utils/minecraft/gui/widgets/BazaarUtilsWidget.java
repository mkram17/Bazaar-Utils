package com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets;

import org.jspecify.annotations.NullMarked;

/**
 * Marker interface for HUD widgets managed by {@link WidgetManager}, so screen transitions
 * can strip and re-add every mod widget without hardcoding concrete widget types.
 */
@NullMarked
public interface BazaarUtilsWidget {}
