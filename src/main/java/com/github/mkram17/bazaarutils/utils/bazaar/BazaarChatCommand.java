package com.github.mkram17.bazaarutils.utils.bazaar;

import com.github.mkram17.bazaarutils.utils.notifications.BusPayload;
import com.teamresourceful.resourcefulconfig.api.types.info.TooltipProvider;
import com.teamresourceful.resourcefulconfig.api.types.info.Translatable;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.jetbrains.annotations.NotNull;

import java.util.Locale;

/**
 * Pure value enum representing Hypixel SkyBlock Bazaar chat commands reusable across
 * clickable chat notifications and the auto-command bus.
 */
public enum BazaarChatCommand implements Translatable, TooltipProvider {
    OPEN_BAZAAR,
    OPEN_ORDERS,
    SEARCH_ITEM;

    @Override
    public @NotNull String getTranslationKey() {
        return "bazaarutils.hypixel.commands.bazaar." + name().toLowerCase(Locale.ROOT) + ".label";
    }

    @Override
    public @NotNull MutableComponent getTooltip() {
        return Component.translatable("bazaarutils.hypixel.commands.bazaar." + name().toLowerCase(Locale.ROOT) + ".hint");
    }

    /** Bare command string without a leading slash (e.g. {@code "managebazaarorders"} or {@code "bz Enchanted Diamond"}). */
    public @NotNull String commandFor(@NotNull String... args) {
        return switch (this) {
            case OPEN_BAZAAR -> "bazaar";
            case OPEN_ORDERS -> "managebazaarorders";
            case SEARCH_ITEM -> ("bz " + String.join(" ", args)).strip();
        };
    }

    public @NotNull BusPayload.Command toPayload(@NotNull String... args) {
        return new BusPayload.Command(commandFor(args));
    }

    public @NotNull ClickEvent toClickEvent(@NotNull String... args) {
        return new ClickEvent.RunCommand("/" + toPayload(args).normalizedCommand());
    }

    public @NotNull Component clickHint() {
        return Component.literal("[")
                .append(Component.translatable(getTranslationKey()))
                .append("]")
                .withStyle(ChatFormatting.DARK_GRAY);
    }
}
