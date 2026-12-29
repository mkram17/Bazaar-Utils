package com.github.mkram17.bazaarutils.utils.bazaar.components;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.bazaar.market.AbbreviationScale;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.components.LoreParser;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses confirmation stacks ("Confirm Buy Order" / "Confirm Sell Offer") into
 * {@link ParsedConfirmation} and flip price sign inputs into {@link ParsedFlipPrice}.
 *
 * <p>Client-side {@link PlacementRejection} markers (e.g. {@code "Invalid price per unit!"},
 * {@code "You don't have enough coins!"}, {@code "Underbidding too much!"},
 * {@code "Overbidding too much!"}, {@code "Too many orders!"}, daily limit) are captured as typed metadata on
 * {@link ParsedConfirmation.Rejected} rather than discarded, preserving parsed transaction
 * fields cleanly without violating {@link PriceInfo.Exact}'s non-negative invariant.
 */
public final class TransactionConfirmationParser {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(TransactionConfirmationParser.class);
    private static final @NotNull ErrorSource.Scope ERRORS =
            ErrorSource.scopeIds("parsers/confirmation", DebugDumpTopic.id("screen/history"));

    /** "Price per unit: 3.8 coins" / "Price per unit: -1.0 coins" — signed pre-tax unit price. */
    private static final Pattern PRICE_PATTERN = Pattern.compile("Price per unit: (?<price>-?[\\d,.]+) coins");

    /** "Order: 71,680x Fig Log" */
    private static final Pattern BUY_AMOUNT_PATTERN = Pattern.compile("Order: (?<volume>[\\d,]+)x (?<product>.+)");

    /** "Selling: 291x Fig Log" */
    private static final Pattern SELL_AMOUNT_PATTERN = Pattern.compile("Selling: (?<volume>[\\d,]+)x (?<product>.+)");

    private TransactionConfirmationParser() {}

    /** Known Hypixel confirmation-button lore hints indicating placement is expected to fail server-side. */
    public enum PlacementRejection implements Describable {
        INVALID_PRICE("invalid price", "Invalid price per unit!"),
        NOT_ENOUGH_COINS("insufficient coins", "You don't have enough coins!"),
        UNDERBIDDING_TOO_MUCH("underbidding too much", "Underbidding too much!"),
        OVERBIDDING_TOO_MUCH("overbidding too much", "Overbidding too much!"),
        DAILY_LIMIT_REACHED(
                "daily limit reached",
                "You reached the daily limit in items value that you may sell on the bazaar!",
                "You reached the daily limit of coins you may create orders for on the Bazaar!"),
        MAX_ORDERS_REACHED("max orders reached", "Too many orders!");

        private final String label;
        private final List<String> markers;

        PlacementRejection(@NotNull String label, @NotNull String... markers) {
            this.label = label;
            this.markers = List.of(markers);
        }

        public static @Nullable PlacementRejection matchLine(@NotNull String plain) {
            for (PlacementRejection rejection : values()) {
                for (String marker : rejection.markers) {
                    if (plain.contains(marker)) {
                        return rejection;
                    }
                }
            }
            return null;
        }

        public static @NotNull Optional<PlacementRejection> findIn(@NotNull List<Component> lore) {
            for (Component line : lore) {
                PlacementRejection match = matchLine(Util.stripFormatCodes(line.getString()));
                if (match != null) return Optional.of(match);
            }
            return Optional.empty();
        }

        @Override
        public @NotNull String describe() {
            return label;
        }
    }

    /**
     * Unvalidated parsed confirmation draft, able to carry negative/non-positive or
     * unaffordable unit prices that cannot construct {@link PriceInfo.Exact}.
     */
    public record RawOrderDraft(
            @NotNull String name,
            @Nullable String productId,
            @NotNull TransactionType.Side side,
            double rawPrice,
            int volume
    ) implements Describable {

        /** Converts this draft into {@link OrderInfo} when product, volume, and price satisfy {@link PriceInfo}. */
        public @NotNull Optional<OrderInfo> toOrderInfo() {
            if (productId == null || !PriceInfo.isValidHypixelPrice(rawPrice) || volume <= 0) {
                return Optional.empty();
            }
            return Optional.of(OrderInfo.of(name, productId, side, rawPrice, volume, true));
        }

        @Override
        public @NotNull String describe() {
            String productLabel = productId != null ? productId : name;
            String priceLabel = Double.isFinite(rawPrice) ? Describable.formatPrice(rawPrice) : "<invalid>";
            return "%s %s %dx@%s".formatted(productLabel, side, volume, priceLabel);
        }
    }

    /** Result of parsing a confirmation button stack. */
    public sealed interface ParsedConfirmation extends Describable
            permits ParsedConfirmation.Submitted, ParsedConfirmation.Malformed {

        /** Structured confirmation payload suitable for pre-wire staging and wire submission. */
        sealed interface Submitted extends ParsedConfirmation permits Valid, Rejected {
            @Nullable String productId();

            @NotNull String name();

            @NotNull TransactionType.Side side();

            double rawPrice();

            int volume();

            /** Valid {@link OrderInfo} only when no {@link PlacementRejection} was present; otherwise empty. */
            @NotNull Optional<OrderInfo> validInfo();

            /** Constructible {@link OrderInfo} when non-negative and valid (including soft rejections like underbid/overbid). */
            @NotNull Optional<OrderInfo> orderInfo();

            @NotNull Optional<PlacementRejection> placementRejection();

            default boolean expectsRejection() {
                return this instanceof Rejected;
            }

            default boolean sameSubject(@NotNull Submitted other) {
                if (side() != other.side() || volume() != other.volume()) return false;

                boolean sameProduct = productId() != null && other.productId() != null
                        ? Objects.equals(productId(), other.productId())
                        : name().equals(other.name());
                if (!sameProduct) return false;

                if (Double.isNaN(rawPrice()) && Double.isNaN(other.rawPrice())) return true;
                return Double.compare(rawPrice(), other.rawPrice()) == 0;
            }
        }

        record Valid(@NotNull OrderInfo info) implements Submitted {
            @Override
            public @NotNull String productId() {
                return info.productId();
            }

            @Override
            public @NotNull String name() {
                return info.name();
            }

            @Override
            public @NotNull TransactionType.Side side() {
                return info.side();
            }

            @Override
            public double rawPrice() {
                return info.getPricePerItem();
            }

            @Override
            public int volume() {
                return info.volume();
            }

            @Override
            public @NotNull Optional<OrderInfo> validInfo() {
                return Optional.of(info);
            }

            @Override
            public @NotNull Optional<OrderInfo> orderInfo() {
                return Optional.of(info);
            }

            @Override
            public @NotNull Optional<PlacementRejection> placementRejection() {
                return Optional.empty();
            }

            @Override
            public @NotNull String describe() {
                return info.describe();
            }
        }

        record Rejected(@NotNull RawOrderDraft draft, @NotNull PlacementRejection rejection) implements Submitted {
            @Override
            public @Nullable String productId() {
                return draft.productId();
            }

            @Override
            public @NotNull String name() {
                return draft.name();
            }

            @Override
            public @NotNull TransactionType.Side side() {
                return draft.side();
            }

            @Override
            public double rawPrice() {
                return draft.rawPrice();
            }

            @Override
            public int volume() {
                return draft.volume();
            }

            @Override
            public @NotNull Optional<OrderInfo> validInfo() {
                return Optional.empty();
            }

            @Override
            public @NotNull Optional<OrderInfo> orderInfo() {
                return draft.toOrderInfo();
            }

            @Override
            public @NotNull Optional<PlacementRejection> placementRejection() {
                return Optional.of(rejection);
            }

            @Override
            public @NotNull String describe() {
                return "%s (%s)".formatted(draft.describe(), rejection.describe());
            }
        }

        record Malformed() implements ParsedConfirmation {
            public static final Malformed INSTANCE = new Malformed();

            @Override
            public @NotNull String describe() {
                return "<malformed>";
            }
        }
    }

    /** Result of parsing the player-entered flip unit price sign line. */
    public sealed interface ParsedFlipPrice extends Describable
            permits ParsedFlipPrice.Submitted, ParsedFlipPrice.Empty {

        /** Non-empty flip price input closed/submitted by the player. */
        sealed interface Submitted extends ParsedFlipPrice permits Valid, Malformed {
            boolean expectsRejection();

            @NotNull OptionalDouble validPrice();
        }

        record Valid(double price) implements Submitted {
            @Override
            public boolean expectsRejection() {
                return false;
            }

            @Override
            public @NotNull OptionalDouble validPrice() {
                return OptionalDouble.of(price);
            }

            @Override
            public @NotNull String describe() {
                return Describable.formatPrice(price);
            }
        }

        record Malformed(@NotNull String rawInput) implements Submitted {
            @Override
            public boolean expectsRejection() {
                return true;
            }

            @Override
            public @NotNull OptionalDouble validPrice() {
                return OptionalDouble.empty();
            }

            @Override
            public @NotNull String describe() {
                return "malformed('%s')".formatted(rawInput);
            }
        }

        record Empty() implements ParsedFlipPrice {
            public static final Empty INSTANCE = new Empty();

            @Override
            public @NotNull String describe() {
                return "<empty>";
            }
        }
    }

    /** {@code true} when a confirmation slot carries one of Hypixel's known placement rejection hints. */
    public static boolean isInvalidConfirmationLore(@Nullable ItemInfo confirmItem) {
        return confirmItem != null && !confirmItem.isEmpty()
                && PlacementRejection.findIn(LoreParser.lines(confirmItem.itemStack())).isPresent();
    }

    public static @NotNull ParsedConfirmation parse(@NotNull TransactionType.Side side, @Nullable ItemInfo confirmItem) {
        return switch (side) {
            case BUY -> parseBuyOrder(confirmItem);
            case SELL -> parseSellOffer(confirmItem);
        };
    }

    public static @NotNull ParsedConfirmation parseBuyOrder(@Nullable ItemInfo confirmItem) {
        return parseInternal(confirmItem, TransactionType.Side.BUY, BUY_AMOUNT_PATTERN);
    }

    public static @NotNull ParsedConfirmation parseSellOffer(@Nullable ItemInfo confirmItem) {
        return parseInternal(confirmItem, TransactionType.Side.SELL, SELL_AMOUNT_PATTERN);
    }

    /**
     * Parses the player-entered unit sell price from the flip price sign's input line
     * ({@code lines[0]} only — lines 1–3 carry Hypixel's prompt/previous-price text and
     * must never be folded into the input). Supports commas and {@code k}/{@code m}/{@code b}
     * shorthands.
     */
    public static @NotNull ParsedFlipPrice parseFlipPrice(@NotNull String[] lines) {
        if (lines.length == 0 || lines[0] == null) return ParsedFlipPrice.Empty.INSTANCE;

        String input = Util.stripFormatCodes(lines[0]).trim();
        if (input.isEmpty()) return ParsedFlipPrice.Empty.INSTANCE;

        try {
            double raw = AbbreviationScale.parseDouble(input);
            if (!Double.isFinite(raw) || raw < PriceInfo.MINIMUM_PRICE) {
                return new ParsedFlipPrice.Malformed(input);
            }

            double truncated = PriceInfo.truncateNum(raw);
            return PriceInfo.isValidHypixelPrice(truncated)
                    ? new ParsedFlipPrice.Valid(truncated)
                    : new ParsedFlipPrice.Malformed(input);
        } catch (NumberFormatException ignored) {
            LOG.trace("Captured non-numeric flip sign input '{}'", input);

            return new ParsedFlipPrice.Malformed(input);
        }
    }

    private static @Nullable ParsedConfirmation parseInternal(@Nullable ItemInfo confirmItem, @NotNull TransactionType.Side side, @NotNull Pattern amountPattern) {
        if (confirmItem == null || confirmItem.isEmpty()) return ParsedConfirmation.Malformed.INSTANCE;

        List<Component> lore = LoreParser.lines(confirmItem.itemStack());
        @Nullable PlacementRejection placementRejection = null;

        String product = null;
        String priceStr = null;
        String volumeStr = null;

        for (Component line : lore) {
            String plain = Util.stripFormatCodes(line.getString());
            Matcher matcher;

            if (placementRejection == null) {
                placementRejection = PlacementRejection.matchLine(plain);
            }

            if (priceStr == null && (matcher = PRICE_PATTERN.matcher(plain)).find()) {
                priceStr = matcher.group("price");
            } else if (volumeStr == null && (matcher = amountPattern.matcher(plain)).find()) {
                volumeStr = matcher.group("volume");
                product = matcher.group("product").trim();
            }

            if (priceStr != null && volumeStr != null && placementRejection != null) break;
        }

        if (priceStr == null || volumeStr == null || product == null) {
            if (placementRejection != null) {
                LOG.debug("Confirmation {} lore truncated under placement rejection '{}': product={} price={} volume={}",
                        side, placementRejection.describe(), product, priceStr, volumeStr);

                return ParsedConfirmation.Malformed.INSTANCE;
            }

            PlayerChat.error(
                    LOG,
                    ERRORS.of("miss"),
                    "Failed to parse " + side + " confirmation lore",
                    ErrorReport.create()
                            .field("side", side)
                            .field("price", priceStr)
                            .field("volume", volumeStr)
                            .field("product", product)
                            .item("Confirm Item", confirmItem.slotIndex(), confirmItem.itemStack()));

            return ParsedConfirmation.Malformed.INSTANCE;
        }

        try {
            double price = LoreParser.parseDouble(priceStr);
            int volume = LoreParser.parseInt(volumeStr);

            if (placementRejection != null) {
                var resolved = ProductInfo.fromDisplayName(product).orElse(null);
                String name = resolved != null ? resolved.getName() : product;
                @Nullable String productId = resolved != null ? resolved.getProductId() : null;

                return new ParsedConfirmation.Rejected(
                        new RawOrderDraft(name, productId, side, price, volume),
                        placementRejection);
            }

            if (!PriceInfo.isValidHypixelPrice(price) || volume <= 0) {
                LOG.debug("Ignoring non-positive {} confirmation without placement hint (price={} volume={} product='{}')",
                        side, price, volume, product);

                return ParsedConfirmation.Malformed.INSTANCE;
            }

            return OrderInfo.of(product, side, price, volume, true)
                    .<ParsedConfirmation>map(ParsedConfirmation.Valid::new)
                    .orElse(ParsedConfirmation.Malformed.INSTANCE);
        } catch (Exception exception) {
            if (placementRejection != null) {
                LOG.debug("Confirmation {} numeric parse aborted under placement rejection '{}' (price='{}' volume='{}')",
                        side, placementRejection.describe(), priceStr, volumeStr, exception);

                return ParsedConfirmation.Malformed.INSTANCE;
            }

            PlayerChat.error(
                    LOG,
                    ERRORS.of("arithmetic"),
                    "Failed to parse numeric values in " + side + " confirmation lore",
                    exception,
                    ErrorReport.create()
                            .field("side", side)
                            .field("product", product)
                            .field("price", priceStr)
                            .field("volume", volumeStr)
                            .item("Confirm Item", confirmItem.slotIndex(), confirmItem.itemStack()));

            return ParsedConfirmation.Malformed.INSTANCE;
        }
    }
}
