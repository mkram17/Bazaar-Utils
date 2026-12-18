package com.github.mkram17.bazaarutils.events.bazaar.chat.order;

import com.github.mkram17.bazaarutils.events.bazaar.chat.BazaarChatDispatch;
import com.github.mkram17.bazaarutils.events.bazaar.chat.BazaarChatDispatch.ChatMatch;
import com.github.mkram17.bazaarutils.events.bazaar.chat.BazaarChatEvent;
import org.jetbrains.annotations.NotNull;

import java.util.regex.Pattern;

/**
 * "[Bazaar] Allowed unit price: {allowedPrice} coins" — companion price cap emitted
 * immediately after {@link OrderRejectionEvent.Flip.Overbidding}.
 *
 * <p>Intentionally disjoint from {@link OrderRejectionEvent} so it never aborts a
 * subsequent in-flight flip request.
 */
public final class FlipAllowedUnitPriceEvent extends BazaarChatEvent {
    private static final Pattern PATTERN = Pattern.compile("^Allowed unit price: (?<price>[\\d,.]+) coins\\.?$");

    public final @NotNull String message;
    public final double allowedPrice;

    public FlipAllowedUnitPriceEvent(long receivedAt, @NotNull String message, double allowedPrice) {
        super(receivedAt);
        this.message = message;
        this.allowedPrice = allowedPrice;
    }

    private FlipAllowedUnitPriceEvent(@NotNull ChatMatch match) {
        this(match.receivedAt(), match.message(), match.decimal("price"));
    }

    public static void register(@NotNull BazaarChatDispatch.Builder dispatch) {
        dispatch.on("Allowed", PATTERN, FlipAllowedUnitPriceEvent::new);
    }
}
