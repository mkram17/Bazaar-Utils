package com.github.mkram17.bazaarutils.features.gui.buttons.bookmarks;

import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;

import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.NullMarked;

@NullMarked
@GenerateCodec
public record Bookmark(String name, ItemStack itemStack, String productId) {}
