package com.github.mkram17.bazaarutils.utils.minecraft.item.modifier;

import com.github.mkram17.bazaarutils.utils.Result;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.helpers.McScreen;

import java.util.List;

public interface DebuggableItemModifier extends AbstractItemModifier {
    /** Each debuggable modifier gates itself on its own developer tool configuration. */
    boolean isDebugEnabled();

    default boolean appliesToDebug(@NotNull ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) {
        return appliesTo(stack, slot, context);
    }

    Result appendDebugTooltip(@NotNull ItemStack stack, @NotNull List<Component> tooltip, @Nullable Slot slot, @Nullable ScreenContext context);

    static boolean isAltDown() {
        return McScreen.INSTANCE.isAltDown();
    }

    Style MUTED_STYLE = Style.EMPTY.withColor(ChatFormatting.DARK_GRAY).withItalic(false);
    Style VALUE_STYLE = Style.EMPTY.withColor(ChatFormatting.GRAY).withItalic(false);
    Style ACTIVE_BADGE_STYLE = Style.EMPTY.withColor(ChatFormatting.GRAY).withBold(true).withItalic(false);

    static @NotNull Component debugHeader(@NotNull String summary, boolean expanded) {
        MutableComponent header = Component.literal(summary + " ").setStyle(MUTED_STYLE);

        if (expanded) {
            header.append(Component.literal("[").setStyle(MUTED_STYLE))
                    .append(Component.literal("ALT").setStyle(ACTIVE_BADGE_STYLE))
                    .append(Component.literal("]").setStyle(MUTED_STYLE));
        } else {
            header.append(Component.literal("[Alt]").setStyle(MUTED_STYLE));
        }

        return header;
    }

    static @NotNull Component debugLine(@NotNull String key, @NotNull String value) {
        return Component.literal(" - " + key + ": ")
                .setStyle(MUTED_STYLE)
                .append(Component.literal(value).setStyle(VALUE_STYLE));
    }
}
