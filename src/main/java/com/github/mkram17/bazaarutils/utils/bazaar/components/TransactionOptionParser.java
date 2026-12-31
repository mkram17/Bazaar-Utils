package com.github.mkram17.bazaarutils.utils.bazaar.components;

import com.github.mkram17.bazaarutils.utils.minecraft.components.LoreParser;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.regex.Pattern;

/**
 * Parses numeric amount and limit metadata from Bazaar transaction setup option stacks.
 */
public final class TransactionOptionParser {
    private static final Pattern AMOUNT_PATTERN = Pattern.compile("Amount: (?<amount>[0-9,.]+)x");
    private static final Pattern PURCHASE_LIMIT_PATTERN = Pattern.compile("Buy up to (?<amount>[0-9,.]+)x\\.");

    private TransactionOptionParser() {}

    public static @NotNull OptionalDouble findOptionAmount(@NotNull ItemStack option) {
        String name = option.getCustomName() != null ? option.getCustomName().getString() : option.getHoverName().getString();
        return LoreParser.matchDouble(option, AMOUNT_PATTERN, "amount", "option amount on " + name);
    }

    public static @NotNull OptionalInt findBuyOrderAmountLimit(@NotNull ItemStack inputSign) {
        String name = inputSign.getCustomName() != null ? inputSign.getCustomName().getString() : inputSign.getHoverName().getString();
        return LoreParser.matchInt(inputSign, PURCHASE_LIMIT_PATTERN, "amount", "buy order limit on " + name);
    }
}
