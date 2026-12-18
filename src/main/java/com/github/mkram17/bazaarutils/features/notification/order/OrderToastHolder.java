package com.github.mkram17.bazaarutils.features.notification.order;

import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastHolder;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastIcon;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastProgress;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastTheme;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Domain {@link ToastHolder} for Bazaar order notifications.
 *
 * <p>Tracks distinct {@link UUID} order IDs per {@link OrderNotificationSubject#batchKey()} so
 * multi-flush bursts (e.g. 28 orders flushed in chunks of 8) coalesce cleanly into a single
 * updating toast ({@code 8× -> 16× -> 24× -> 28×}) instead of overwriting with the trailing chunk
 * or spamming duplicate toasts, while distinct products/topics continue stacking tightly.
 */
final class OrderToastHolder implements ToastHolder {
    private final @NotNull OrderNotificationSubject lead;
    private final @NotNull Set<UUID> orderIds;
    private final @NotNull Duration duration;
    private final boolean playVanillaSound;
    private final @NotNull Component title;
    private final @NotNull Component body;
    private final @NotNull ToastIcon icon;

    OrderToastHolder(
            @NotNull OrderNotificationSubject lead,
            @NotNull Set<UUID> orderIds,
            @NotNull Duration duration
    ) {
        this(lead, orderIds, duration, true);
    }

    OrderToastHolder(
            @NotNull OrderNotificationSubject lead,
            @NotNull Set<UUID> orderIds,
            @NotNull Duration duration,
            boolean playVanillaSound
    ) {
        this.lead = lead;
        this.orderIds = Set.copyOf(orderIds);
        this.duration = duration;
        this.playVanillaSound = playVanillaSound;

        int distinctCount = Math.max(1, this.orderIds.size());
        this.title = OrderNotificationRenderer.formatToastTitle(lead, distinctCount);
        this.body = OrderNotificationRenderer.formatToastBody(lead, distinctCount);
        this.icon = ToastIcon.byItemId(lead.order().productId());
    }

    int distinctOrderCount() {
        return Math.max(1, orderIds.size());
    }

    @Override
    public @NotNull Component getTitle() {
        return title;
    }

    @Override
    public @NotNull Optional<Component> getBody() {
        return Optional.of(body);
    }

    @Override
    public @NotNull ToastIcon getIcon() {
        return icon;
    }

    @Override
    public @NotNull ToastProgress getProgress() {
        int color = ToastTheme.argbOf(OrderNotificationRenderer.topicColor(lead.topic()), ToastProgress.DEFAULT_BAR_COLOR);
        return ToastProgress.countdown(color);
    }

    @Override
    public @NotNull Duration getDuration() {
        return duration;
    }

    @Override
    public boolean playVanillaSound() {
        return playVanillaSound;
    }

    @Override
    public @NotNull ToastHolder withVanillaSound(boolean playVanillaSound) {
        if (this.playVanillaSound == playVanillaSound) {
            return this;
        }
        return new OrderToastHolder(lead, orderIds, duration, playVanillaSound);
    }

    @Override
    public @NotNull Optional<Object> getToken() {
        return Optional.of(lead.batchKey());
    }

    @Override
    public @NotNull Optional<ToastHolder> merge(@NotNull ToastHolder incoming) {
        if (!(incoming instanceof OrderToastHolder other)) {
            return Optional.empty();
        }
        Set<UUID> mergedIds = new LinkedHashSet<>(this.orderIds);
        mergedIds.addAll(other.orderIds);
        return Optional.of(new OrderToastHolder(other.lead, mergedIds, other.duration, other.playVanillaSound));
    }
}
