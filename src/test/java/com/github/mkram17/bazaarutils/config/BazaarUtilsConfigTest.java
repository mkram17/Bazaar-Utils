package com.github.mkram17.bazaarutils.config;

import com.github.mkram17.bazaarutils.config.patcher.ConfigPatches;
import com.github.mkram17.bazaarutils.config.util.api.conditions.AdvancedConfigurationMode;
import com.github.mkram17.bazaarutils.testsupport.config.BazaarUtilsConfigFixture;

import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulconfig.api.loader.Configurator;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Tag("unit")
@DisplayName("BazaarUtilsConfig")
class BazaarUtilsConfigTest {
    private static final long DAY_MS = 86_400_000L;

    @RegisterExtension
    final BazaarUtilsConfigFixture config = BazaarUtilsConfigFixture.extension();

    @ParameterizedTest(name = "autoUpdates={0}, advanced={1} -> showUpdateChannel={2}")
    @CsvSource(delimiter = '|', value = {
            "false | false | false",
            "true  | false | false",
            "false | true  | false",
            "true  | true  | true"
    })
    @DisplayName("UPDATE_CHANNEL visibility requires both automatic updates and advanced mode")
    void gatesUpdateChannelOnAutoUpdatesAndAdvancedMode(
            boolean autoUpdates,
            boolean advanced,
            boolean expectedVisible
    ) {
        config.setAutomaticUpdates(autoUpdates)
                .setAdvancedMode(advanced);

        boolean visible = new BazaarUtilsConfig.WhenAutomaticUpdatesEnabled()
                .and(new AdvancedConfigurationMode())
                .shouldShow(Optional.empty());

        assertEquals(expectedVisible, visible);
    }

    @ParameterizedTest(name = "days={0} -> expectedDays={1}")
    @CsvSource(delimiter = '|', value = {
            "0   | 2",
            "1   | 2",
            "2   | 2",
            "14  | 14",
            "365 | 365",
            "999 | 365"
    })
    @DisplayName("activityRetentionMs clamps configured days to [2, 365]")
    void clampsActivityRetentionMs(int configuredDays, long expectedDays) {
        config.setActivityRetentionDays(configuredDays);

        assertEquals(expectedDays * DAY_MS, BazaarUtilsConfig.activityRetentionMs());
    }

    @Test
    @DisplayName("register rejects out-of-sync patch count without calling Configurator")
    void registerRejectsMismatchedPatchCount() {
        Configurator configurator = Mockito.mock(Configurator.class);
        try (MockedStatic<ConfigPatches> patchesMock = Mockito.mockStatic(ConfigPatches.class)) {
            Map<Integer, UnaryOperator<JsonObject>> mismatched = Map.of(1, UnaryOperator.identity());
            patchesMock.when(ConfigPatches::load).thenReturn(mismatched);

            assertThrows(IllegalStateException.class, () -> BazaarUtilsConfig.register(configurator));
            Mockito.verifyNoInteractions(configurator);
        }
    }

    @Test
    @DisplayName("register delegates to Configurator and returns the registered ResourcefulConfig when valid")
    void registerDelegatesToConfiguratorWhenValid() {
        Configurator configurator = Mockito.mock(Configurator.class);
        ResourcefulConfig expected = Mockito.mock(ResourcefulConfig.class);
        Mockito.when(configurator.getConfig(BazaarUtilsConfig.class)).thenReturn(expected);

        try (MockedStatic<ConfigPatches> patchesMock = Mockito.mockStatic(ConfigPatches.class)) {
            patchesMock.when(ConfigPatches::load).thenReturn(Map.of());

            ResourcefulConfig actual = BazaarUtilsConfig.register(configurator);
            assertSame(expected, actual);
            Mockito.verify(configurator).register(Mockito.eq(BazaarUtilsConfig.class), Mockito.any());
            Mockito.verify(configurator).getConfig(BazaarUtilsConfig.class);
        }
    }
}
