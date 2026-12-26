package com.github.mkram17.bazaarutils.commands.registry;

import com.github.mkram17.bazaarutils.commands.BazaarUtilsCommand;
import com.github.mkram17.bazaarutils.commands.RegistryCommands;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataQuery;
import com.github.mkram17.bazaarutils.data.bazaar.book.LevelReconciliation;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversions;
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Command;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.minecraft.commands.IterableSuggestionProvider;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@Command(parent = RegistryCommands.class)
public final class QueryRegistryCommand implements BazaarUtilsCommand {
    @Getter
    public final String commandName = "query";

    @Getter
    public final Component description = Component.literal("Prints a product's order book, base/overlay lineage included.").withStyle(ChatFormatting.GRAY);

    private static final int DEFAULT_LEVELS = 3;
    private static final int MAX_LEVELS = 100;

    private record LevelRange(int from, int to) {}

    @Override
    public LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(LiteralArgumentBuilder<FabricClientCommandSource> base) {
        return base.then(
                ClientCommands.argument("productId", StringArgumentType.string())
                        .suggests(IterableSuggestionProvider.of(
                                () -> BazaarConversions.getProductIdToNameCache().entrySet(),
                                Map.Entry::getKey,
                                Map.Entry::getValue,
                                entry -> formatProductTooltip(entry.getKey(), entry.getValue())
                        ).escaped())
                        .executes(context -> printBook(context, PriceType.INSTABUY, 1, DEFAULT_LEVELS))
                        .then(ClientCommands.argument("pricetype", StringArgumentType.word())
                                .suggests(IterableSuggestionProvider.of(
                                        () -> List.of("instabuy", "instasell"),
                                        typeToken -> typeToken,
                                        typeToken -> "instabuy".equals(typeToken)
                                                ? Component.literal("Sell offers (instant-buy side)").withStyle(ChatFormatting.GRAY)
                                                : Component.literal("Buy orders (instant-sell side)").withStyle(ChatFormatting.GRAY)
                                ))
                                .executes(context -> {
                                    PriceType type = parsePriceType(context);
                                    if (type == null) return 0;

                                    return printBook(context, type, 1, DEFAULT_LEVELS);
                                })
                                .then(ClientCommands.argument("range", StringArgumentType.word())
                                        .suggests(IterableSuggestionProvider.of(
                                                () -> List.of("1..5", "1..10", "3..7"),
                                                rangeToken -> rangeToken,
                                                rangeToken -> switch (rangeToken) {
                                                    case "1..5" -> Component.literal("Top 5 price levels").withStyle(ChatFormatting.GRAY);
                                                    case "1..10" -> Component.literal("Top 10 price levels").withStyle(ChatFormatting.GRAY);
                                                    default -> Component.literal("Levels 3 through 7").withStyle(ChatFormatting.GRAY);
                                                }
                                        ))
                                        .executes(context -> {
                                            PriceType type = parsePriceType(context);
                                            if (type == null) return 0;

                                            String rawRange = StringArgumentType.getString(context, "range");
                                            Optional<LevelRange> rangeOpt = parseRange(rawRange);
                                            if (rangeOpt.isEmpty()) {
                                                PlayerChat.warn("Invalid range: '" + rawRange + "' (expected e.g. 1..5, ..10, 3.., or 5)");

                                                return 0;
                                            }

                                            LevelRange range = rangeOpt.get();

                                            return printBook(context, type, range.from(), range.to());
                                        })
                                )
                        )
        );
    }

    private static @NotNull Component formatProductTooltip(@NotNull String productId, @NotNull String displayName) {
        return BazaarDataQuery.product(productId)
                .map(book -> {
                    var buyPrice = book.side(PriceType.INSTABUY).bestPrice();
                    var sellPrice = book.side(PriceType.INSTASELL).bestPrice();
                    if (buyPrice.isEmpty() && sellPrice.isEmpty()) {
                        return Component.literal(displayName).withStyle(ChatFormatting.GRAY);
                    }
                    String buyText = buyPrice.isPresent() ? Describable.formatPrice(buyPrice.getAsDouble()) : "—";
                    String sellText = sellPrice.isPresent() ? Describable.formatPrice(sellPrice.getAsDouble()) : "—";
                    return Component.literal(displayName + " · Buy " + buyText + " / Sell " + sellText)
                            .withStyle(ChatFormatting.GRAY);
                })
                .orElseGet(() -> Component.literal(displayName).withStyle(ChatFormatting.GRAY));
    }

    private static int printBook(@NotNull CommandContext<FabricClientCommandSource> context, @NotNull PriceType type, int from, int to) {
        String productId = StringArgumentType.getString(context, "productId").toUpperCase(Locale.ROOT);

        var bookOpt = BazaarDataQuery.product(productId);
        if (bookOpt.isEmpty()) {
            PlayerChat.warn("No data for: " + productId);

            return 0;
        }

        var reconciled = bookOpt.get().side(type).reconciled();
        List<LevelReconciliation> levels = reconciled.range(from, to);

        MutableComponent output = Component.literal(productId + " " + type + " Book")
                .withStyle(ChatFormatting.GOLD);

        reconciled.summary().ifPresent(summary ->
                output.append(Component.literal("\n")).append(formatSummary(summary)));

        if (levels.isEmpty()) {
            output.append(Component.literal("\n(empty)").withStyle(ChatFormatting.GRAY));
        } else {
            int position = from;

            for (LevelReconciliation level : levels) {
                output.append(Component.literal("\n")).append(formatLevel(position++, level));
            }
        }

        PlayerChat.info(output);

        return 1;
    }

    private static @NotNull Component formatSummary(@NotNull ProductData.Summary summary) {
        return Component.literal("QuickStatus: ").withStyle(ChatFormatting.DARK_GRAY)
                .append(Component.literal(Describable.formatPrice(summary.weightedPrice()) + "w ").withStyle(ChatFormatting.GOLD))
                .append(Component.literal("| vol ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(String.format(Locale.US, "%,d", summary.totalVolume())).withStyle(ChatFormatting.GREEN))
                .append(Component.literal(" in ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(String.format(Locale.US, "%,d", summary.totalOrders())).withStyle(ChatFormatting.WHITE))
                .append(Component.literal(" | 7d ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(String.format(Locale.US, "%,d", summary.movingWeek())).withStyle(ChatFormatting.AQUA));
    }

    private static @NotNull Component formatLevel(int position, @NotNull LevelReconciliation reconciliation) {
        double price = reconciliation.pricePerUnit();
        PriceLevel<?> prevailing = reconciliation.prevailing();
        LevelReconciliation.Layer layer = reconciliation.prevailingLayer(prevailing);

        int orders = prevailing.orderCount();
        String volume = String.format(Locale.US, "%,d", prevailing.totalVolume());
        String quantifier = orders == 1 ? "order" : "orders";

        var line = Component.literal("#" + position + " ").withStyle(ChatFormatting.DARK_GRAY)
                .append(Component.literal(Describable.formatPrice(price) + " coins ").withStyle(ChatFormatting.GOLD))
                .append(Component.literal("each | ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(volume).withStyle(ChatFormatting.GREEN))
                .append(Component.literal("x ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal("in ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(orders + " ").withStyle(ChatFormatting.WHITE))
                .append(Component.literal(quantifier + " ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal("[" + layer + ": " + prevailing.origin().describe() + "]").withStyle(ChatFormatting.DARK_GRAY));

        if (reconciliation.isVacated(prevailing)) {
            return line.append(Component.literal(" — vacated by player").withStyle(ChatFormatting.RED));
        }

        if (reconciliation.layersDisagree()) {
            PriceLevel<?> other = layer == LevelReconciliation.Layer.BASE ? reconciliation.overlay() : reconciliation.base();
            if (other != null) {
                String otherVolume = String.format(Locale.US, "%,d", other.totalVolume());

                return line.append(Component.literal(" (other: " + otherVolume + "x [" + other.origin().describe() + "])").withStyle(ChatFormatting.YELLOW));
            }
        }

        return line;
    }

    /**
     * Parses a range string into a clamped {@link LevelRange} in {@code [1, MAX_LEVELS]}.
     * Accepts: "3..10", "..5", "3..", "5". Returns empty on malformed input.
     */
    private static @NotNull Optional<LevelRange> parseRange(@NotNull String raw) {
        try {
            if (raw.contains("..")) {
                String[] parts = raw.split("\\.\\.", -1);
                if (parts.length != 2) return Optional.empty();

                int from = parts[0].isBlank() ? 1 : Math.clamp(Integer.parseInt(parts[0]), 1, MAX_LEVELS);
                int to = parts[1].isBlank() ? MAX_LEVELS : Math.clamp(Integer.parseInt(parts[1]), 1, MAX_LEVELS);

                return from <= to
                        ? Optional.of(new LevelRange(from, to))
                        : Optional.of(new LevelRange(to, from));
            }

            int level = Math.clamp(Integer.parseInt(raw), 1, MAX_LEVELS);
            return Optional.of(new LevelRange(level, level));
        } catch (NumberFormatException ignored) {
            return Optional.empty();
        }
    }

    private static @Nullable PriceType parsePriceType(@NotNull CommandContext<FabricClientCommandSource> context) {
        String raw = StringArgumentType.getString(context, "pricetype");
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "instabuy" -> PriceType.INSTABUY;
            case "instasell" -> PriceType.INSTASELL;
            default -> {
                PlayerChat.warn("Invalid price type: '" + raw + "' (expected instabuy or instasell)");

                yield null;
            }
        };
    }
}
