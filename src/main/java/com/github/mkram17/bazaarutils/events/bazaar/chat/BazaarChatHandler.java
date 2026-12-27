package com.github.mkram17.bazaarutils.events.bazaar.chat;

import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.chat.market.InstantDealChatEvent;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.FlipAllowedUnitPriceEvent;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderChatEvent;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderRejectionEvent;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.api.events.chat.ChatReceivedEvent;

import java.util.Optional;

import static com.github.mkram17.bazaarutils.BazaarUtils.EVENT_BUS;

/**
 * Single ingress listener for Hypixel {@code [Bazaar] } chat notifications.
 *
 * <p>Strips formatting once, fast-rejects non-Bazaar chat, dispatches via
 * {@link BazaarChatDispatch}, and posts the resulting {@link BazaarChatEvent}
 * with no further interpretation.
 */
@Module
public final class BazaarChatHandler extends BUListener {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(BazaarChatHandler.class);

    private static final BazaarChatDispatch DISPATCH = BazaarChatDispatch.builder()
            .include(OrderChatEvent::register)
            .include(OrderRejectionEvent::register)
            .include(FlipAllowedUnitPriceEvent::register)
            .include(InstantDealChatEvent::register)
            .build();

    /** Pure parsing entry point for tests and offline verification (no EventBus side effects). */
    public static @NotNull Optional<BazaarChatEvent> parse(@NotNull String strippedMessage, long receivedAt) {
        return DISPATCH.parse(strippedMessage, receivedAt);
    }

    @Subscription(priority = Priority.HIGHEST)
    @OnlyOnSkyBlock
    private void onChat(@NotNull ChatReceivedEvent.Pre event) {
        String message = Util.stripFormatCodes(event.getComponent().getString());
        if (!message.startsWith(BazaarChatDispatch.BAZAAR_PREFIX)) return;

        try {
            DISPATCH.parse(message, System.currentTimeMillis()).ifPresent(parsed -> {
                parsed.attachComponent(event.getComponent());
                LOG.debug("Parsed {} — {}", parsed.getClass().getSimpleName(), message);

                parsed.post(EVENT_BUS);
                if (parsed.isChatSuppressed()) {
                    event.cancel();
                }
            });
        } catch (NumberFormatException exception) {
            PlayerChat.error(
                    LOG,
                    "bazaar-chat-parse",
                    "Failed to parse numeric values in Bazaar chat message",
                    exception,
                    ErrorReport.create()
                            .field("chat", message)
                            .attach(DebugDumpTopic.REQUESTS));
        }
    }
}
