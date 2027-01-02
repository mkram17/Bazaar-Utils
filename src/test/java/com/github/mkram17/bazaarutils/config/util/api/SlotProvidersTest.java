package com.github.mkram17.bazaarutils.config.util.api;

import com.github.mkram17.bazaarutils.core.Result;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.components.CustomDataComponents;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemButton;
import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemRef;

import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.TooltipDisplay;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SequencedSet;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("SlotProviders")
class SlotProvidersTest {
    private static final AtomicInteger KEY_SEQ = new AtomicInteger();

    private final List<String> registeredKeys = new ArrayList<>();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @SuppressWarnings("unchecked")
    @AfterEach
    void unregisterTestKeys() throws Exception {
        if (registeredKeys.isEmpty()) return;

        Field registryField = SlotProviders.class.getDeclaredField("REGISTRY");
        registryField.setAccessible(true);
        Map<String, SlotProvider> registry = (Map<String, SlotProvider>) registryField.get(null);
        registeredKeys.forEach(registry::remove);
        registeredKeys.clear();
    }

    private @NotNull String uniqueKey(@NotNull String prefix) {
        String key = prefix + "-" + KEY_SEQ.incrementAndGet();
        registeredKeys.add(key);

        return key;
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Registry lookup and registration")
    class RegistryLookup {
        @ParameterizedTest(name = "key=\"{0}\"")
        @DisplayName("returns safe no-op returning null for null and empty keys")
        @NullAndEmptySource
        void returnsNoOpForNullAndEmptyKeys(String key) {
            SlotProvider provider = SlotProviders.get(key);

            assertNull(provider.getTemplate(0));
            assertNull(provider.getTemplate(4, 4));
        }

        @Test
        @DisplayName("returns safe no-op returning null for missing key")
        void returnsNoOpForMissingKey() {
            SlotProvider provider = SlotProviders.get(uniqueKey("missing"));

            assertNull(provider.getTemplate(12));
            assertNull(provider.getTemplate(12, 3));
        }

        @Test
        @DisplayName("registers provider and forwards 1-arg and 2-arg getTemplate calls")
        void registersAndForwardsGetTemplate() {
            String key = uniqueKey("basic");
            ItemStackTemplate expected = new ItemStackTemplate(Items.DIAMOND);
            AtomicInteger lastSlot = new AtomicInteger(Integer.MIN_VALUE);
            AtomicInteger lastSelected = new AtomicInteger(Integer.MIN_VALUE);

            SlotProviders.register(key, (slotIndex, selectedSlotIndex) -> {
                lastSlot.set(slotIndex);
                lastSelected.set(selectedSlotIndex);

                return expected;
            });

            SlotProvider resolved = SlotProviders.get(key);
            assertSame(expected, resolved.getTemplate(7));
            assertEquals(7, lastSlot.get());
            assertEquals(-1, lastSelected.get());

            assertSame(expected, resolved.getTemplate(9, 4));
            assertEquals(9, lastSlot.get());
            assertEquals(4, lastSelected.get());
        }
    }

    @Nested
    @DisplayName("registerDynamic")
    class DynamicProviders {
        @Test
        @DisplayName("delegates unoccupied slots to fallback provider")
        void delegatesUnoccupiedSlotToFallback() {
            String key = uniqueKey("dynamic-fallback");
            ItemStackTemplate fallback = new ItemStackTemplate(Items.GLASS_PANE);
            List<ItemButton> buttons = List.of(
                    new StubButton(2, new ItemStackTemplate(Items.DIAMOND)),
                    new StubButton(5, new ItemStackTemplate(Items.EMERALD))
            );
            AtomicInteger seenSlot = new AtomicInteger(-1);
            AtomicInteger seenSelected = new AtomicInteger(-1);

            SlotProviders.registerDynamic(key, () -> buttons, (slotIndex, selectedSlotIndex) -> {
                seenSlot.set(slotIndex);
                seenSelected.set(selectedSlotIndex);

                return fallback;
            });

            ItemStackTemplate result = SlotProviders.get(key).getTemplate(8, 2);
            assertSame(fallback, result);
            assertEquals(8, seenSlot.get());
            assertEquals(2, seenSelected.get());
        }

        @Test
        @DisplayName("locks slot taken by another button with 1-based index and copied template")
        void locksSlotTakenByOtherButton() {
            String key = uniqueKey("dynamic-other");
            ItemStackTemplate buttonTemplate = new ItemStackTemplate(
                    Items.EMERALD.builtInRegistryHolder(),
                    3,
                    DataComponentPatch.builder()
                            .set(DataComponents.CUSTOM_NAME, Component.literal("Original"))
                            .remove(DataComponents.MAX_STACK_SIZE)
                            .build()
            );
            List<ItemButton> buttons = List.of(
                    new StubButton(2, new ItemStackTemplate(Items.DIAMOND)),
                    new StubButton(5, buttonTemplate)
            );

            SlotProviders.registerDynamic(key, () -> buttons, (slotIndex, selectedSlotIndex) -> null);

            ItemStackTemplate result = SlotProviders.get(key).getTemplate(5, 2);
            assertNotNull(result);
            assertTrue(SlotProviders.isLocked(result));
            assertEquals(Items.EMERALD, result.item().value());
            assertEquals(3, result.count());
            assertEquals(
                    Component.literal("Slot taken by Button #2"),
                    result.components().get(DataComponentMap.EMPTY, DataComponents.CUSTOM_NAME)
            );
            assertEquals(Optional.of(Optional.empty()), patchEntry(result.components(), DataComponents.MAX_STACK_SIZE));
        }

        @Test
        @DisplayName("locks currently selected button slot with self label")
        void locksCurrentlySelectedSlot() {
            String key = uniqueKey("dynamic-self");
            ItemStackTemplate buttonTemplate = new ItemStackTemplate(Items.GOLD_INGOT, 2);
            List<ItemButton> buttons = List.of(
                    new StubButton(4, buttonTemplate)
            );

            SlotProviders.registerDynamic(key, () -> buttons, (slotIndex, selectedSlotIndex) -> null);

            ItemStackTemplate result = SlotProviders.get(key).getTemplate(4, 4);
            assertNotNull(result);
            assertTrue(SlotProviders.isLocked(result));
            assertEquals(Items.GOLD_INGOT, result.item().value());
            assertEquals(2, result.count());
            assertEquals(
                    Component.literal("Currently selected slot"),
                    result.components().get(DataComponentMap.EMPTY, DataComponents.CUSTOM_NAME)
            );
        }
    }

    @Nested
    @DisplayName("isLocked")
    class LockChecks {
        @Test
        @DisplayName("returns false for null and unlocked templates and true for locked template")
        void checksLockedFlag() {
            ItemStackTemplate plain = new ItemStackTemplate(Items.STONE);
            ItemStackTemplate explicitlyRemoved = new ItemStackTemplate(
                    Items.STONE.builtInRegistryHolder(),
                    1,
                    DataComponentPatch.builder().remove(CustomDataComponents.SLOT_SELECTOR_LOCKED).build()
            );
            ItemStackTemplate locked = SlotProviders.template(Items.STONE).locked().build();

            assertFalse(SlotProviders.isLocked(null));
            assertFalse(SlotProviders.isLocked(plain));
            assertFalse(SlotProviders.isLocked(explicitlyRemoved));
            assertTrue(SlotProviders.isLocked(locked));
        }
    }

    @Nested
    @DisplayName("TemplateBuilder")
    class TemplateBuilderTests {
        @Test
        @DisplayName("builds templates from Item with default count 1 and explicit count")
        void buildsFromItemWithDefaultAndExplicitCount() {
            ItemStackTemplate single = SlotProviders.template(Items.DIAMOND).build();
            ItemStackTemplate stack = SlotProviders.template(Items.DIAMOND, 16).build();

            assertEquals(Items.DIAMOND, single.item().value());
            assertEquals(1, single.count());
            assertTrue(single.components().isEmpty());

            assertEquals(Items.DIAMOND, stack.item().value());
            assertEquals(16, stack.count());
            assertTrue(stack.components().isEmpty());
        }

        @Test
        @DisplayName("preserves source patch entries including removals and applies builder modifiers")
        void preservesPatchEntriesAndRemovals() {
            SequencedSet<DataComponentType<?>> hidden = new LinkedHashSet<>(List.of(DataComponents.LORE));
            ItemStackTemplate source = new ItemStackTemplate(
                    Items.IRON_SWORD.builtInRegistryHolder(),
                    2,
                    DataComponentPatch.builder()
                            .set(DataComponents.CUSTOM_NAME, Component.literal("Old Name"))
                            .set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true)
                            .set(DataComponents.TOOLTIP_DISPLAY, new TooltipDisplay(false, hidden))
                            .remove(DataComponents.DAMAGE)
                            .build()
            );

            ItemStackTemplate built = SlotProviders.template(source)
                    .named("New Name")
                    .locked()
                    .hideTooltip()
                    .build();

            assertEquals(Items.IRON_SWORD, built.item().value());
            assertEquals(2, built.count());
            assertEquals(
                    Component.literal("New Name"),
                    built.components().get(DataComponentMap.EMPTY, DataComponents.CUSTOM_NAME)
            );
            assertEquals(
                    Boolean.TRUE,
                    built.components().get(DataComponentMap.EMPTY, DataComponents.ENCHANTMENT_GLINT_OVERRIDE)
            );
            assertEquals(Optional.of(Optional.empty()), patchEntry(built.components(), DataComponents.DAMAGE));
            assertTrue(SlotProviders.isLocked(built));

            TooltipDisplay tooltipDisplay = built.components().get(DataComponentMap.EMPTY, DataComponents.TOOLTIP_DISPLAY);
            assertNotNull(tooltipDisplay);
            assertTrue(tooltipDisplay.hideTooltip());
            assertEquals(hidden, tooltipDisplay.hiddenComponents());
        }

        @Test
        @DisplayName("hideTooltip creates empty hiddenComponents set when source has no TooltipDisplay")
        void hideTooltipWithoutExistingTooltipDisplay() {
            ItemStackTemplate built = SlotProviders.template(Items.BARRIER)
                    .hideTooltip()
                    .build();

            TooltipDisplay tooltipDisplay = built.components().get(DataComponentMap.EMPTY, DataComponents.TOOLTIP_DISPLAY);
            assertNotNull(tooltipDisplay);
            assertTrue(tooltipDisplay.hideTooltip());
            assertTrue(tooltipDisplay.hiddenComponents().isEmpty());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static @NotNull Optional<Optional<?>> patchEntry(
            @NotNull DataComponentPatch patch,
            @NotNull DataComponentType<?> type
    ) {
        return patch.entrySet().stream()
                .filter(entry -> entry.getKey().equals(type))
                .map(Map.Entry::getValue)
                .findFirst();
    }

    private static final class StubButton implements ItemButton {
        private final int slotIndex;
        private final ItemRef itemRef;

        private StubButton(int slotIndex, @NotNull ItemStackTemplate template) {
            this.slotIndex = slotIndex;
            this.itemRef = ItemRef.of(template);
        }

        @Override public int getSlotIndex() { return slotIndex; }

        @Override public ItemRef getItemRef() { return itemRef; }

        @Override public ScreenMatcher<BazaarScreenType> screenConstraints() { return BazaarScreenMatcher.any(); }

        @Override public Result onButtonClicked(@NotNull ContainerAction action) { return Result.CONSUMED; }
    }
}
