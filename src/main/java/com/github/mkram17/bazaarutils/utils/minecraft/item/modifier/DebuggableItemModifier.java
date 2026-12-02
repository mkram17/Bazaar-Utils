package com.github.mkram17.bazaarutils.utils.minecraft.item.modifier;

import com.github.mkram17.bazaarutils.utils.Result;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.helpers.McScreen;

import java.util.List;

public interface DebuggableItemModifier extends AbstractItemModifier {
    /** Each debuggable modifier gates itself on its own developer tool configuration. */
    boolean isDebugEnabled();

    default boolean appliesToDebug(ItemStack stack, @Nullable ScreenContext context) {
        return appliesTo(stack);
    }

    Result appendDebugTooltip(ItemStack stack, List<Component> tooltip, @Nullable ScreenContext context);

    static boolean isAltDown() {
        return McScreen.INSTANCE.isAltDown();
    }

    static Component debugHeader(@NotNull String summary, boolean expanded) {
        MutableComponent header = Component.literal(summary + " ")
                .withStyle(s -> s.withColor(ChatFormatting.DARK_GRAY).withItalic(false));

        if (expanded) {
            header.append(Component.literal("[").withStyle(s -> s.withColor(ChatFormatting.DARK_GRAY).withItalic(false)))
                    .append(Component.literal("ALT").withStyle(s -> s.withColor(ChatFormatting.GRAY).withBold(true).withItalic(false)))
                    .append(Component.literal("]").withStyle(s -> s.withColor(ChatFormatting.DARK_GRAY).withItalic(false)));
        } else {
            header.append(Component.literal("[Alt]").withStyle(s -> s.withColor(ChatFormatting.DARK_GRAY).withItalic(false)));
        }

        return header;
    }

    static Component debugLine(@NotNull String key, @NotNull String value) {
        return Component.literal(" - " + key + ": ")
                .withStyle(s -> s.withColor(ChatFormatting.DARK_GRAY).withItalic(false))
                .append(Component.literal(value).withStyle(s -> s.withColor(ChatFormatting.GRAY).withItalic(false)));
    }
}
