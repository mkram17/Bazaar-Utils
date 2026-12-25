package com.github.mkram17.bazaarutils.features.gui.buttons.bookmarks;

import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;

@GenerateCodec
public record Bookmark(@NotNull String name, @NotNull ItemStack itemStack, @NotNull String productId) {}
