package com.github.mkram17.bazaarutils.utils.bazaar.components;

import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.dev.dumps.ErrorReport;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.components.LoreParser;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses {@link OrderInfo} from the "Confirm Buy Order" / "Confirm Sell Offer"
 * confirmation item stacks, and exact flip sell prices from the flip sign's input line.
 *
 * <p>The confirmation lore contains the exact, pre-tax price per unit as
 * displayed on the "Price per unit:" line, so no tax back-calculation is needed.
 *
 * <p>Buy lore shape (relevant lines only):
 * <pre>
 *   Price per unit: 3.8 coins
 *   Order: 71,680x Fig Log
 * </pre>
 *
 * <p>Sell lore shape (relevant lines only):
 * <pre>
 *   Price per unit: 4.6 coins
 *   Selling: 291x Fig Log
 * </pre>
 */
public final class TransactionConfirmationParser {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(TransactionConfirmationParser.class);

    /** "Price per unit: 3.8 coins" — the raw pre-tax unit price. */
    private static final Pattern PRICE_PATTERN = Pattern.compile("Price per unit: (?<price>[\\d,.]+) coins");

    /** "Order: 71,680x Fig Log" */
    private static final Pattern BUY_AMOUNT_PATTERN = Pattern.compile("Order: (?<volume>[\\d,]+)x (?<product>.+)");

    /** "Selling: 291x Fig Log" */
    private static final Pattern SELL_AMOUNT_PATTERN = Pattern.compile("Selling: (?<volume>[\\d,]+)x (?<product>.+)");

    private TransactionConfirmationParser() {}

    public static Optional<OrderInfo> parseBuyOrder(@Nullable ItemInfo confirmItem) {
        return parse(confirmItem, TransactionType.Side.BUY, BUY_AMOUNT_PATTERN);
    }

    public static Optional<OrderInfo> parseSellOffer(@Nullable ItemInfo confirmItem) {
        return parse(confirmItem, TransactionType.Side.SELL, SELL_AMOUNT_PATTERN);
    }

    /**
     * Parses the player-entered unit sell price from the flip price sign's input line
     * ({@code lines[0]} only — lines 1–3 carry Hypixel's prompt/previous-price text and
     * must never be folded into the input). Supports commas and {@code k}/{@code m}/{@code b}
     * shorthands.
     */
    public static Optional<Double> parseFlipPrice(@NotNull String[] lines) {
        if (lines.length == 0 || lines[0] == null) return Optional.empty();

        String input = Util.stripFormatCodes(lines[0]).trim();
        if (input.isEmpty()) return Optional.empty();

        try {
            double raw = Util.parseDoubleNumber(input);

            return PriceInfo.isValidHypixelPrice(raw)
                    ? Optional.of(PriceInfo.truncateNum(raw))
                    : Optional.empty();
        } catch (NumberFormatException ignored) {
            LOG.trace("Ignored non-numeric flip sign input '{}'", input);

            return Optional.empty();
        }
    }

    private static Optional<OrderInfo> parse(@Nullable ItemInfo confirmItem, TransactionType.Side side, Pattern amountPattern) {
        if (confirmItem == null || confirmItem.isEmpty()) return Optional.empty();

        List<Component> lore = LoreParser.lines(confirmItem.itemStack());

        String product = null;
        String priceStr = null;
        String volumeStr = null;

        for (Component line : lore) {
            String plain = Util.stripFormatCodes(line.getString());
            Matcher matcher;

            if (priceStr == null && (matcher = PRICE_PATTERN.matcher(plain)).find()) {
                priceStr = matcher.group("price");
            } else if (volumeStr == null && (matcher = amountPattern.matcher(plain)).find()) {
                volumeStr = matcher.group("volume");
                product = matcher.group("product").trim();
            }

            if (priceStr != null && volumeStr != null) break;
        }

        if (priceStr == null || volumeStr == null || product == null) {
            PlayerChat.error(
                    LOG,
                    "transaction-confirmation-parse-miss",
                    "Failed to parse " + side + " confirmation lore",
                    ErrorReport.create()
                            .field("side", side)
                            .field("price", priceStr)
                            .field("volume", volumeStr)
                            .field("product", product)
                            .item("Confirm Item", confirmItem.slotIndex(), confirmItem.itemStack())
                            .attach("screen:history"));

            return Optional.empty();
        }

        try {
            double price = LoreParser.parseDouble(priceStr);
            int volume = LoreParser.parseInt(volumeStr);

            return OrderInfo.of(product, side, price, volume, true);
        } catch (Exception exception) {
            PlayerChat.error(
                    LOG,
                    "transaction-confirmation-parse-arithmetic",
                    "Failed to parse numeric values in " + side + " confirmation lore",
                    exception,
                    ErrorReport.create()
                            .field("side", side)
                            .field("price", priceStr)
                            .field("volume", volumeStr)
                            .item("Confirm Item", confirmItem.slotIndex(), confirmItem.itemStack())
                            .attach("screen:history"));

            return Optional.empty();
        }
    }
}