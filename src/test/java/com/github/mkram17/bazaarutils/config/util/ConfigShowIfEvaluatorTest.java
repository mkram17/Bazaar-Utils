package com.github.mkram17.bazaarutils.config.util;

import com.github.mkram17.bazaarutils.config.util.api.annotations.ShowIf;
import com.github.mkram17.bazaarutils.config.util.api.conditions.ConfigCondition;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientFixture;

import com.teamresourceful.resourcefulconfig.api.types.elements.ResourcefulConfigEntryElement;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigEntry;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigFieldBackedValueEntry;
import com.teamresourceful.resourcefulconfig.client.ConfigScreen;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.Mockito;

import java.lang.reflect.Field;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("ConfigShowIfEvaluator")
class ConfigShowIfEvaluatorTest {
    @RegisterExtension
    final MinecraftClientFixture minecraft = MinecraftClientFixture.extension();

    @Test
    @DisplayName("evaluates @ShowIf conditions with owner and AND semantics, returning false when unannotated")
    void evaluatesShowIfConditions() throws Exception {
        ResourcefulConfigEntry unannotatedEntry = Mockito.mock(ResourcefulConfigEntry.class);
        ResourcefulConfigEntryElement unannotated = elementOf(unannotatedEntry);
        assertFalse(ConfigShowIfEvaluator.isHidden(unannotated));

        ResourcefulConfigEntry alwaysShowEntry = bindField(Owner.class, "alwaysShow", new Owner(true));
        assertFalse(ConfigShowIfEvaluator.isHidden(elementOf(alwaysShowEntry)));

        ResourcefulConfigEntry ownerTrueEntry = bindField(Owner.class, "whenOwnerFlag", new Owner(true));
        assertFalse(ConfigShowIfEvaluator.isHidden(elementOf(ownerTrueEntry)));

        ResourcefulConfigEntry ownerFalseEntry = bindField(Owner.class, "whenOwnerFlag", new Owner(false));
        assertTrue(ConfigShowIfEvaluator.isHidden(elementOf(ownerFalseEntry)));

        ResourcefulConfigEntry shortCircuitEntry = bindField(Owner.class, "bothConditions", new Owner(false));
        assertTrue(ConfigShowIfEvaluator.isHidden(elementOf(shortCircuitEntry)));
    }

    @Test
    @DisplayName("resolves @ShowIf metadata directly from ResourcefulConfigFieldBackedValueEntry without store registration")
    void resolvesDirectlyFromFieldBackedValueEntry() throws Exception {
        Field whenOwnerFlag = Owner.class.getDeclaredField("whenOwnerFlag");

        ResourcefulConfigFieldBackedValueEntry visibleEntry = Mockito.mock(ResourcefulConfigFieldBackedValueEntry.class);
        Mockito.when(visibleEntry.field()).thenReturn(whenOwnerFlag);
        Mockito.when(visibleEntry.instance()).thenReturn(new Owner(true));
        assertFalse(ConfigShowIfEvaluator.isHidden(elementOf(visibleEntry)));

        ResourcefulConfigFieldBackedValueEntry hiddenEntry = Mockito.mock(ResourcefulConfigFieldBackedValueEntry.class);
        Mockito.when(hiddenEntry.field()).thenReturn(whenOwnerFlag);
        Mockito.when(hiddenEntry.instance()).thenReturn(new Owner(false));
        assertTrue(ConfigShowIfEvaluator.isHidden(elementOf(hiddenEntry)));
    }

    @Test
    @DisplayName("refreshOpenConfigScreen updates ConfigScreen on-thread and off-thread, and no-ops when gui or screen absent")
    void refreshOpenConfigScreenHandlesThreadAndNullGui() {
        // Null gui -> safe no-op.
        minecraft.withGui(null);
        assertDoesNotThrow(ConfigShowIfEvaluator::refreshOpenConfigScreen);

        Gui gui = Mockito.mock(Gui.class);
        ConfigScreen configScreen = Mockito.mock(ConfigScreen.class);
        minecraft.withGui(gui);

        // Non-ConfigScreen -> no update.
        Mockito.when(gui.screen()).thenReturn(Mockito.mock(Screen.class));
        ConfigShowIfEvaluator.refreshOpenConfigScreen();
        Mockito.verify(configScreen, Mockito.never()).updateOptions();

        // Same thread ConfigScreen -> updates immediately.
        Mockito.when(gui.screen()).thenReturn(configScreen);
        minecraft.setSameThread(true);
        ConfigShowIfEvaluator.refreshOpenConfigScreen();
        Mockito.verify(configScreen, Mockito.times(1)).updateOptions();

        // Off-thread -> queued on Minecraft executor until drained.
        minecraft.setSameThread(false).runTasksImmediately(false);
        ConfigShowIfEvaluator.refreshOpenConfigScreen();
        Mockito.verify(configScreen, Mockito.times(1)).updateOptions();
        minecraft.drainTasks();
        Mockito.verify(configScreen, Mockito.times(2)).updateOptions();
    }

    private static ResourcefulConfigEntry bindField(Class<?> ownerClass, String fieldName, Object owner) throws Exception {
        ResourcefulConfigEntry entry = Mockito.mock(ResourcefulConfigEntry.class);
        Field field = ownerClass.getDeclaredField(fieldName);
        ConfigElementFieldStore.put(entry, field, Optional.of(owner));

        return entry;
    }

    private static ResourcefulConfigEntryElement elementOf(ResourcefulConfigEntry entry) {
        ResourcefulConfigEntryElement element = Mockito.mock(ResourcefulConfigEntryElement.class);
        Mockito.when(element.id()).thenReturn("entry");
        Mockito.when(element.entry()).thenReturn(entry);

        return element;
    }

    public static final class AlwaysShow implements ConfigCondition {
        @Override
        public boolean shouldShow(Optional<?> owner) {
            return true;
        }
    }

    public static final class OwnerFlagTrue implements ConfigCondition {
        @Override
        public boolean shouldShow(Optional<?> owner) {
            return owner
                    .filter(Owner.class::isInstance)
                    .map(Owner.class::cast)
                    .map(ownerInstance -> ownerInstance.enabled)
                    .orElse(false);
        }
    }

    private static final class Owner {
        final boolean enabled;

        @ShowIf(AlwaysShow.class)
        boolean alwaysShow;

        @ShowIf(OwnerFlagTrue.class)
        boolean whenOwnerFlag;

        @ShowIf({AlwaysShow.class, OwnerFlagTrue.class})
        boolean bothConditions;

        Owner(boolean enabled) {
            this.enabled = enabled;
        }
    }
}
