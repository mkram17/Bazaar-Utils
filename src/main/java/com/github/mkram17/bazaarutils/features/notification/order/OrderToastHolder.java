package com.github.mkram17.bazaarutils.features.notification.order;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastHolder;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastIcon;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastProgress;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastTheme;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.location.LocationAPI;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * Domain {@link ToastHolder} for Bazaar order notifications.
 *
 * <p>Tracks distinct {@link UUID} order IDs per {@link ToastToken} so multi-flush bursts
 * (e.g. 28 orders flushed in chunks of 8) and overlapping rules coalesce cleanly into a single
 * updating toast ({@code 8× -> 16× -> 24× -> 28×}) instead of overwriting with the trailing chunk
 * or spamming duplicate toasts, while distinct products/topics continue stacking tightly.
 *
 * <p>While on SkyBlock, renders the SkyBlock item in the primary icon slot with the Bazaar Utils
 * logo as a top-left corner badge. Off SkyBlock (where the SkyBlock resource pack is not active),
 * skips rendering the item stack and promotes the Bazaar Utils logo to the primary icon slot.
 */
final class OrderToastHolder implements ToastHolder {
    private record ToastToken(
            @NotNull ProfileKey profileKey,
            @NotNull OrderNotificationTopic topic,
            @NotNull String productId,
            @NotNull TransactionType.Side side
    ) {}

    private static final @NotNull ToastIcon LOGO_ICON = ToastIcon.sprite(
            Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, "logo")
    );

    private final @NotNull OrderNotificationSubject lead;
    private final @NotNull Set<UUID> orderIds;
    private final @NotNull Duration duration;
    private final boolean playVanillaSound;
    private final @NotNull BooleanSupplier onSkyBlock;
    private final @NotNull Component title;
    private final @NotNull Component body;
    private final @NotNull ToastIcon itemIcon;
    private final @NotNull ToastProgress progress;

    OrderToastHolder(
            @NotNull OrderNotificationSubject lead,
            @NotNull Set<UUID> orderIds,
            @NotNull Duration duration
    ) {
        this(lead, orderIds, duration, true, LocationAPI.INSTANCE::isOnSkyBlock);
    }

    OrderToastHolder(
            @NotNull OrderNotificationSubject lead,
            @NotNull Set<UUID> orderIds,
            @NotNull Duration duration,
            boolean playVanillaSound,
            @NotNull BooleanSupplier onSkyBlock
    ) {
        this.lead = lead;
        this.orderIds = Set.copyOf(orderIds);
        this.duration = duration;
        this.playVanillaSound = playVanillaSound;
        this.onSkyBlock = onSkyBlock;

        int distinctCount = Math.max(1, this.orderIds.size());
        this.title = OrderNotificationRenderer.formatToastTitle(lead, distinctCount);
        this.body = OrderNotificationRenderer.formatToastBody(lead, distinctCount);
        this.itemIcon = ToastIcon.byItemId(lead.order().productId());
        this.progress = ToastProgress.countdown(
                ToastTheme.argbOf(OrderNotificationRenderer.topicColor(lead.topic()), ToastProgress.DEFAULT_BAR_COLOR)
        );
    }

    int distinctOrderCount() {
        return Math.max(1, orderIds.size());
    }

    private boolean showItemIcon() {
        return itemIcon.isPresent() && onSkyBlock.getAsBoolean();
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
        return showItemIcon() ? itemIcon : LOGO_ICON;
    }

    @Override
    public @NotNull ToastIcon getBadgeIcon() {
        return showItemIcon() ? LOGO_ICON : ToastIcon.none();
    }

    @Override
    public @NotNull ToastProgress getProgress() {
        return progress;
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
        return new OrderToastHolder(lead, orderIds, duration, playVanillaSound, onSkyBlock);
    }

    @Override
    public @NotNull Optional<Object> getToken() {
        return Optional.of(new ToastToken(
                lead.profileKey(),
                lead.topic(),
                lead.order().productId(),
                lead.order().side()
        ));
    }

    @Override
    public @NotNull Optional<ToastHolder> merge(@NotNull ToastHolder incoming) {
        if (!(incoming instanceof OrderToastHolder other)) {
            return Optional.empty();
        }
        Set<UUID> mergedIds = new LinkedHashSet<>(this.orderIds);
        mergedIds.addAll(other.orderIds);
        return Optional.of(new OrderToastHolder(other.lead, mergedIds, other.duration, other.playVanillaSound, other.onSkyBlock));
    }
}
