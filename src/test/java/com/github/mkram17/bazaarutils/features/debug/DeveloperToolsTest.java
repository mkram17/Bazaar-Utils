package com.github.mkram17.bazaarutils.features.debug;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxContext;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.logging.DefaultBazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("DeveloperTools")
class DeveloperToolsTest {
    @BeforeAll
    static void bootstrapAndLoadEntries() {
        MinecraftTestSupport.bootstrap();
        // Force static initialization of representative @DeveloperTool fields.
        assertNotNull(PlayerChat.DISABLE_ERRORS_NOTIFICATIONS);
        assertNotNull(TaxContext.QUAD_TAXES_OVERRIDE);
        assertNotNull(DefaultBazaarUtilsLogger.PROMOTED_LEVELS);
    }

    @AfterEach
    void restoreDefaults() {
        if (PlayerChat.DISABLE_ERRORS_NOTIFICATIONS.get()) {
            PlayerChat.DISABLE_ERRORS_NOTIFICATIONS.toggle();
        }
        TaxContext.QUAD_TAXES_OVERRIDE.reset();
        DefaultBazaarUtilsLogger.PROMOTED_LEVELS.reset();
    }

    @Nested
    @DisplayName("Overrides stream")
    class OverridesStream {
        @Test
        @DisplayName("streams sorted Override snapshots and filters active entries cleanly")
        void streamsSortedActiveOverridesAndClearsWhenRestored() {
            assertTrue(DeveloperTools.overrides().filter(DeveloperTools.EntryState::isActive).findAny().isEmpty());

            PlayerChat.DISABLE_ERRORS_NOTIFICATIONS.toggle();
            TaxContext.QUAD_TAXES_OVERRIDE.set(true);
            DefaultBazaarUtilsLogger.PROMOTED_LEVELS.set(List.of(BazaarUtilsLogger.PromotedLogLevel.DEBUG));

            List<String> active = DeveloperTools.overrides()
                    .filter(DeveloperTools.EntryState::isActive)
                    .map(DeveloperTools.EntryState::describe)
                    .toList();
            assertEquals(List.of(
                    "observability/notifications_disable_errors=true",
                    "observability/promote_logging_level=[DEBUG]",
                    "tax/quad_taxes=true"
            ), active);

            DeveloperTools.EntryState inspected = DeveloperTools.EntryState.inspect(PlayerChat.DISABLE_ERRORS_NOTIFICATIONS)
                    .orElseThrow();
            assertTrue(inspected.isActive());
            assertTrue(inspected.tooltip().startsWith("[ON] "), inspected::tooltip);

            restoreDefaults();
            assertTrue(DeveloperTools.overrides().filter(DeveloperTools.EntryState::isActive).findAny().isEmpty());
        }

        @Test
        @DisplayName("nullableSelect formats null enum values safely without throwing")
        void nullableSelectFormatsNullEnumSafely() {
            var select = DeveloperTools.nullableSelect(
                    "test/nullable_enum",
                    "Test nullable enum selector",
                    BazaarUtilsLogger.PromotedLogLevel.class);

            try {
                assertNull(select.get());
                DeveloperTools.EntryState unset = DeveloperTools.EntryState.inspect(select).orElseThrow();
                assertEquals("test/nullable_enum=null", unset.describe());
                assertTrue(unset.tooltip().startsWith("[current: null] "), unset::tooltip);

                select.set(BazaarUtilsLogger.PromotedLogLevel.DEBUG);
                DeveloperTools.EntryState active = DeveloperTools.EntryState.inspect(select).orElseThrow();
                assertEquals("test/nullable_enum=DEBUG", active.describe());
                assertTrue(active.isActive());
            } finally {
                select.reset();
            }
        }
    }
}
