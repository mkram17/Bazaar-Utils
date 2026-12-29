package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.config.util.api.TranslatableEnum;
import com.github.mkram17.bazaarutils.core.Describable;
import org.jetbrains.annotations.NotNull;

public enum NotificationBusType implements Describable, TranslatableEnum.WithHint {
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
    public @NotNull String getSerializedName() {
        return id;
    }

    @Override
    public @NotNull String translationPrefix() {
        return "bazaarutils.notifications.channel";
    }
}
