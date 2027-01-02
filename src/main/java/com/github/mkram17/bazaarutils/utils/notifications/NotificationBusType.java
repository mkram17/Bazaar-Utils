package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.config.util.api.TranslatableEnum;
import com.github.mkram17.bazaarutils.core.Describable;

import org.jspecify.annotations.NullMarked;

@NullMarked
public enum NotificationBusType implements Describable, TranslatableEnum.WithHint {
    TOAST("toast"),
    CHAT("chat"),
    SOUND("sound"),
    OS("os"),
    COMMAND("command");

    private final String id;

    NotificationBusType(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    @Override
    public String describe() {
        return id;
    }

    @Override
    public String getSerializedName() {
        return id;
    }

    @Override
    public String translationPrefix() {
        return "bazaarutils.notifications.channel";
    }
}
