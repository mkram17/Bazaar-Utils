package com.github.mkram17.bazaarutils.config;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.config.BazaarUtilsConfigFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.TickSchedulerFixture;

import com.teamresourceful.resourcefulconfig.api.types.elements.ResourcefulConfigEntryElement;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigEntry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.Mockito;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("BazaarUtilsConfig lifecycle")
class BazaarUtilsConfigLifecycleTest {
    @Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @Order(2)
    @RegisterExtension
    final BazaarUtilsConfigFixture config = BazaarUtilsConfigFixture.extension();

    @Order(3)
    @RegisterExtension
    final TickSchedulerFixture ticks = TickSchedulerFixture.extension();

    @BeforeEach
    void clearInvocations() {
        config.clearConfigInvocations();
    }

    @AfterEach
    void drainPendingSaveFlag() {
        BazaarUtilsConfig.flushPendingSave();
    }

    @Test
    @DisplayName("scheduleSave coalesces repeated requests into one save after 20 ticks")
    void scheduleSaveCoalescesToSingleSaveAtTwentyTicks() {
        BazaarUtilsConfig.scheduleSave();
        BazaarUtilsConfig.scheduleSave();
        BazaarUtilsConfig.scheduleSave();

        assertEquals(1, ticks.pendingCount());

        ticks.tick(19);
        Mockito.verify(BazaarUtils.CONFIG, Mockito.never()).save();

        ticks.tick(1);
        Mockito.verify(BazaarUtils.CONFIG, Mockito.times(1)).save();
        assertEquals(0, ticks.pendingCount());
    }

    @Test
    @DisplayName("flushPendingSave writes immediately when pending, no-ops when clean, and prevents double-save")
    void flushPendingSaveFlushesOnceAndPreventsDoubleSave() {
        BazaarUtilsConfig.flushPendingSave();
        Mockito.verify(BazaarUtils.CONFIG, Mockito.never()).save();

        BazaarUtilsConfig.scheduleSave();
        assertEquals(1, ticks.pendingCount());

        BazaarUtilsConfig.flushPendingSave();
        Mockito.verify(BazaarUtils.CONFIG, Mockito.times(1)).save();

        BazaarUtilsConfig.flushPendingSave();
        Mockito.verify(BazaarUtils.CONFIG, Mockito.times(1)).save();

        ticks.tick(20);
        Mockito.verify(BazaarUtils.CONFIG, Mockito.times(1)).save();
    }

    @Test
    @DisplayName("resetToDefaults resets via ConfigNode, clears pending save, saves immediately once, and prevents double-save")
    void resetToDefaultsResetsAndClearsPendingSave() {
        ResourcefulConfigEntry resettableEntry = Mockito.mock(ResourcefulConfigEntry.class);
        ResourcefulConfigEntryElement resettableElement = Mockito.mock(ResourcefulConfigEntryElement.class);
        Mockito.when(resettableElement.id()).thenReturn("activity_retention_days");
        Mockito.when(resettableElement.entry()).thenReturn(resettableEntry);

        try {
            Mockito.when(BazaarUtils.CONFIG.elements()).thenReturn(List.of(resettableElement));

            BazaarUtilsConfig.scheduleSave();
            assertEquals(1, ticks.pendingCount());

            BazaarUtilsConfig.resetToDefaults();

            Mockito.verify(resettableEntry, Mockito.times(1)).reset();
            Mockito.verify(BazaarUtils.CONFIG, Mockito.times(1)).save();

            ticks.tick(20);
            Mockito.verify(BazaarUtils.CONFIG, Mockito.times(1)).save();
        } finally {
            Mockito.when(BazaarUtils.CONFIG.elements()).thenReturn(List.of());
        }
    }

    @Test
    @DisplayName("ON_STOPPING flushes any pending scheduled config save")
    void onStoppingFlushesPendingSave() {
        BazaarUtilsConfig.scheduleSave();
        Mockito.verify(BazaarUtils.CONFIG, Mockito.never()).save();

        BazaarUtilsConfig.ON_STOPPING.flush();
        Mockito.verify(BazaarUtils.CONFIG, Mockito.times(1)).save();

        ticks.tick(20);
        Mockito.verify(BazaarUtils.CONFIG, Mockito.times(1)).save();
    }

    @Test
    @DisplayName("notifyChanged advances BazaarUtilsConfig.generation()")
    void notifyChangedAdvancesGeneration() {
        Generation gen = BazaarUtilsConfig.generation();
        Object initial = gen.capture();
        assertTrue(gen.isCurrent(initial));

        BazaarUtilsConfig.notifyChanged();
        assertFalse(gen.isCurrent(initial));
    }
}
