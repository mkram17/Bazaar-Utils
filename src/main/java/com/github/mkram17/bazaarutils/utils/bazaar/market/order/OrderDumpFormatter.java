package com.github.mkram17.bazaarutils.utils.bazaar.market.order;

import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.debug.DebugBuilder;
import org.jetbrains.annotations.NotNull;

/**
 * Imperative {@link DebugBuilder} helpers and compact DSL token formatters for {@link Order}.
 */
public final class OrderDumpFormatter {
    private OrderDumpFormatter() {}

    /** Appends order body fields without the {@code slot} line (for slot-indexed lists). */
    public static void appendFields(@NotNull DebugBuilder dump, @NotNull Order order) {
        appendFields(dump, order, false);
    }

    /** Appends a full order entry: {@code order: <header>} followed by body fields including {@code slot}. */
    public static void appendEntry(@NotNull DebugBuilder dump, @NotNull Order order) {
        dump.field("order", orderHeader(order));
        appendFields(dump, order, true);
    }

    public static @NotNull String orderHeader(@NotNull Order order) {
        return "#%s %s %s @%s".formatted(
                order.shortId(),
                order.productId(),
                order.side(),
                order.price().describe()
        );
    }

    public static @NotNull String formatSlotValue(@NotNull OrderSlotPosition position) {
        return switch (position) {
            case OrderSlotPosition.OnScreen(int slot) -> "on-screen[pos=" + slot + "]";
            case OrderSlotPosition.OffScreen(int logicalPos) -> "off-screen[pos=" + logicalPos + "]";
            case OrderSlotPosition.Unknown ignored -> "unknown";
            case OrderSlotPosition.Terminal ignored -> "terminal";
        };
    }

    public static @NotNull String formatAttribValue(@NotNull OrderAttribution attribution) {
        return switch (attribution) {
            case OrderAttribution.Self ignored -> "self";
            case OrderAttribution.SelfInCoop ignored -> "coop[self]";
            case OrderAttribution.CoopPeer(var username) -> username
                    .map(name -> "coop[peer=" + name + "]")
                    .orElse("coop[peer]");
        };
    }

    private static void appendFields(@NotNull DebugBuilder dump, @NotNull Order order, boolean includeSlot) {
        dump.field("fill", "%s/%dx (claimed=%d, unclaimed=%d)".formatted(
                order.progress().describe(),
                order.originalAmount(),
                order.claimedAmount(),
                order.unclaimedFilled()
        ));
        if (includeSlot) {
            dump.field("slot", formatSlotValue(order.slotPosition()));
        }
        dump.field("attrib", formatAttribValue(order.attribution()));
        dump.field("status", order.status().describe());
        order.expiresAt().ifPresent(expiresAtMs -> dump.field("expires", TimeUtil.formatLocalTime(expiresAtMs)));
    }
}
