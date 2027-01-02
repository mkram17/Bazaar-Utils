package com.github.mkram17.bazaarutils.utils.minecraft.components;

import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;

import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import org.jspecify.annotations.NullMarked;

import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@NullMarked
public final class LoreParser {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(LoreParser.class);

    private LoreParser() {}

    public static List<Component> lines(ItemStack stack) {
        ItemLore lore = stack.getComponents().get(DataComponents.LORE);

        return lore != null ? lore.lines() : List.of();
    }

    public static String joined(ItemStack stack) {
        return lines(stack).stream()
                .map(line -> Util.stripFormatCodes(line.getString()))
                .collect(Collectors.joining(" "));
    }

    public static Optional<String> matchGroup(ItemStack stack, Pattern pattern, String group) {
        Matcher matcher = pattern.matcher(joined(stack));
        if (!matcher.find()) return Optional.empty();

        return Optional.ofNullable(matcher.group(group));
    }

    /** Parses a double from a lore token after stripping format codes, commas, and surrounding whitespace. */
    public static double parseDouble(String raw) {
        return Double.parseDouble(Util.removeFormatting(raw));
    }

    /** Parses an int from a lore token after stripping format codes, commas, and surrounding whitespace. */
    public static int parseInt(String raw) {
        return Integer.parseInt(Util.removeFormatting(raw));
    }

    /** Parses a long from a lore token after stripping format codes, commas, and surrounding whitespace. */
    public static long parseLong(String raw) {
        return Long.parseLong(Util.removeFormatting(raw));
    }

    public static OptionalDouble matchDouble(ItemStack stack, Pattern pattern, String group, String errorContext) {
        String raw = matchGroup(stack, pattern, group).orElse(null);
        if (raw == null) return OptionalDouble.empty();

        try {
            return OptionalDouble.of(parseDouble(raw));
        } catch (NumberFormatException e) {
            LOG.warn("Failed to parse double from lore ({}): '{}' | lore=\"{}\"", errorContext, raw, joined(stack), e);

            return OptionalDouble.empty();
        }
    }

    public static OptionalInt matchInt(ItemStack stack, Pattern pattern, String group, String errorContext) {
        String raw = matchGroup(stack, pattern, group).orElse(null);
        if (raw == null) return OptionalInt.empty();

        try {
            return OptionalInt.of(parseInt(raw));
        } catch (NumberFormatException e) {
            LOG.warn("Failed to parse int from lore ({}): '{}' | lore=\"{}\"", errorContext, raw, joined(stack), e);

            return OptionalInt.empty();
        }
    }
}
