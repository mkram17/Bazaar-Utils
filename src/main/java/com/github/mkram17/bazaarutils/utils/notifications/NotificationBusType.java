package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.utils.Describable;
import com.teamresourceful.resourcefulconfig.api.types.info.TooltipProvider;
import com.teamresourceful.resourcefulconfig.api.types.info.Translatable;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

public enum NotificationBusType implements Describable, Translatable, TooltipProvider {
    TOAST("toast"),
    CHAT("chat"),
    SOUND("sound"),
    OS("os"),
    COMMAND("command");

    private final @NotNull String id;

    NotificationBusType(@NotNull String id) {
        this.id = id;
    }

    public @NotNull String id() {
        return id;
    }

    @Override
    public @NotNull String describe() {
        return id;
    }

    @Override
    public @NotNull String getTranslationKey() {
        return "bazaarutils.config.notifications.channel." + id + ".label";
    }

    @Override
    public @NotNull Component getTooltip() {
        return Component.translatable("bazaarutils.config.notifications.channel." + id + ".hint");
    }
}
