package com.github.mkram17.bazaarutils.features.notification.order;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.config.features.notification.NotificationsConfig;
import com.github.mkram17.bazaarutils.config.features.notification.OrderNotificationRule;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.utils.bazaar.BazaarChatCommand;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundHolder;
import com.github.mkram17.bazaarutils.utils.notifications.BusPayload;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationArtifact;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationBatchBuffer;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationBusType;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationRoute;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.location.LocationAPI;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Renders single or batched {@link OrderNotificationSubject}s into a {@link NotificationArtifact}
 * using an immutable snapshot of the triggering {@link OrderNotificationRule}'s presentation fields.
 */
public final class OrderNotificationRenderer implements NotificationBatchBuffer.Renderer<OrderNotificationSubject> {
    private record TopicStyle(
            @NotNull String titleLabel,
            @NotNull String chatLead,
            @NotNull String batchSuffix,
            @NotNull ChatFormatting color
    ) {}

    private final @NotNull Duration toastDuration;
    private final @NotNull SoundHolder soundHolder;
    private final @NotNull BazaarChatCommand clickCommand;
    private final @NotNull BazaarChatCommand autoCommand;

    private OrderNotificationRenderer(
            @NotNull Duration toastDuration,
            @NotNull SoundHolder soundHolder,
            @NotNull BazaarChatCommand clickCommand,
            @NotNull BazaarChatCommand autoCommand
    ) {
        this.toastDuration = toastDuration;
        this.soundHolder = soundHolder;
        this.clickCommand = clickCommand;
        this.autoCommand = autoCommand;
    }

    public static @NotNull OrderNotificationRenderer snapshot(@NotNull OrderNotificationRule rule) {
        Duration duration = NotificationsConfig.CHANNELS.toastDuration();
        BazaarChatCommand click = rule.clickCommand != null ? rule.clickCommand : BazaarChatCommand.SEARCH_ITEM;
        BazaarChatCommand auto = rule.autoCommand != null ? rule.autoCommand : BazaarChatCommand.OPEN_ORDERS;
        return new OrderNotificationRenderer(duration, rule.snapshotSoundHolder(), click, auto);
    }

    @Override
    public @NotNull NotificationArtifact render(
            @NotNull List<OrderNotificationSubject> subjects,
            @NotNull NotificationRoute route
    ) {
        if (subjects.isEmpty()) {
            throw new IllegalArgumentException("subjects must not be empty");
        }

        OrderNotificationSubject lead = subjects.getLast();
        int batchSize = subjects.size();
        Set<UUID> orderIds = new LinkedHashSet<>();
        for (OrderNotificationSubject subject : subjects) {
            orderIds.add(subject.order().id());
        }
        int distinctOrders = orderIds.size();
        int totalFilledDelta = subjects.stream().mapToInt(OrderNotificationSubject::filledDelta).sum();
        boolean singleOrder = distinctOrders <= 1;
        boolean isCurrentProfile = lead.isCurrentProfile();
        NotificationArtifact.Builder builder = NotificationArtifact.builder(lead, batchSize);

        if (route.isBusEnabled(NotificationBusType.TOAST)) {
            builder.put(new BusPayload.Toast(new OrderToastHolder(lead, orderIds, toastDuration)));
        }

        boolean needsChat = route.isBusEnabled(NotificationBusType.CHAT);
        boolean needsOs = route.isBusEnabled(NotificationBusType.OS);
        if (needsChat || needsOs) {
            MutableComponent chatCore = singleOrder
                    ? formatSingleChat(lead, totalFilledDelta)
                    : formatBatchedChat(lead, distinctOrders, totalFilledDelta);
            MutableComponent taggedChat = withProfilePrefix(chatCore, lead.profileKey(), isCurrentProfile);

            if (needsChat) {
                builder.put(new BusPayload.Chat(formatClickableChat(taggedChat, lead.productDisplayName(), isCurrentProfile)));
            }

            if (needsOs) {
                BusPayload.Os.Urgency urgency = (lead.topic() == OrderNotificationTopic.OUTBID || lead.topic() == OrderNotificationTopic.MATCHED)
                        ? BusPayload.Os.Urgency.NORMAL
                        : BusPayload.Os.Urgency.LOW;
                builder.put(new BusPayload.Os(BazaarUtils.MOD_NAME, taggedChat.getString(), urgency));
            }
        }

        if (route.isBusEnabled(NotificationBusType.SOUND)) {
            builder.put(new BusPayload.Sound(soundHolder));
        }

        if (route.isBusEnabled(NotificationBusType.COMMAND)) {
            builder.put(autoCommand.toPayload(lead.productDisplayName()));
        }

        return builder.build();
    }

    static @NotNull ChatFormatting topicColor(@NotNull OrderNotificationTopic topic) {
        return styleOf(topic).color();
    }

    private static @NotNull TopicStyle styleOf(@NotNull OrderNotificationTopic topic) {
        return switch (topic) {
            case COMPETITIVE -> new TopicStyle("Competitive", "Competitive! ", " are now top offers", ChatFormatting.GREEN);
            case MATCHED -> new TopicStyle("Matched", "Matched! ", " now match the best price", ChatFormatting.YELLOW);
            case OUTBID -> new TopicStyle("Outbid", "Outbid! ", " are no longer top offers", ChatFormatting.RED);
            case PARTIALLY_FILLED -> new TopicStyle("Partially Filled", "Partially Filled! ", " are partially filled", ChatFormatting.YELLOW);
            case FILLED -> new TopicStyle("Filled", "Filled! ", " were completely filled", ChatFormatting.GREEN);
            case EXPIRED -> new TopicStyle("Expired", "Expired! ", " expired", ChatFormatting.RED);
        };
    }

    private static @NotNull MutableComponent withProfilePrefix(
            @NotNull MutableComponent content,
            @NotNull ProfileKey profileKey,
            boolean isCurrentProfile
    ) {
        if (isCurrentProfile) {
            return content;
        }
        return Component.literal("[" + profileKey.profileName() + "] ")
                .withStyle(ChatFormatting.GRAY)
                .append(content);
    }

    private static @NotNull ChatFormatting sideColor(@NotNull Order order) {
        return order.side() == TransactionType.Side.BUY ? ChatFormatting.GREEN : ChatFormatting.GOLD;
    }

    private static @NotNull String sideLabel(@NotNull Order order) {
        return order.side() == TransactionType.Side.BUY ? "Buy Order" : "Sell Offer";
    }

    private static @NotNull String possessive(@NotNull Order order) {
        return order.attribution().isConfirmedPeer() ? "Their" : "Your";
    }

    private static @NotNull String fillPercentLabel(@NotNull Order order) {
        int original = order.originalAmount();
        int filled = order.filledAmount();
        if (original <= 0 || filled <= 0) return "0%";
        if (filled >= original) return "100%";

        long pct = (long) filled * 100L / original;
        return pct == 0L ? "<1%" : pct + "%";
    }

    private static void appendPrice(@NotNull MutableComponent target, @NotNull Order order) {
        if (order.hasKnownPrice()) {
            target.append(Component.literal(" @ ").withStyle(ChatFormatting.GRAY))
                    .append(Component.literal(formatNotificationPrice(order.pricePerItem())).withStyle(ChatFormatting.GOLD));
        }
    }

    private static @NotNull String formatNotificationPrice(double price) {
        if (!Double.isFinite(price)) {
            return Double.toString(price);
        }
        double normalized = price == 0.0 ? 0.0 : price;
        return String.format(Locale.US, "%,.1f", normalized);
    }

    static @NotNull Component formatToastTitle(@NotNull OrderNotificationSubject lead, int distinctOrders) {
        TopicStyle style = styleOf(lead.topic());
        MutableComponent core;
        if (distinctOrders <= 1) {
            core = lead.topic() == OrderNotificationTopic.PARTIALLY_FILLED
                    ? Component.literal(fillPercentLabel(lead.order()) + " Filled").withStyle(ChatFormatting.YELLOW)
                    : Component.literal(style.titleLabel()).withStyle(style.color());
        } else {
            String pluralSide = lead.order().side() == TransactionType.Side.BUY ? "Buy Orders" : "Sell Offers";
            core = Component.literal(style.titleLabel()).withStyle(style.color())
                    .append(Component.literal(String.format(Locale.US, " (%,d %s)", distinctOrders, pluralSide))
                            .withStyle(ChatFormatting.GRAY));
        }
        return withProfilePrefix(core, lead.profileKey(), lead.isCurrentProfile());
    }

    static @NotNull Component formatToastBody(@NotNull OrderNotificationSubject lead, int distinctOrders) {
        Order order = lead.order();
        MutableComponent body = Component.literal(lead.productDisplayName()).withStyle(sideColor(order));
        if (distinctOrders <= 1) {
            appendPrice(body, order);
        }
        return body;
    }

    private static @NotNull MutableComponent formatSingleChat(@NotNull OrderNotificationSubject subject, int filledDelta) {
        Order order = subject.order();
        String product = subject.productDisplayName();

        if (subject.topic() == OrderNotificationTopic.PARTIALLY_FILLED) {
            MutableComponent chat = Component.literal(fillPercentLabel(order) + "! ").withStyle(ChatFormatting.YELLOW)
                    .append(Component.literal(possessive(order) + " ").withStyle(ChatFormatting.GRAY))
                    .append(Component.literal(sideLabel(order)).withStyle(sideColor(order)))
                    .append(Component.literal(" filled ").withStyle(ChatFormatting.GRAY))
                    .append(Component.literal(String.format(Locale.US, "+%,d× ", filledDelta)).withStyle(ChatFormatting.GREEN))
                    .append(Component.literal(product).withStyle(ChatFormatting.WHITE));
            appendPrice(chat, order);
            chat.append(Component.literal(String.format(Locale.US, " (%,d/%,d)", order.filledAmount(), order.originalAmount()))
                    .withStyle(ChatFormatting.DARK_GRAY));
            return chat;
        }

        TopicStyle style = styleOf(subject.topic());
        String verbPhrase = switch (subject.topic()) {
            case COMPETITIVE -> " is now the top offer for ";
            case MATCHED -> " now matches the best price for ";
            case OUTBID -> " is no longer the top offer for ";
            case FILLED -> " was completely filled — ";
            case EXPIRED -> " expired — ";
            case PARTIALLY_FILLED -> " filled ";
        };

        MutableComponent chat = Component.literal(style.chatLead()).withStyle(style.color())
                .append(Component.literal(possessive(order) + " ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(sideLabel(order)).withStyle(sideColor(order)))
                .append(Component.literal(verbPhrase).withStyle(ChatFormatting.GRAY))
                .append(Component.literal(String.format(Locale.US, "%,d× ", order.originalAmount())).withStyle(ChatFormatting.GREEN))
                .append(Component.literal(product).withStyle(ChatFormatting.WHITE));
        appendPrice(chat, order);
        return chat;
    }


    private static @NotNull MutableComponent formatBatchedChat(
            @NotNull OrderNotificationSubject lead,
            int orderCount,
            int totalFilledDelta
    ) {
        Order order = lead.order();
        TopicStyle style = styleOf(lead.topic());
        String pluralSide = order.side() == TransactionType.Side.BUY ? "Buy Orders" : "Sell Offers";

        MutableComponent chat = Component.literal(style.chatLead()).withStyle(style.color())
                .append(Component.literal(String.format(Locale.US, "%,d ", orderCount)).withStyle(ChatFormatting.WHITE))
                .append(Component.literal(pluralSide).withStyle(sideColor(order)))
                .append(Component.literal(" for ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(lead.productDisplayName()).withStyle(ChatFormatting.WHITE))
                .append(Component.literal(style.batchSuffix()).withStyle(ChatFormatting.GRAY));
        if (lead.topic() == OrderNotificationTopic.PARTIALLY_FILLED && totalFilledDelta > 0) {
            chat.append(Component.literal(String.format(Locale.US, " (+%,d×)", totalFilledDelta))
                    .withStyle(ChatFormatting.GREEN));
        }
        return chat;
    }

    private @NotNull Component formatClickableChat(
            @NotNull MutableComponent chatLine,
            @NotNull String productDisplayName,
            boolean isCurrentProfile
    ) {
        if (!isCurrentProfile || !LocationAPI.INSTANCE.isOnSkyBlock()) {
            return chatLine;
        }
        return Component.empty()
                .append(chatLine)
                .append(Component.literal(" "))
                .append(clickCommand.clickHint())
                .withStyle(style -> style
                        .withClickEvent(clickCommand.toClickEvent(productDisplayName))
                        .withHoverEvent(new HoverEvent.ShowText(clickCommand.getTooltip())));
    }
}
