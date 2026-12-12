package com.github.mkram17.bazaarutils.utils.bazaar.components;

import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.dumps.ErrorReport;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.components.LoreParser;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class PageSummaryParser {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(PageSummaryParser.class);

    private PageSummaryParser() {}

    /**
     * "- 2.0 coins each | 714,072x in 10 orders" (buy book) / "- 14.6 coins each | 37x from 1 offer" (sell book).
     */
    private static final Pattern PRICE_LEVEL_PATTERN = Pattern.compile("- (?<price>[\\d,.]+) coins each \\| (?<volume>[\\d,]+)x (?:in|from) (?<orders>[\\d,]+) (?:orders?|offers?)");

    public record PageSummaryResult(List<ParsedLevel> bidLevels, List<ParsedLevel> askLevels) {
        public record ParsedLevel(double pricePerUnit, long volume, int orderCount) {}
    }

    public static PageSummaryResult parseItemPage(ItemInfo buyOrderItem, ItemInfo sellOfferItem) {
        var result = new PageSummaryResult(
                parsePriceLevels(buyOrderItem),
                parsePriceLevels(sellOfferItem));

        LOG.debug("Page summary parsed: {} bid levels, {} ask levels",
                result.bidLevels().size(), result.askLevels().size());

        return result;
    }

    private static List<PageSummaryResult.ParsedLevel> parsePriceLevels(ItemInfo item) {
        return LoreParser.lines(item.itemStack()).stream()
                .map(line -> parseLevel(line, item))
                .flatMap(Optional::stream)
                .toList();
    }

    private static Optional<PageSummaryResult.ParsedLevel> parseLevel(Component line, ItemInfo item) {
        String plain = Util.stripFormatCodes(line.getString());
        Matcher matcher = PRICE_LEVEL_PATTERN.matcher(plain);
        if (!matcher.find()) return Optional.empty();

        try {
            double price = LoreParser.parseDouble(matcher.group("price"));
            long volume = LoreParser.parseLong(matcher.group("volume"));
            int orders = LoreParser.parseInt(matcher.group("orders"));

            return Optional.of(new PageSummaryResult.ParsedLevel(price, volume, orders));
        } catch (Exception exception) {
            PlayerChat.error(
                    LOG,
                    "page-summary-parse-level",
                    "Failed to parse Bazaar price level line",
                    exception,
                    ErrorReport.create()
                            .field("line", plain)
                            .item("Summary Slot", item.slotIndex(), item.itemStack())
                            .attach(DebugDumpTopic.SCREEN_HISTORY));

            return Optional.empty();
        }
    }
}
