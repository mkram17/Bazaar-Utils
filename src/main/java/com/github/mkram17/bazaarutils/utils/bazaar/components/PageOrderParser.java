package com.github.mkram17.bazaarutils.utils.bazaar.components;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversions;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.bazaar.components.order.ParsedPageOrder;
import com.github.mkram17.bazaarutils.utils.bazaar.components.order.ParsedPageOrder.ExpiryObservation;
import com.github.mkram17.bazaarutils.utils.bazaar.components.order.ParsedPageOrder.ExpiryPrecision;
import com.github.mkram17.bazaarutils.utils.bazaar.components.order.ParsedPageOrder.FillBreakdown;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.OrdersPageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxContext;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRate;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderFill;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.dev.dumps.ErrorReport;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.components.LoreParser;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts Bazaar order data from the Orders page container lore.
 *
 * <p>Only slots that pass {@link OrdersPageLayout#isOrderSlot} are considered;
 * frame and border glass slots are structurally excluded before any parsing.
 */
public final class PageOrderParser {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(PageOrderParser.class);

    /** Order/offer product name — "BUY Enchanted Coal" / "SELL Enchanted Coal". */
    private static final Pattern PRODUCT_PATTERN = Pattern.compile("(?<side>BUY|SELL)\\s+(?<product>.+)");

    /**
     * "Order amount: 71,680x" (buy) or "Offer amount: 16x" (sell).
     * Hypixel never abbreviates this line.
     */
    private static final Pattern AMOUNT_PATTERN = Pattern.compile("(?:Order|Offer) amount: (?<amount>[\\d,]+)x");

    /**
     * "Filled: 1.4k/71.7k (2%)" or "Filled: 71.7k/71.7k 100%!"
     * Captures the numerator only; denominator is redundant.
     * Absent when nothing has filled yet.
     */
    private static final Pattern FILLED_PATTERN = Pattern.compile("Filled: (?<filled>[\\d,.kKmMbB]+)/");

    /**
     * Detects the bold "100%!" completion marker.
     * When present, {@link #resolveScreenFill} short-circuits to {@code totalAmount}.
     */
    private static final Pattern FULL_FILL_PATTERN = Pattern.compile("100%!");

    /**
     * "Expires in 10h!", "Expires in 45m!", or "Expires in 30s!" — present when ≤ 48 hours remain.
     * Order is still active and matching in the market.
     */
    private static final Pattern EXPIRES_IN_PATTERN = Pattern.compile("Expires in (?<amount>[\\d.]+)(?<unit>[hms])!");

    /**
     * "Expired!" — the order has lapsed. Hypixel removed its unfilled volume
     * from the market book. The slot remains for reclaim.
     */
    private static final Pattern EXPIRED_PATTERN = Pattern.compile("^Expired!$");

    /** "Price per unit: 2.8 coins" */
    private static final Pattern PRICE_PATTERN = Pattern.compile("Price per unit: (?<price>[\\d,.]+) coins");

    /**
     * Present on all orders when the profile is in a co-op.
     * "By: [MVP+] PlayerUsername" or "By: PlayerUsername" (rankless).
     * Absent entirely when the profile is not in a co-op.
     */
    private static final Pattern COOP_AUTHOR_PATTERN = Pattern.compile("By: (?:\\[.*?] )?(?<username>[A-Za-z0-9_]{3,16})");

    /**
     * "Vendors:" or "Single vendor:" — introduces the per-contributor fill breakdown
     * for a BUY order (who SOLD into it). The SELL-side is equivalent ("Customers:" /
     * "Single customer:").
     */
    private static final Pattern FILL_CONTRIBUTION_HEADER_PATTERN = Pattern.compile("(?:Single vendor|Vendors|Single customer|Customers):");

    /**
     * "- 71,680x [MVP+] ZavenLoth 1h ago" / "2d ago" — one contributor's exact,
     * never-abbreviated unit count, plus a name/rank/time label.
     */
    private static final Pattern FILL_CONTRIBUTION_ENTRY_PATTERN = Pattern.compile("- (?<amount>[\\d,]+)x (?:\\[.*?] )?(?<username>[A-Za-z0-9_]{3,16}) (?<duration>[\\d.]+)(?<unit>[dhms])");

    /** "+ 1 others" / "+ 15 others" — the vendor list was capped; the visible entries are a partial list, not the whole breakdown. */
    private static final Pattern FILL_CONTRIBUTIONS_TRUNCATED_PATTERN = Pattern.compile("\\+ \\d+ others?");

    /** Hypixel shows at most this many raw contributor lines before switching to a "+N others" summary. */
    private static final int MAX_VISIBLE_CONTRIBUTORS = 7;

    /**
     * BUY order: "You have 1,429 items to claim!"
     * Value is in item units; may use k/M/B shorthand.
     */
    private static final Pattern BUY_CLAIM_PATTERN = Pattern.compile("You have (?<claimable>[\\d,.kKmMbB]+) items to claim!");

    /**
     * SELL offer: "You have 74.4 coins to claim!"
     * Value is post-tax coins; unit count is back-calculated in {@link #resolveRawClaimableUnits}.
     */
    private static final Pattern SELL_CLAIM_PATTERN = Pattern.compile("You have (?<claimable>[\\d,.kKmMbB]+) coins to claim!");

    private PageOrderParser() {}

    // ── Public API ────────────────────────────────────────────────────────────

    public static List<ParsedPageOrder> parse(List<ItemInfo> items, int containerSize, ProfileKey key, String localPlayerName, boolean isKnownCoop, BazaarDataOrigin.OrdersScreen origin) {
        var result = items.stream()
                .filter(item -> !item.isEmpty())
                .filter(item -> OrdersPageLayout.isOrderSlot(item.slotIndex(), containerSize))
                .map(item -> parseEntry(item, key, localPlayerName, isKnownCoop, origin))
                .filter(Objects::nonNull)
                .toList();

        if (LOG.isDebugEnabled()) {
            for (var entry : result) {
                LOG.debug("Slot#{} attr={} exp={} → {} {} {}x @ {} | filled={} claimable={} claimed={} | contributors={}(truncated={})",
                        entry.item().slotIndex(),
                        entry.attribution(),
                        entry.expired(),
                        entry.info().getProductId(),
                        entry.info().getTransaction().getSide(),
                        entry.info().getVolume(),
                        Describable.formatPrice(entry.info().getPricePerItem()),
                        entry.fill(),
                        entry.claimableAmount(),
                        entry.screenClaimed(),
                        entry.contributors().contributions().size(),
                        entry.contributors().truncated());
            }
        }

        return result;
    }

    private static @Nullable ParsedPageOrder parseEntry(ItemInfo item, ProfileKey key, String localPlayerName, boolean isKnownCoop, BazaarDataOrigin.OrdersScreen origin) {
        var name = item.itemStack().getCustomName();
        if (name == null) {
            LOG.warn("Slot#{} → null custom name (unexpected after slot filter)", item.slotIndex());

            return null;
        }

        String plainName = Util.stripFormatCodes(name.getString());
        Matcher productMatcher = PRODUCT_PATTERN.matcher(plainName);
        if (!productMatcher.find()) {
            LOG.warn("Slot#{} → name pattern miss — name='{}'", item.slotIndex(), plainName);

            return null;
        }

        TransactionType.Side side = "BUY".equals(productMatcher.group("side")) ? TransactionType.Side.BUY : TransactionType.Side.SELL;
        String productName = productMatcher.group("product").strip();

        List<Component> lore = LoreParser.lines(item.itemStack());

        String priceStr = null;
        String totalStr = null;
        String claimStr = null;
        String filledStr = null;
        String byUsername = null;
        boolean fullyFilled = false;
        boolean expired = false;
        String expiryAmountStr = null;
        String expiryUnitStr = null;

        Pattern claimPattern = side == TransactionType.Side.BUY
                ? BUY_CLAIM_PATTERN : SELL_CLAIM_PATTERN;

        for (Component line : lore) {
            String plain = Util.stripFormatCodes(line.getString()).trim();
            Matcher matcher;

            if (totalStr == null && (matcher = AMOUNT_PATTERN.matcher(plain)).find()) {
                totalStr = matcher.group("amount");
            } else if (filledStr == null && (matcher = FILLED_PATTERN.matcher(plain)).find()) {
                filledStr = matcher.group("filled");
                fullyFilled = FULL_FILL_PATTERN.matcher(plain).find();
            } else if (priceStr == null && (matcher = PRICE_PATTERN.matcher(plain)).find()) {
                priceStr = matcher.group("price");
            } else if (claimStr == null && (matcher = claimPattern.matcher(plain)).find()) {
                claimStr = matcher.group("claimable");
            } else if (byUsername == null && (matcher = COOP_AUTHOR_PATTERN.matcher(plain)).find()) {
                byUsername = matcher.group("username");
            } else if (!expired && EXPIRED_PATTERN.matcher(plain).find()) {
                expired = true;
            } else if (expiryAmountStr == null && (matcher = EXPIRES_IN_PATTERN.matcher(plain)).find()) {
                expiryAmountStr = matcher.group("amount");
                expiryUnitStr = matcher.group("unit");
            }
        }

        if (totalStr == null || priceStr == null) {
            PlayerChat.error(
                    LOG,
                    "page-order-parse-miss",
                    "Failed to parse order in slot #" + item.slotIndex() + " (lore pattern miss)",
                    ErrorReport.create()
                            .item("Order Slot", item.slotIndex(), item.itemStack())
                            .attach("screen:orders"));

            return null;
        }

        int totalAmount;
        double price;
        int correctedFill;
        int claimableAmount;
        FillBreakdown contributors;
        @Nullable ExpiryObservation parsedExpiry;

        try {
            parsedExpiry = expiryAmountStr != null && expiryUnitStr != null
                    ? resolveExpiry(expiryAmountStr, expiryUnitStr, origin.observedAt())
                    : null;
            contributors = parseContributors(lore);
            totalAmount = LoreParser.parseInt(totalStr);
            price = LoreParser.parseDouble(priceStr);

            int filledAmount = resolveScreenFill(filledStr, fullyFilled, totalAmount);
            int rawClaimable = resolveRawClaimableUnits(side, key, claimStr, price);
            int clampedClaimable = Math.min(rawClaimable, totalAmount);

            correctedFill = Math.clamp(filledAmount, clampedClaimable, totalAmount);

            var exactFill = contributors.exactFillTotal();
            if (exactFill.isPresent()) {
                int vendorDerivedFill = Math.clamp(exactFill.getAsInt(), clampedClaimable, totalAmount);

                if (vendorDerivedFill != correctedFill) {
                    LOG.debug("Slot#{} — vendor breakdown corrected fill {} → {} ({} contributors, exact)",
                            item.slotIndex(), correctedFill, vendorDerivedFill, contributors.contributions().size());
                }

                correctedFill = vendorDerivedFill;
            }

            claimableAmount = Math.clamp(rawClaimable, 0, correctedFill);
        } catch (Exception exception) {
            PlayerChat.error(
                    LOG,
                    "page-order-parse-arithmetic",
                    "Failed to parse numeric values for order in slot #" + item.slotIndex(),
                    exception,
                    ErrorReport.create()
                            .field("total", totalStr)
                            .field("price", priceStr)
                            .field("filled", filledStr)
                            .field("claim", claimStr)
                            .item("Order Slot", item.slotIndex(), item.itemStack())
                            .attach("screen:orders"));

            return null;
        }

        Optional<OrderInfo> info = OrderInfo.of(productName, side, price, totalAmount, true);
        if (info.isEmpty()) {
            BazaarConversions.reportUnresolvedProduct(LOG, productName);

            return null;
        }

        OrderAttribution attribution = OrderAttribution.fromByLine(byUsername, localPlayerName, isKnownCoop);

        @Nullable ExpiryObservation finalExpiry = parsedExpiry != null
                ? parsedExpiry
                : expired
                ? new ExpiryObservation(origin.observedAt(), ExpiryPrecision.EXPIRED)
                : null;

        OrderStatus observedStatus = OrderStatus.observed(correctedFill, info.get().getVolume(), expired, origin.observedAt());

        boolean filledAbbreviated = filledStr != null && !fullyFilled && hasAbbreviationSuffix(filledStr);
        boolean fillExact = !filledAbbreviated
                || correctedFill >= totalAmount
                || contributors.exactFillTotal().isPresent();

        OrderFill.Confirmed fill = fillExact
                ? OrderFill.exact(correctedFill)
                : OrderFill.truncated(correctedFill);

        boolean claimableAbbreviated = claimStr != null && hasAbbreviationSuffix(claimStr);

        return new ParsedPageOrder(
                info.get(),
                item,
                fill,
                claimableAmount,
                claimableAbbreviated,
                attribution,
                observedStatus,
                Optional.ofNullable(finalExpiry),
                contributors
        );
    }

    private static boolean hasAbbreviationSuffix(String value) {
        if (value.isEmpty()) return false;
        char last = Character.toLowerCase(value.charAt(value.length() - 1));
        return last == 'k' || last == 'm' || last == 'b';
    }

    private static FillBreakdown parseContributors(List<Component> lore) {
        var contributions = new ArrayList<FillBreakdown.Contribution>();
        boolean truncated = false;
        boolean inBlock = false;

        for (Component line : lore) {
            String plain = Util.stripFormatCodes(line.getString()).trim();

            if (!inBlock) {
                inBlock = FILL_CONTRIBUTION_HEADER_PATTERN.matcher(plain).find();
                continue;
            }

            Matcher entryMatcher = FILL_CONTRIBUTION_ENTRY_PATTERN.matcher(plain);
            boolean isEntry = entryMatcher.find();

            if (isEntry && contributions.size() < MAX_VISIBLE_CONTRIBUTORS) {
                int amount = LoreParser.parseInt(entryMatcher.group("amount"));
                String label = entryMatcher.group("username").trim();

                contributions.add(new FillBreakdown.Contribution(amount, label));
                continue;
            }

            // Fail safe: an unrecognized "- " bullet inside the block (e.g. an unexpected
            // time unit or formatting change) marks the breakdown truncated so a partial
            // sum can never overwrite correctedFill downward.
            truncated = isEntry
                    || FILL_CONTRIBUTIONS_TRUNCATED_PATTERN.matcher(plain).find()
                    || plain.startsWith("- ");
            break;
        }

        return new FillBreakdown(List.copyOf(contributions), truncated);
    }

    /**
     * Resolves the filled numerator from lore to an item count, clamped to {@code totalAmount}.
     * When {@code fullyFilled} is {@code true} ("100%!"), returns {@code totalAmount} directly.
     */
    private static int resolveScreenFill(@Nullable String filledStr, boolean fullyFilled, int totalAmount) {
        if (fullyFilled) return totalAmount;
        if (filledStr == null) return 0;

        long parsed = Math.round(Util.parseDoubleNumber(Util.removeFormatting(filledStr)));

        return (int) Math.clamp(parsed, 0L, totalAmount);
    }

    /**
     * Resolves the claim line to a raw claimable unit count with no clamping applied.
     *
     * <h3>BUY orders</h3>
     * "You have N items to claim!" — N is in item units, parsed with k/M/B support.
     *
     * <h3>SELL offers</h3>
     * "You have X coins to claim!" — X is post-tax decimal coins, possibly k/M/B-abbreviated.
     * Unit count = {@code round(coins / (pricePerItem * (1 - tax)))}.
     */
    private static int resolveRawClaimableUnits(TransactionType.Side side, ProfileKey key, @Nullable String claimStr, double pricePerItem) {
        if (claimStr == null) return 0;

        double parsed = Util.parseDoubleNumber(Util.removeFormatting(claimStr));
        if (side == TransactionType.Side.BUY) {
            return (int) Math.clamp(Math.round(parsed), 0L, Integer.MAX_VALUE);
        }

        TaxRate taxRate = TaxContext.effectiveTax(key);
        double pricePostTax = taxRate.applyTo(pricePerItem);

        return pricePostTax <= 0.0 ? 0 : (int) Math.clamp(Math.round(parsed / pricePostTax), 0L, Integer.MAX_VALUE);
    }

    private static ExpiryObservation resolveExpiry(String amount, String unit, long observedAt) {
        double value = Double.parseDouble(amount);

        ExpiryPrecision precision = switch (unit) {
            case "h" -> ExpiryPrecision.HOURS;
            case "m" -> ExpiryPrecision.MINUTES;
            case "s" -> ExpiryPrecision.SECONDS;
            default -> throw new IllegalArgumentException("Unknown expiry unit: " + unit);
        };

        return new ExpiryObservation(observedAt + (long) (value * precision.windowMs()), precision);
    }
}
