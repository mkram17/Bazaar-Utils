package com.github.mkram17.bazaarutils.utils.bazaar.components;

import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversions;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.dumps.ErrorReport;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.components.LoreParser;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shared parsed output for sellable item-line lists (Instant Sell overview and Sell Sacks).
 */
public record SellableItemList(
        @NotNull List<OrderInfo> items,
        @NotNull Optional<OtherItems> otherItems
) {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(SellableItemList.class);

    public static final SellableItemList EMPTY = new SellableItemList(List.of(), Optional.empty());

    public SellableItemList {
        items = List.copyOf(items);
    }

    /** Volume folded under the "Other items" aggregation line — volume and total value actionable only, no per-product breakdown. */
    public record OtherItems(int volume, double totalValue) {
        public static final Codec<OtherItems> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.INT.fieldOf("volume").forGetter(OtherItems::volume),
                Codec.DOUBLE.fieldOf("totalValue").forGetter(OtherItems::totalValue)
        ).apply(instance, OtherItems::new));
    }

    public static final Codec<SellableItemList> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            OrderInfo.CODEC.listOf().fieldOf("items").forGetter(SellableItemList::items),
            OtherItems.CODEC.optionalFieldOf("otherItems").forGetter(SellableItemList::otherItems)
    ).apply(instance, SellableItemList::new));

    /**
     * Each sellable-item entry in instant-sell / sell-sacks lore:
     * {@code " 432x Fig Log for 1,296 coins"}
     */
    private static final Pattern ITEM_LINE_PATTERN =
            Pattern.compile("(?<volume>[\\d,]+)x (?<product>.+?) for (?<price>[\\d,.]+) coins");

    /** Shared item-line parser used by both {@link InstantSellParser#parseInstantSellOrders} and {@link SellSacksParser#parseSackOrders}. */
    static @NotNull SellableItemList parse(@NotNull ItemInfo item, @NotNull String logContext) {
        List<OrderInfo> items = new ArrayList<>();
        Optional<OtherItems> otherItems = Optional.empty();

        for (Component line : LoreParser.lines(item.itemStack())) {
            String plain = Util.stripFormatCodes(line.getString());
            Matcher matcher = ITEM_LINE_PATTERN.matcher(plain);
            if (!matcher.find()) continue;

            String product = matcher.group("product").trim();

            try {
                int volume = LoreParser.parseInt(matcher.group("volume"));

                // Items with no buy orders appear with 0 quantity — skip them
                // rather than dividing by zero or producing a meaningless order.
                if (volume <= 0) {
                    LOG.debug("{}: skipping '{}' — non-positive quantity ({})", logContext, product, volume);

                    continue;
                }

                double totalPrice = LoreParser.parseDouble(matcher.group("price"));
                double pricePerUnit = PriceInfo.truncateNum(totalPrice / volume);

                if (product.equals("Other items")) {
                    otherItems = Optional.of(new OtherItems(volume, totalPrice));
                } else {
                    Optional<OrderInfo> result = OrderInfo.of(product, TransactionType.Side.BUY, pricePerUnit, volume, false);

                    if (result.isEmpty()) {
                        BazaarConversions.reportUnresolvedProduct(LOG, product);

                        continue;
                    }

                    items.add(result.get());
                }
            } catch (Exception exception) {
                PlayerChat.error(
                        LOG,
                        "sellable-item-list-parse",
                        logContext + ": failed to parse sellable lore line",
                        exception,
                        ErrorReport.create()
                                .field("context", logContext)
                                .field("line", plain)
                                .item("Sellable Button", item.slotIndex(), item.itemStack())
                                .attach(DebugDumpTopic.SCREEN_HISTORY));
            }
        }

        return new SellableItemList(items, otherItems);
    }
}
