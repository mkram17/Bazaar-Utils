package com.github.mkram17.bazaarutils.utils.bazaar;

import com.github.mkram17.bazaarutils.config.util.api.TranslatableEnum;
import com.github.mkram17.bazaarutils.utils.notifications.BusPayload;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.NullMarked;

/**
 * Pure value enum representing Hypixel SkyBlock Bazaar chat commands reusable across
 * clickable chat notifications and the auto-command bus.
 */
@NullMarked
public enum BazaarChatCommand implements TranslatableEnum.WithHint {
    OPEN_BAZAAR,
    OPEN_ORDERS,
    SEARCH_ITEM;

    @Override
    public String translationPrefix() {
        return "bazaarutils.hypixel.commands.bazaar";
    }

    /** Bare command string without a leading slash (e.g. {@code "managebazaarorders"} or {@code "bz Enchanted Diamond"}). */
    public String commandFor(String... args) {
        return switch (this) {
            case OPEN_BAZAAR -> "bazaar";
            case OPEN_ORDERS -> "managebazaarorders";
            case SEARCH_ITEM -> ("bz " + String.join(" ", args)).strip();
        };
    }

    public BusPayload.Command toPayload(String... args) {
        return new BusPayload.Command(commandFor(args));
    }

    public ClickEvent toClickEvent(String... args) {
        return new ClickEvent.RunCommand("/" + toPayload(args).normalizedCommand());
    }

    public Component clickHint() {
        return Component.literal("[")
                .append(Component.translatable(getTranslationKey()))
                .append("]")
                .withStyle(ChatFormatting.DARK_GRAY);
    }
}
