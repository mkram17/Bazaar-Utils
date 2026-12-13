package com.github.mkram17.bazaarutils.utils.minecraft.sound;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Objects;

/**
 * Pre-indexed descriptor for an available client sound, pairing its canonical {@link Identifier}
 * with its stripped display label, category metadata, optional vanilla/pack subtitle, and precomputed search text.
 */
public record SoundEntry(
        Identifier id,
        String canonicalId,
        String displayLabel,
        String categoryKey,
        String categoryLabel,
        String shortLabel,
        @Nullable Component subtitle,
        String searchText
) {
    public SoundEntry {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(canonicalId, "canonicalId");
        Objects.requireNonNull(displayLabel, "displayLabel");
        Objects.requireNonNull(categoryKey, "categoryKey");
        Objects.requireNonNull(categoryLabel, "categoryLabel");
        Objects.requireNonNull(shortLabel, "shortLabel");
        Objects.requireNonNull(searchText, "searchText");
    }

    public static SoundEntry of(Identifier id, @Nullable Component subtitle) {
        String canonicalId = id.toString();
        boolean isVanilla = Identifier.DEFAULT_NAMESPACE.equals(id.getNamespace());
        String path = id.getPath();
        String displayLabel = isVanilla ? path : canonicalId;

        String categoryKey;
        String shortLabel;
        if (isVanilla) {
            int dot = path.indexOf('.');
            if (dot > 0 && dot < path.length() - 1) {
                categoryKey = path.substring(0, dot);
                shortLabel = path.substring(dot + 1);
            } else {
                categoryKey = "other";
                shortLabel = path;
            }
        } else {
            categoryKey = id.getNamespace();
            shortLabel = path;
        }

        String categoryLabel = formatCategoryLabel(categoryKey);

        String subtitleText = subtitle != null
                ? ChatFormatting.stripFormatting(subtitle.getString())
                : null;

        String searchText = subtitleText != null && !subtitleText.isBlank()
                ? (canonicalId + " " + subtitleText).toLowerCase(Locale.ROOT)
                : canonicalId.toLowerCase(Locale.ROOT);

        return new SoundEntry(
                id,
                canonicalId,
                displayLabel,
                categoryKey,
                categoryLabel,
                shortLabel,
                subtitle,
                searchText
        );
    }

    public boolean matchesQuery(String normalizedQuery) {
        return normalizedQuery.isEmpty() || searchText.contains(normalizedQuery);
    }

    private static String formatCategoryLabel(String rawKey) {
        if ("ui".equalsIgnoreCase(rawKey)) return "UI";

        String[] parts = rawKey.split("[_-]+");
        StringBuilder builder = new StringBuilder(rawKey.length());
        for (String part : parts) {
            if (part.isEmpty()) continue;
            if (!builder.isEmpty()) builder.append(' ');
            if ("ui".equalsIgnoreCase(part)) {
                builder.append("UI");
            } else {
                builder.append(Character.toUpperCase(part.charAt(0)));
                if (part.length() > 1) {
                    builder.append(part.substring(1).toLowerCase(Locale.ROOT));
                }
            }
        }
        return builder.isEmpty() ? rawKey : builder.toString();
    }
}
