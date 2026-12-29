package com.github.mkram17.bazaarutils.utils.bazaar.components;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.components.LoreParser;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class PageSummaryParser {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(PageSummaryParser.class);

    private PageSummaryParser() {}

    /**
     * "- 2.0 coins each | 714,072x in 10 orders" (buy book) / "- 14.6 coins each | 37x from 1 offer" (sell book).
     */
    private static final Pattern PRICE_LEVEL_PATTERN = Pattern.compile("^- (?<price>[\\d,]+(?:\\.\\d+)?) coins each \\| (?<volume>[\\d,]+)x (?:in|from) (?<orders>[\\d,]+) (?:orders?|offers?)$");

    public record PageSummaryResult(@NotNull List<ParsedLevel> bidLevels, @NotNull List<ParsedLevel> askLevels) {
        public record ParsedLevel(double pricePerUnit, long volume, int orderCount) {
            public <O extends BazaarDataOrigin> @NotNull PriceLevel<O> toPriceLevel(@NotNull O origin) {
                return new PriceLevel<>(pricePerUnit, volume, orderCount, origin);
            }
        }
    }

    public static @NotNull PageSummaryResult parseItemPage(@NotNull ItemInfo buyOrderItem, @NotNull ItemInfo sellOfferItem) {
        var result = new PageSummaryResult(
                parsePriceLevels(buyOrderItem),
                parsePriceLevels(sellOfferItem));

        LOG.debug("Page summary parsed: {} bid levels, {} ask levels",
                result.bidLevels().size(), result.askLevels().size());

        return result;
    }

    private static @NotNull List<PageSummaryResult.ParsedLevel> parsePriceLevels(@NotNull ItemInfo item) {
        var levels = new ArrayList<PageSummaryResult.ParsedLevel>();
        for (Component line : LoreParser.lines(item.itemStack())) {
            String plain = Util.stripFormatCodes(line.getString()).trim();
            Matcher matcher = PRICE_LEVEL_PATTERN.matcher(plain);
            if (!matcher.matches()) continue;

            try {
                double price = LoreParser.parseDouble(matcher.group("price"));
                long volume = LoreParser.parseLong(matcher.group("volume"));
                int orders = LoreParser.parseInt(matcher.group("orders"));

                levels.add(new PageSummaryResult.ParsedLevel(price, volume, orders));
            } catch (Exception exception) {
                PlayerChat.error(
                        LOG,
                        ErrorSource.ofIds("parsers/page_summary/level", DebugDumpTopic.id("screen/history")),
                        "Failed to parse Bazaar price level line",
                        exception,
                        ErrorReport.create()
                                .field("line", plain)
                                .item("Summary Slot", item.slotIndex(), item.itemStack()));
            }
        }
        return List.copyOf(levels);
    }
}
