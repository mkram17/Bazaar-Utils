package com.github.mkram17.bazaarutils.utils;

import com.github.mkram17.bazaarutils.testsupport.utils.LocaleFixture;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;

@Tag("unit")
@DisplayName("Util")
class UtilTest {
    @Test
    @DisplayName("getPrettyString formats locale-invariantly with US grouping and decimal separators")
    void getPrettyStringIsLocaleInvariant() {
        try (LocaleFixture _ = LocaleFixture.using(Locale.GERMANY)) {
            assertEquals("1,234.5", Util.getPrettyString(1234.5));
            assertEquals("-9,876,543.3", Util.getPrettyString(-9_876_543.25));
        }
    }
}
