package com.github.mkram17.bazaarutils.utils.dumps.formatters;

import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderSlotPosition;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpBuilder;
import org.jetbrains.annotations.NotNull;

/**
 * Expands an {@link Order} into structured {@link DebugDumpBuilder.DumpSection} fields
 * using Bazaar-Utils's compact DSL tokens.
 */
public final class OrderDumpFormatter {
    private OrderDumpFormatter() {}

    public static @NotNull String orderHeader(@NotNull Order order) {
        return "#%s %s %s @%s".formatted(
                order.shortId(),
                order.productId(),
                order.side(),
                order.price().describe()
        );
    }

    public static void appendOrderFields(
            @NotNull DebugDumpBuilder.DumpSection section,
            @NotNull Order order,
            boolean includeSlot
    ) {
        section.field("fill", "%s/%dx (claimed=%d, unclaimed=%d)".formatted(
                order.fill().describe(),
                order.originalAmount(),
                order.claimedAmount(),
                order.unclaimedFilled()
        ));

        if (includeSlot) {
            section.field("slot", formatSlotValue(order.slotPosition()));
        }

        section.field("attrib", formatAttribValue(order.attribution()))
                .field("status", order.status().describe());

        order.expiresAt().ifPresent(expiresAtMs ->
                section.field("expires", TimeUtil.formatLocalTime(expiresAtMs)));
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
                    .map(u -> "coop[peer=" + u + "]")
                    .orElse("coop[peer]");
        };
    }
}
