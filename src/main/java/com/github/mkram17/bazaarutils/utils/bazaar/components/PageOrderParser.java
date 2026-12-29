package com.github.mkram17.bazaarutils.utils.bazaar.components;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversions;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.bazaar.components.order.ParsedPageOrder.ExpiryObservation;
import com.github.mkram17.bazaarutils.utils.bazaar.components.order.ParsedPageOrder.ExpiryPrecision;
import com.github.mkram17.bazaarutils.utils.bazaar.components.order.ParsedPageOrder.FillBreakdown;
import com.github.mkram17.bazaarutils.utils.bazaar.components.order.ParsedPageOrder;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OrdersPageLayout;
import com.github.mkram17.bazaarutils.utils.NumberScale;
import com.github.mkram17.bazaarutils.utils.bazaar.market.BazaarNumberFormat;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.UnitCount;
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
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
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
    private static final @NotNull ErrorSource.Scope ERRORS =
            ErrorSource.scopeIds("parsers/page_order", DebugDumpTopic.id("screen/history"));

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
     * "- 71,680x [MVP+] ZavenLoth 1h ago" / "- 1024x [VIP+] FiendChil now" — one contributor's
     * exact, never-abbreviated unit count, plus a name/rank/time label.
     */
    private static final Pattern FILL_CONTRIBUTION_ENTRY_PATTERN = Pattern.compile(
            "- (?<amount>[\\d,]+)x (?:\\[.*?] )?(?<username>[A-Za-z0-9_]{3,16}) (?:(?<duration>[\\d.]+)(?<unit>[dhms])|now)");

    /** "+ 1 others" / "+ 15 others" — the vendor list was capped; the visible entries are a partial list, not the whole breakdown. */
    private static final Pattern FILL_CONTRIBUTIONS_TRUNCATED_PATTERN = Pattern.compile("\\+ \\d+ others?");

    /** Hypixel shows at most this many raw contributor lines before switching to a "+N others" summary. */
    private static final int MAX_VISIBLE_CONTRIBUTORS = 7;

    /**
     * BUY order: "You have 1,429 items to claim!" / "You have 1 item to claim!"
     * Value is in item units; may use k/M/B shorthand.
     */
    private static final Pattern BUY_CLAIM_PATTERN = Pattern.compile("You have (?<claimable>[\\d,.kKmMbB]+) items? to claim!");

    /**
     * SELL offer: "You have 74.4 coins to claim!" / "You have 1 coin to claim!"
     * Value is post-tax coins; unit count is back-calculated in {@link #resolveRawClaimableUnits}.
     */
    private static final Pattern SELL_CLAIM_PATTERN = Pattern.compile("You have (?<claimable>[\\d,.kKmMbB]+) coins? to claim!");

    /** Advertised on claimable BUY orders when the product is sackable and the player owns a matching sack. */
    private static final String CLAIM_TO_SACKS_LORE = "Shift Left-click to claim into Sacks!";

    private PageOrderParser() {}

    // ── Public API ────────────────────────────────────────────────────────────

    /** {@code true} when {@code stack}'s lore advertises Hypixel's shift-left-click claim-into-sacks action. */
    public static boolean isSackClaimable(@NotNull ItemStack stack) {
        if (stack.isEmpty()) return false;
        for (Component line : LoreParser.lines(stack)) {
            if (CLAIM_TO_SACKS_LORE.equals(Util.stripFormatCodes(line.getString()).trim())) {
                return true;
            }
        }
        return false;
    }

    public static @NotNull List<ParsedPageOrder> parse(@NotNull List<ItemInfo> items, int containerSize, @NotNull ProfileKey key, @NotNull String localPlayerName, boolean isKnownCoop, @NotNull BazaarDataOrigin.OrdersScreen origin) {
        var result = items.stream()
                .filter(item -> !item.isEmpty())
                .filter(item -> OrdersPageLayout.isOrderSlot(item.slotIndex(), containerSize))
                .map(item -> parseEntry(item, key, localPlayerName, isKnownCoop, origin))
                .filter(Objects::nonNull)
                .toList();

        if (LOG.isDebugEnabled()) {
            for (var entry : result) {
                LOG.debug("Slot#{} {} exp={} → {} {} {}x @ {} | filled={} claimable={} claimed={} | contributors={}(truncated={})",
                        entry.item().slotIndex(),
                        entry.attribution(),
                        entry.expired(),
                        entry.info().getProductId(),
                        entry.info().getTransaction().getSide(),
                        entry.info().getVolume(),
                        Describable.price(entry.info().getPricePerItem()),
                        entry.fill(),
                        entry.claimable(),
                        entry.displayScreenClaimed(),
                        entry.contributors().contributions().size(),
                        entry.contributors().truncated());
            }
        }

        return result;
    }

    private static @Nullable ParsedPageOrder parseEntry(@NotNull ItemInfo item, @NotNull ProfileKey key, @NotNull String localPlayerName, boolean isKnownCoop, @NotNull BazaarDataOrigin.OrdersScreen origin) {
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
        var plainLore = new ArrayList<String>(lore.size());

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
            plainLore.add(plain);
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
                    ERRORS.of("miss"),
                    "Failed to parse order in slot #" + item.slotIndex() + " (lore pattern miss)",
                    ErrorReport.create()
                            .field("product", productName)
                            .field("side", side)
                            .field("total", totalStr)
                            .field("price", priceStr)
                            .item("Order Slot", item.slotIndex(), item.itemStack()));

            return null;
        }

        int totalAmount;
        double price;
        int correctedFill;
        int claimableAmount;
        FillBreakdown contributors;
        @Nullable ExpiryObservation parsedExpiry;
        @Nullable NumberScale filledScale;
        boolean claimConfirmsFullFill;

        try {
            parsedExpiry = expiryAmountStr != null && expiryUnitStr != null
                    ? resolveExpiry(expiryAmountStr, expiryUnitStr, origin.observedAt())
                    : null;
            contributors = parseContributors(plainLore);
            totalAmount = LoreParser.parseInt(totalStr);
            price = LoreParser.parseDouble(priceStr);

            int filledAmount = resolveScreenFill(filledStr, fullyFilled, totalAmount);
            filledScale = filledStr != null && !fullyFilled
                    ? NumberScale.fromSuffix(filledStr)
                    : null;
            int rawClaimable = resolveRawClaimableUnits(side, key, claimStr, price);
            NumberScale claimScale = claimStr != null
                    ? NumberScale.fromSuffix(claimStr.replace(",", ""))
                    : null;
            int clampedClaimable = Math.min(rawClaimable, totalAmount);

            // Only let claimable raise filledAmount when filled is absent/abbreviated or items claimable is exact.
            boolean claimIsExactOnItems = side == TransactionType.Side.BUY && claimScale == null;
            claimConfirmsFullFill = claimIsExactOnItems && clampedClaimable == totalAmount;
            correctedFill = (filledScale != null || filledStr == null || claimIsExactOnItems)
                    ? Math.clamp(filledAmount, clampedClaimable, totalAmount)
                    : filledAmount;

            var exactFill = contributors.exactFillTotal();
            if (exactFill.isPresent()) {
                int vendorDerivedFill = claimIsExactOnItems
                        ? Math.clamp(exactFill.getAsInt(), clampedClaimable, totalAmount)
                        : Math.clamp(exactFill.getAsInt(), 0, totalAmount);

                if (vendorDerivedFill != correctedFill) {
                    LOG.debug("Slot#{} — vendor breakdown corrected fill {} → {} ({} contributors, exact)",
                            item.slotIndex(), correctedFill, vendorDerivedFill, contributors.contributions().size());
                }

                correctedFill = vendorDerivedFill;
            }

            if (!fullyFilled && filledScale != null && exactFill.isEmpty()
                    && !claimConfirmsFullFill
                    && totalAmount > 0) {
                // Abbreviated partial fills (e.g. "71.7k" at 99.9%) round up to totalAmount without "100%!";
                // keep them strictly partial unless an exact breakdown or exact item claim confirms 100%.
                correctedFill = Math.min(correctedFill, totalAmount - 1);
            }

            claimableAmount = Math.clamp(rawClaimable, 0, correctedFill);
        } catch (Exception exception) {
            PlayerChat.error(
                    LOG,
                    ERRORS.of("arithmetic"),
                    "Failed to parse numeric values for order in slot #" + item.slotIndex(),
                    exception,
                    ErrorReport.create()
                            .field("product", productName)
                            .field("side", side)
                            .field("total", totalStr)
                            .field("price", priceStr)
                            .field("filled", filledStr)
                            .field("claim", claimStr)
                            .field("expiryAmount", expiryAmountStr)
                            .field("expiryUnit", expiryUnitStr)
                            .item("Order Slot", item.slotIndex(), item.itemStack()));

            return null;
        }

        if (fullyFilled && claimableAmount == 0) {
            // Hypixel removes a 100% filled order from ORDERS_PAGE as soon as the final unit/coin is claimed.
            if (LOG.isDebugEnabled()) {
                LOG.debug("Slot#{} {} — discarding inconsistent 100%! order with 0 claimable (claimStr='{}' lore={})",
                        item.slotIndex(), productName, claimStr, plainLore);
            }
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

        boolean fillExact = filledScale == null
                || contributors.exactFillTotal().isPresent()
                || claimConfirmsFullFill;

        UnitCount fill = fillExact
                ? UnitCount.exact(correctedFill)
                : UnitCount.fromItemWire(correctedFill, filledStr.replace(",", ""));

        UnitCount claimable = resolveOrderClaimable(side, key, claimStr, claimableAmount, price);

        return new ParsedPageOrder(
                info.get(),
                item,
                fill,
                claimable,
                attribution,
                observedStatus,
                Optional.ofNullable(finalExpiry),
                contributors
        );
    }

    private static @NotNull UnitCount resolveOrderClaimable(
            @NotNull TransactionType.Side side,
            @NotNull ProfileKey key,
            @Nullable String claimStr,
            int claimableAmount,
            double pricePerItem) {
        if (claimableAmount == 0 || claimStr == null) {
            return UnitCount.exact(claimableAmount);
        }

        String cleanToken = claimStr.replace(",", "");
        NumberScale scale = NumberScale.fromSuffix(cleanToken);
        if (side == TransactionType.Side.BUY) {
            return scale == null
                    ? UnitCount.exact(claimableAmount)
                    : UnitCount.fromItemWire(claimableAmount, cleanToken);
        }

        double pricePostTax = TaxContext.effectiveTax(key).applyTo(pricePerItem);
        if (pricePostTax <= 0.0 || (scale == null && pricePostTax > 0.1)) {
            return UnitCount.exact(claimableAmount);
        }

        return UnitCount.fromCoinWire(claimableAmount, pricePostTax, scale);
    }

    private static @NotNull FillBreakdown parseContributors(@NotNull List<String> plainLore) {
        var contributions = new ArrayList<FillBreakdown.Contribution>();
        boolean truncated = false;
        boolean inBlock = false;

        for (String plain : plainLore) {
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
            boolean unrecognizedBullet = !isEntry
                    && !FILL_CONTRIBUTIONS_TRUNCATED_PATTERN.matcher(plain).find()
                    && plain.startsWith("- ");
            if (unrecognizedBullet) {
                LOG.debug("parseContributors: unrecognized bullet line '{}'", plain);
            }
            truncated = isEntry
                    || FILL_CONTRIBUTIONS_TRUNCATED_PATTERN.matcher(plain).find()
                    || unrecognizedBullet;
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

        return Math.clamp(BazaarNumberFormat.parseInt(filledStr), 0, totalAmount);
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
    private static int resolveRawClaimableUnits(@NotNull TransactionType.Side side, @NotNull ProfileKey key, @Nullable String claimStr, double pricePerItem) {
        if (claimStr == null) return 0;

        double parsed = BazaarNumberFormat.parseDouble(claimStr);
        if (side == TransactionType.Side.BUY) {
            return (int) Math.clamp(Math.round(parsed), 0L, Integer.MAX_VALUE);
        }

        TaxRate taxRate = TaxContext.effectiveTax(key);
        double pricePostTax = taxRate.applyTo(pricePerItem);

        return pricePostTax <= 0.0 ? 0 : (int) Math.clamp(Math.round(parsed / pricePostTax), 0L, Integer.MAX_VALUE);
    }

    private static @NotNull ExpiryObservation resolveExpiry(@NotNull String amount, @NotNull String unit, long observedAt) {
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
