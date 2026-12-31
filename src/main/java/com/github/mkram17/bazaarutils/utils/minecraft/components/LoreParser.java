package com.github.mkram17.bazaarutils.utils.minecraft.components;

import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.ItemStack;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public final class LoreParser {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(LoreParser.class);

    private LoreParser() {}

    public static @NotNull List<Component> lines(@NotNull ItemStack stack) {
        ItemLore lore = stack.getComponents().get(DataComponents.LORE);
        return lore != null ? lore.lines() : List.of();
    }

    public static @NotNull String joined(@NotNull ItemStack stack) {
        return lines(stack).stream()
                .map(line -> Util.stripFormatCodes(line.getString()))
                .collect(Collectors.joining(" "));
    }

    public static @NotNull Optional<String> matchGroup(@NotNull ItemStack stack, @NotNull Pattern pattern, @NotNull String group) {
        Matcher matcher = pattern.matcher(joined(stack));
        if (!matcher.find()) return Optional.empty();
        return Optional.ofNullable(matcher.group(group));
    }

    /** Parses a double from a lore token after stripping format codes, commas, and surrounding whitespace. */
    public static double parseDouble(@NotNull String raw) {
        return Double.parseDouble(Util.removeFormatting(raw));
    }

    /** Parses an int from a lore token after stripping format codes, commas, and surrounding whitespace. */
    public static int parseInt(@NotNull String raw) {
        return Integer.parseInt(Util.removeFormatting(raw));
    }

    /** Parses a long from a lore token after stripping format codes, commas, and surrounding whitespace. */
    public static long parseLong(@NotNull String raw) {
        return Long.parseLong(Util.removeFormatting(raw));
    }

    public static @NotNull OptionalDouble matchDouble(@NotNull ItemStack stack, @NotNull Pattern pattern, @NotNull String group, @NotNull String errorContext) {
        String raw = matchGroup(stack, pattern, group).orElse(null);
        if (raw == null) return OptionalDouble.empty();

        try {
            return OptionalDouble.of(parseDouble(raw));
        } catch (NumberFormatException e) {
            LOG.warn("Failed to parse double from lore ({}): '{}' | lore=\"{}\"", errorContext, raw, joined(stack), e);

            return OptionalDouble.empty();
        }
    }

    public static @NotNull OptionalInt matchInt(@NotNull ItemStack stack, @NotNull Pattern pattern, @NotNull String group, @NotNull String errorContext) {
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