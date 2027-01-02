package com.github.mkram17.bazaarutils.testsupport.assertions;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulconfig.api.types.info.TooltipProvider;
import com.teamresourceful.resourcefulconfig.api.types.info.Translatable;
import io.wispforest.owo.text.NestedLangHandler;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Cached classpath loader and flattened-key assertions for {@code assets/bazaarutils/lang/en_us.json5},
 * using {@code owo-lib}'s {@link NestedLangHandler#deNest(Set)} to match runtime loading.
 */
public final class LangAssertions {
    private static final String EN_US_PATH = "assets/bazaarutils/lang/en_us.json5";

    private static volatile String cachedRawEnUs;
    private static volatile Map<String, JsonElement> cachedEntries;

    private LangAssertions() {}

    // ── Loading & Parsing ─────────────────────────────────────────────────

    public static @NotNull String enUsLang() {
        String existing = cachedRawEnUs;
        if (existing != null) {
            return existing;
        }

        synchronized (LangAssertions.class) {
            if (cachedRawEnUs != null) {
                return cachedRawEnUs;
            }

            try (InputStream stream = LangAssertions.class.getClassLoader().getResourceAsStream(EN_US_PATH)) {
                assertNotNull(stream, EN_US_PATH + " must be on the test classpath");
                String content = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
                cachedRawEnUs = content;

                return content;
            } catch (IOException exception) {
                throw new UncheckedIOException("Failed to read " + EN_US_PATH, exception);
            }
        }
    }

    /** Parses and flattens {@code en_us.json5} via {@link NestedLangHandler#deNest(Set)}. */
    public static @NotNull Map<String, JsonElement> enUsEntries() {
        Map<String, JsonElement> existing = cachedEntries;
        if (existing != null) {
            return existing;
        }

        synchronized (LangAssertions.class) {
            if (cachedEntries != null) {
                return cachedEntries;
            }

            String stripped = stripJson5(enUsLang());
            JsonElement parsed = JsonParser.parseString(stripped);
            assertTrue(parsed.isJsonObject(), EN_US_PATH + " root must be a JSON object");

            Set<Map.Entry<String, JsonElement>> deNested = NestedLangHandler.deNest(parsed.getAsJsonObject().entrySet());
            Map<String, JsonElement> entries = new TreeMap<>();
            for (Map.Entry<String, JsonElement> entry : deNested) {
                String key = entry.getKey();
                if (key.contains("{") || key.contains("}")) {
                    fail("Unexpanded placeholder in flattened lang key: \"" + key + "\"");
                }

                JsonElement previous = entries.put(key, entry.getValue());
                if (previous != null) {
                    fail("Duplicate flattened lang key in " + EN_US_PATH + ": \"" + key + "\"");
                }
            }

            Map<String, JsonElement> unmodifiable = Collections.unmodifiableMap(entries);
            cachedEntries = unmodifiable;

            return unmodifiable;
        }
    }

    /** Recursively collects all {@code "translate"} key references inside a rich translation element. */
    public static @NotNull Set<String> extractTranslateRefs(@NotNull JsonElement element) {
        Set<String> refs = new LinkedHashSet<>();
        collectTranslateRefs(element, refs);

        return refs;
    }

    private static void collectTranslateRefs(@NotNull JsonElement element, @NotNull Set<String> refs) {
        if (element.isJsonObject()) {
            JsonObject obj = element.getAsJsonObject();
            JsonElement translate = obj.get("translate");
            if (translate instanceof JsonPrimitive primitive && primitive.isString()) {
                refs.add(primitive.getAsString());
            }

            for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
                collectTranslateRefs(entry.getValue(), refs);
            }
        } else if (element.isJsonArray()) {
            for (JsonElement child : element.getAsJsonArray()) {
                collectTranslateRefs(child, refs);
            }
        }
    }

    /** Strips {@code //}, {@code /* * /} comments and trailing commas outside string literals. */
    static @NotNull String stripJson5(@NotNull String source) {
        StringBuilder withoutComments = new StringBuilder(source.length());
        int length = source.length();
        boolean inString = false;
        char quote = 0;

        for (int i = 0; i < length; ) {
            char c = source.charAt(i);
            if (inString) {
                withoutComments.append(c);
                if (c == '\\' && i + 1 < length) {
                    withoutComments.append(source.charAt(i + 1));
                    i += 2;
                    continue;
                }

                if (c == quote) {
                    inString = false;
                }

                i++;
            } else if (c == '"' || c == '\'') {
                inString = true;
                quote = c;
                withoutComments.append(c);
                i++;
            } else if (c == '/' && i + 1 < length && source.charAt(i + 1) == '/') {
                i += 2;
                while (i < length && source.charAt(i) != '\n') {
                    i++;
                }
            } else if (c == '/' && i + 1 < length && source.charAt(i + 1) == '*') {
                i += 2;
                while (i + 1 < length && !(source.charAt(i) == '*' && source.charAt(i + 1) == '/')) {
                    i++;
                }

                if (i + 1 >= length) {
                    throw new IllegalArgumentException("Unterminated block comment in " + EN_US_PATH);
                }

                i += 2;
            } else {
                withoutComments.append(c);
                i++;
            }
        }

        StringBuilder cleaned = new StringBuilder(withoutComments.length());
        inString = false;
        quote = 0;
        int n = withoutComments.length();
        for (int i = 0; i < n; i++) {
            char c = withoutComments.charAt(i);
            if (inString) {
                cleaned.append(c);
                if (c == '\\' && i + 1 < n) {
                    cleaned.append(withoutComments.charAt(i + 1));
                    i++;
                    continue;
                }

                if (c == quote) {
                    inString = false;
                }
            } else if (c == '"' || c == '\'') {
                inString = true;
                quote = c;
                cleaned.append(c);
            } else if (c == ',') {
                int j = i + 1;
                while (j < n && Character.isWhitespace(withoutComments.charAt(j))) {
                    j++;
                }

                if (j < n && (withoutComments.charAt(j) == '}' || withoutComments.charAt(j) == ']')) {
                    continue;
                }

                cleaned.append(c);
            } else {
                cleaned.append(c);
            }
        }

        return cleaned.toString();
    }

    // ── Assertions ────────────────────────────────────────────────────────

    public static void assertHasKey(@NotNull String key) {
        JsonElement value = enUsEntries().get(key);
        assertNotNull(value, () -> "Missing lang key in " + EN_US_PATH + ": \"" + key + "\"");
        if (value.isJsonPrimitive()) {
            assertTrue(
                    value.getAsJsonPrimitive().isString(),
                    () -> "Lang key \"" + key + "\" must be a string or rich component, got: " + value);
            assertFalse(
                    value.getAsString().isBlank(),
                    () -> "Lang key \"" + key + "\" must not be blank");
        } else if (value.isJsonArray()) {
            JsonArray array = value.getAsJsonArray();
            assertFalse(array.isEmpty(), () -> "Rich translation array for \"" + key + "\" must not be empty");
        } else if (value.isJsonObject()) {
            assertFalse(
                    value.getAsJsonObject().isEmpty(),
                    () -> "Rich translation object for \"" + key + "\" must not be empty");
        } else {
            fail("Unsupported JSON value for lang key \"" + key + "\": " + value);
        }
    }

    public static void assertHasPlainKey(@NotNull String key) {
        JsonElement value = enUsEntries().get(key);
        assertNotNull(value, () -> "Missing plain lang key in " + EN_US_PATH + ": \"" + key + "\"");
        assertTrue(
                value.isJsonPrimitive() && value.getAsJsonPrimitive().isString(),
                () -> "Lang key \"" + key + "\" must be a plain string (not a rich component), got: " + value);
        assertFalse(
                value.getAsString().isBlank(),
                () -> "Plain lang key \"" + key + "\" must not be blank");
    }

    public static void assertHasAllKeys(@NotNull String... keys) {
        for (String key : keys) {
            assertHasKey(key);
        }
    }

    public static void assertResolves(@NotNull Translatable translatable) {
        assertHasPlainKey(translatable.getTranslationKey());
    }

    public static <E extends Enum<E> & Translatable> void assertResolvesEnum(@NotNull Class<E> enumType) {
        for (E constant : enumType.getEnumConstants()) {
            assertResolves(constant);
            if (constant instanceof TooltipProvider provider) {
                Component tooltip = provider.getTooltip();
                if (tooltip != null && tooltip.getContents() instanceof TranslatableContents translatableContents) {
                    assertHasKey(translatableContents.getKey());
                }
            }
        }
    }

    public static void assertAllInternalTranslateRefsResolve() {
        Map<String, JsonElement> entries = enUsEntries();
        for (Map.Entry<String, JsonElement> entry : entries.entrySet()) {
            for (String ref : extractTranslateRefs(entry.getValue())) {
                if (ref.startsWith("bazaarutils.")) {
                    assertTrue(
                            entries.containsKey(ref),
                            () -> "Broken internal translate ref in \"" + entry.getKey() + "\": \"" + ref + "\"");
                }
            }
        }
    }
}
