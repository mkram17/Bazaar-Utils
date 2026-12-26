package com.github.mkram17.bazaarutils.testsupport.assertions;

import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Cached classpath loader and assertions for {@code assets/bazaarutils/lang/en_us.json5}. */
public final class LangAssertions {
    private static final String EN_US_PATH = "assets/bazaarutils/lang/en_us.json5";

    private static volatile String cachedEnUs;

    private LangAssertions() {}

    // ── Public API ────────────────────────────────────────────────────────

    public static @NotNull String enUsLang() {
        String existing = cachedEnUs;
        if (existing != null) {
            return existing;
        }
        synchronized (LangAssertions.class) {
            if (cachedEnUs != null) {
                return cachedEnUs;
            }
            try (InputStream stream = LangAssertions.class.getClassLoader().getResourceAsStream(EN_US_PATH)) {
                assertNotNull(stream, EN_US_PATH + " must be on the test classpath");
                String content = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
                cachedEnUs = content;
                return content;
            } catch (IOException exception) {
                throw new UncheckedIOException("Failed to read " + EN_US_PATH, exception);
            }
        }
    }

    public static void assertContainsBlock(@NotNull String blockName) {
        String needle = "\"" + blockName + ".{}\"";
        assertTrue(enUsLang().contains(needle), () -> "Missing lang block in " + EN_US_PATH + ": " + needle);
    }

    public static void assertContainsKey(@NotNull String key) {
        String needle = "\"" + key + "\"";
        assertTrue(enUsLang().contains(needle), () -> "Missing lang key in " + EN_US_PATH + ": " + needle);
    }

    public static void assertContainsAll(@NotNull String... snippets) {
        String lang = enUsLang();
        for (String snippet : snippets) {
            assertTrue(lang.contains(snippet), () -> "Missing lang entry in " + EN_US_PATH + ": " + snippet);
        }
    }

    public static <E extends Enum<E>> void assertContainsEnumBlocks(
            @NotNull Class<E> enumType,
            @NotNull Function<E, String> blockNameExtractor
    ) {
        String lang = enUsLang();
        for (E constant : enumType.getEnumConstants()) {
            String blockName = blockNameExtractor.apply(constant);
            String needle = "\"" + blockName + ".{}\"";
            assertTrue(
                    lang.contains(needle),
                    () -> "Missing lang block for " + enumType.getSimpleName() + "." + constant.name() + ": " + needle);
        }
    }
}
