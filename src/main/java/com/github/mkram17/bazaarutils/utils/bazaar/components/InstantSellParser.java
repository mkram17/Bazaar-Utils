package com.github.mkram17.bazaarutils.utils.bazaar.components;

import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversions;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxContext;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRate;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.components.LoreParser;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure parser for Instant Sell buttons across overview/catalog and product pages.
 *
 * @see com.github.mkram17.bazaarutils.data.SellableAPI
 */
public final class InstantSellParser {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(InstantSellParser.class);
    private static final @NotNull ErrorSource.Scope ERRORS =
            ErrorSource.scopeIds("parsers/instant_sell", DebugDumpTopic.id("screen/history"));

    /** "Amount: 896x" — the "x" is a separate sibling but getString() concatenates */
    private static final Pattern AMOUNT_PATTERN = Pattern.compile("Amount: (?<amount>[\\d,]+)x");

    /** "Total: 532.2 coins" — confirmed from lore dump */
    private static final Pattern PRICE_PATTERN = Pattern.compile("Total: (?<price>[\\d,.]+) coins");

    /** Present when there are no buy orders for this item / the player doesn't hold essence to sell for it */
    private static final Pattern NO_INVENTORY_OR_ORDERS_PATTERN = Pattern.compile("No one is buying!|There are no Buy Orders!|None to sell in your inventory!");

    /** "Inventory: 896 items" or "Inventory: None" */
    private static final Pattern INVENTORY_PATTERN = Pattern.compile("Inventory: (?<inv>.+)");

    /** "Current tax: 1%" */
    private static final Pattern TAX_PATTERN = Pattern.compile("Current tax: (?<tax>[\\d.]+)%");

    private InstantSellParser() {}

    /**
     * Parses the instant-sell button present on catalog/overview pages
     * for data of what's currently sellable under the current screen context.
     *
     * <p>Targets</p>
     * <ul>
     *  <li>{@code MAIN_PAGE}: {@code OverviewLayouts.Main.SELL_INVENTORY},</li>
     *  <li>{@code SEARCH_PAGE}: {@code OverviewLayouts.Search.SELL_INVENTORY},</li>
     *  <li>{@code PRODUCTS_CATALOG_PAGE}: {@code ProductLayouts.Catalog.SELL_INVENTORY},</li>
     *  <li>{@code PRODUCT_PAGE}: {@code ProductLayouts.Page.SELL_INSTANTLY}</li>
     * </ul>
     */
    public static @NotNull SellableItemList parseInstantSellOrders(@NotNull ItemInfo instantSellItem) {
        var parsed = SellableItemList.parse(instantSellItem, "parseInstantSellOrders");

        LOG.debug("InstantSell (overview page) parsed: {} known items | {} folded to \"Other Items\"",
                parsed.items().size(), parsed.otherItems().map(SellableItemList.OtherItems::volume).orElse(0));

        return parsed;
    }

    /**
     * Parses the instant-sell button present on product pages for how much of the
     * player-held volume is sellable instantly, along with any observed tax rate.
     *
     * <p>Targets</p>
     * <ul>
     *  <li>{@code PRODUCT_PAGE}: {@code ProductLayouts.Page.SELL_INSTANTLY}</li>
     * </ul>
     */
    public static @NotNull Optional<ProductSellResult> parseProductPageOrder(@NotNull ItemInfo sellInstantlyItem) {
        List<Component> lines = LoreParser.lines(sellInstantlyItem.itemStack());

        String product = lines.isEmpty() ? null : Util.stripFormatCodes(lines.getFirst().getString()).trim();
        if (product == null || product.isEmpty()) {
            return Optional.empty();
        }

        String amountStr = null;
        String priceStr = null;
        String taxStr = null;
        boolean noInventory = false;
        boolean noOrders = false;

        for (Component line : lines) {
            String plain = Util.stripFormatCodes(line.getString());
            Matcher matcher;

            if (NO_INVENTORY_OR_ORDERS_PATTERN.matcher(plain).find()) {
                noOrders = true;
                break;
            }

            if (!noInventory && (matcher = INVENTORY_PATTERN.matcher(plain)).find()) {
                noInventory = matcher.group("inv").trim().startsWith("None");
                if (noInventory) break;
            } else if (amountStr == null && (matcher = AMOUNT_PATTERN.matcher(plain)).find()) {
                amountStr = matcher.group("amount");
            } else if (priceStr == null && (matcher = PRICE_PATTERN.matcher(plain)).find()) {
                priceStr = matcher.group("price");
            } else if (taxStr == null && (matcher = TAX_PATTERN.matcher(plain)).find()) {
                taxStr = matcher.group("tax");
            }

            if (amountStr != null && priceStr != null && taxStr != null) break;
        }

        if (noInventory) {
            LOG.debug("No inventory for '{}' — skipping", product);

            return Optional.empty();
        }

        if (noOrders) {
            LOG.debug("No buy orders for '{}' — skipping", product);

            return Optional.empty();
        }

        if (amountStr == null || priceStr == null) {
            PlayerChat.error(
                    LOG,
                    ERRORS.of("miss"),
                    "Failed to parse Instant Sell button lore for '" + product + "'",
                    ErrorReport.create()
                            .field("product", product)
                            .field("amount", amountStr)
                            .field("price", priceStr)
                            .item("Sell Instantly", sellInstantlyItem.slotIndex(), sellInstantlyItem.itemStack()));

            return Optional.empty();
        }

        try {
            int volume = LoreParser.parseInt(amountStr);
            if (volume <= 0) {
                LOG.debug("Skipping '{}' — non-positive quantity ({})", product, volume);

                return Optional.empty();
            }

            double totalPrice = LoreParser.parseDouble(priceStr);
            double pricePerUnit = PriceInfo.truncateNum(totalPrice / volume);

            Optional<OrderInfo> result = OrderInfo.of(product, TransactionType.Side.BUY, pricePerUnit, volume, false);

            if (result.isEmpty()) {
                BazaarConversions.reportUnresolvedProduct(LOG, product);

                return Optional.empty();
            }

            Optional<TaxRate> observedTax = Optional.empty();
            if (taxStr != null) {
                try {
                    observedTax = Optional.of(TaxRate.ofPercent(LoreParser.parseDouble(taxStr)));
                } catch (IllegalArgumentException exception) {
                    PlayerChat.error(
                            LOG,
                            ERRORS.of("tax", TaxContext.TOPIC),
                            "Failed to parse observed tax '" + taxStr + "' for '" + product + "'",
                            exception,
                            ErrorReport.create()
                                    .field("product", product)
                                    .field("tax", taxStr)
                                    .item("Sell Instantly", sellInstantlyItem.slotIndex(), sellInstantlyItem.itemStack()));
                }
            }

            LOG.debug("InstantSell (item page) parsed: {}", result.get());

            return Optional.of(new ProductSellResult(result.get(), observedTax));
        } catch (Exception exception) {
            PlayerChat.error(
                    LOG,
                    ERRORS.of("arithmetic"),
                    "Failed to parse Instant Sell numeric values for '" + product + "'",
                    exception,
                    ErrorReport.create()
                            .field("product", product)
                            .field("amount", amountStr)
                            .field("price", priceStr)
                            .item("Sell Instantly", sellInstantlyItem.slotIndex(), sellInstantlyItem.itemStack()));

            return Optional.empty();
        }
    }

    /** Parsed result from a product page's Instant Sell button. */
    public record ProductSellResult(@NotNull OrderInfo item, @NotNull Optional<TaxRate> observedTax) {
        public @NotNull SellableItemList toSellableList() {
            return new SellableItemList(List.of(item), Optional.empty());
        }
    }
}
