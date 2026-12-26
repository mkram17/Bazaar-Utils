package com.github.mkram17.bazaarutils.utils.bazaar;

import com.github.mkram17.bazaarutils.events.RegistrationScope;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.minecraft.SlotInteractionEvent;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.DoubleRestrictionControl;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.NumericRestrictBy;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.RestrictionControl;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.assertions.RestrictionAssertions;
import com.github.mkram17.bazaarutils.testsupport.features.ItemModifiersFixture;
import com.github.mkram17.bazaarutils.testsupport.features.gui.inventory.restrictions.RestrictionFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.components.CustomDataComponentsFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.VisualItemFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.modifier.DebugTooltipFixture;
import com.github.mkram17.bazaarutils.utils.Result;
import com.github.mkram17.bazaarutils.utils.bazaar.components.SellableItemList;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ModifyIndicator;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("RestrictionHelper")
class RestrictionHelperTest {
    private static final RestrictionControl<?> PRICE_100 = RestrictionFixtures.priceAbove(100).build();
    private static final RestrictionControl<?> VOLUME_10 = RestrictionFixtures.volumeAbove(10).build();
    private static final RestrictionControl<?> NAME_MITHRIL = RestrictionFixtures.named("Mithril").build();

    @RegisterExtension
    final BazaarScreenFixture screenFixture = BazaarScreenFixture.extension();

    @RegisterExtension
    final VisualItemFixture visualItems = VisualItemFixture.extension();

    @RegisterExtension
    final ItemModifiersFixture itemModifiers = ItemModifiersFixture.extension();

    @RegisterExtension
    final CustomDataComponentsFixture customDataComponents = CustomDataComponentsFixture.extension();

    @RegisterExtension
    final DebugTooltipFixture debugTooltip = DebugTooltipFixture.extension();

    private @Nullable MockedStatic<RegistrationScope> registrationScope;

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @BeforeEach
    void stubRegistrationScope() {
        registrationScope = Mockito.mockStatic(RegistrationScope.class);
    }

    @AfterEach
    void closeRegistrationScope() {
        if (registrationScope != null) {
            registrationScope.close();
            registrationScope = null;
        }
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Modifier metadata and debug toggle")
    class ModifierMetadata {
        @Test
        @DisplayName("declares container-only ModifierSource, AT_MODIFICATION placement, and tracks DEBUG_TOOLTIP")
        void declaresMetadataAndTracksDebugToggle() {
            var helper = helper(3, List.of());

            assertEquals(EnumSet.of(AbstractItemModifier.ModifierSource.CONTAINER), helper.getModifierSources());
            assertEquals(ModifyIndicator.IndicatorPlacement.AT_MODIFICATION, helper.indicatorPlacement());

            debugTooltip.setRestrictionDebugEnabled(false);
            assertFalse(RestrictionHelper.isDebugTooltipEnabled());
            assertFalse(helper.isDebugEnabled());

            debugTooltip.setRestrictionDebugEnabled(true);
            assertTrue(RestrictionHelper.isDebugTooltipEnabled());
            assertTrue(helper.isDebugEnabled());
        }
    }

    @Nested
    @DisplayName("Safety-clicks lore and DataComponentPatch")
    class SafetyClicksLoreAndPatch {
        @ParameterizedTest(name = "indicator={0}")
        @EnumSource(ModifyIndicator.class)
        @DisplayName("prepends AT_MODIFICATION indicator only when configured and preserves item name and body lines")
        void formatsSafetyClicksLorePerModifyIndicator(ModifyIndicator indicator) {
            debugTooltip.setModifyIndicator(indicator);
            var helper = helper(3, List.of());
            List<Component> lore = RestrictionFixtures.mutableLore("Sell Inventory Now", "Line 1", "Line 2");

            Result result = helper.applySafetyClicksLore(lore, 3);

            assertEquals(Result.HANDLED, result);
            RestrictionAssertions.assertSafetyClicksLore(
                    lore,
                    "Sell Inventory Now",
                    3,
                    indicator == ModifyIndicator.AT_MODIFICATION,
                    List.of("Line 1", "Line 2"));
        }

        @ParameterizedTest(name = "remaining={0}")
        @ValueSource(ints = {0, -1, -5})
        @DisplayName("returns UNMODIFIED and empty patch when remaining clicks are non-positive")
        void skipsLoreAndPatchWhenRemainingNonPositive(int remaining) {
            var helper = helper(3, List.of());
            List<Component> lore = RestrictionFixtures.mutableLore("Sell Inventory Now", "Body");

            assertEquals(Result.UNMODIFIED, helper.applySafetyClicksLore(lore, remaining));
            assertEquals(List.of("Sell Inventory Now", "Body"), lore.stream().map(Component::getString).toList());
            RestrictionAssertions.assertNoPatch(helper.safetyClicksPatch(remaining));
        }

        @ParameterizedTest(name = "remaining={0}")
        @ValueSource(ints = {1, 3, 12})
        @DisplayName("patches CUSTOM_SIZE component with stringified remaining clicks")
        void patchesCustomSizeWhenRemainingPositive(int remaining) {
            var helper = helper(remaining, List.of());

            RestrictionAssertions.assertSafetyClicksPatch(helper.safetyClicksPatch(remaining), remaining);
        }

        @Test
        @DisplayName("handles an empty lore list without throwing")
        void handlesEmptyLoreListWithoutThrowing() {
            var helper = helper(3, List.of());
            List<Component> lore = RestrictionFixtures.mutableLore();

            assertEquals(Result.HANDLED, helper.applySafetyClicksLore(lore, 2));
            assertEquals(List.of("₿ Safety clicks remaining: 2", ""), lore.stream().map(Component::getString).toList());
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Debug tooltip formatting")
    class DebugTooltipFormatting {
        @ParameterizedTest(name = "{0}")
        @MethodSource("debugTooltipCases")
        @DisplayName("renders status headers and optional rule details across all states")
        void rendersStatusHeadersAndRuleDetails(DebugTooltipCase testCase) {
            debugTooltip.setAltDown(testCase.altDown());
            var helper = helper(testCase.threshold(), List.of());
            List<Component> tooltip = RestrictionFixtures.mutableLore("Item Name");

            Result result = helper.appendRestrictionDebugTooltip(
                    tooltip, testCase.restricted(), testCase.clicks(), testCase.rules());

            assertEquals(Result.HANDLED, result);
            RestrictionAssertions.assertDebugTooltip(
                    tooltip, 1, testCase.expectedSummary(), testCase.altDown(), testCase.expectedRuleLines());
        }

        Stream<DebugTooltipCase> debugTooltipCases() {
            return Stream.of(
                    new DebugTooltipCase(
                            "blocking collapsed",
                            true, 1, 3, false, List.of(PRICE_100, NAME_MITHRIL),
                            "Base sell: blocking (1/3)", List.of()),
                    new DebugTooltipCase(
                            "blocking expanded lists rules in order",
                            true, 1, 3, true, List.of(PRICE_100, NAME_MITHRIL),
                            "Base sell: blocking (1/3)", List.of("Rule: PRICE > 100.0", "Rule: NAME: Mithril")),
                    new DebugTooltipCase(
                            "overridden at exact threshold collapsed",
                            true, 3, 3, false, List.of(PRICE_100),
                            "Base sell: overridden (3/3)", List.of()),
                    new DebugTooltipCase(
                            "overridden above threshold expanded",
                            true, 5, 3, true, List.of(VOLUME_10),
                            "Base sell: overridden (5/3)", List.of("Rule: VOLUME > 10.0")),
                    new DebugTooltipCase(
                            "threshold zero restricted reports overridden (0/0)",
                            true, 0, 0, false, List.of(PRICE_100),
                            "Base sell: overridden (0/0)", List.of()),
                    new DebugTooltipCase(
                            "clear collapsed",
                            false, 0, 3, false, List.of(),
                            "Base sell: clear", List.of()),
                    new DebugTooltipCase(
                            "clear expanded with empty rule list prints Rules: none",
                            false, 0, 3, true, List.of(),
                            "Base sell: clear", List.of("Rules: none")),
                    new DebugTooltipCase(
                            "expanded with null rule list omits rule lines",
                            true, 0, 3, true, null,
                            "Base sell: blocking (0/3)", List.of()));
        }

        record DebugTooltipCase(
                String label,
                boolean restricted,
                int clicks,
                int threshold,
                boolean altDown,
                @Nullable List<RestrictionControl<?>> rules,
                String expectedSummary,
                List<String> expectedRuleLines
        ) {
            @Override
            public String toString() {
                return label;
            }
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Message formatting and OtherItems rule evaluation")
    class MessageFormattingAndOtherItems {
        @Test
        @DisplayName("formats single, multiple, and zero-remaining safety-click messages in order")
        void formatsSafetyClickMessages() {
            var helper = helper(3, List.of());

            assertEquals(
                    "Sell protected: PRICE > 100.0 (Safety Clicks Left: 2)",
                    helper.formatMessage(List.of(PRICE_100), 2));
            assertEquals(
                    "Sell protected: PRICE > 100.0 NAME: Mithril VOLUME > 10.0 (Safety Clicks Left: 0)",
                    helper.formatMessage(List.of(PRICE_100, NAME_MITHRIL, VOLUME_10), 0));
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("otherItemsCases")
        @DisplayName("evaluates strict greater-than numeric rules only for OtherItems")
        void evaluatesStrictNumericRulesOnlyForOtherItems(OtherItemsCase testCase) {
            var helper = helper(2, testCase.configuredRules());

            List<String> actual = helper.collectOtherItemsTriggered(testCase.otherItems()).stream()
                    .map(RestrictionControl::describeRule)
                    .toList();
            assertEquals(testCase.expectedDescriptions(), actual);
        }

        Stream<OtherItemsCase> otherItemsCases() {
            DoubleRestrictionControl priceRule = new DoubleRestrictionControl(NumericRestrictBy.PRICE, 100);
            DoubleRestrictionControl volumeRule = new DoubleRestrictionControl(NumericRestrictBy.VOLUME, 10);
            RestrictionControl<?> stringRule = RestrictionFixtures.named("Other items").build();
            List<RestrictionControl<?>> all = List.of(priceRule, stringRule, volumeRule);

            return Stream.of(
                    new OtherItemsCase("strict equality excluded on both price and volume",
                            all, RestrictionFixtures.otherItems(10, 100.0), List.of()),
                    new OtherItemsCase("price strictly above threshold triggers price rule only",
                            all, RestrictionFixtures.otherItems(10, 100.01), List.of("PRICE > 100.0")),
                    new OtherItemsCase("volume strictly above threshold triggers volume rule only",
                            all, RestrictionFixtures.otherItems(11, 100.0), List.of("VOLUME > 10.0")),
                    new OtherItemsCase("multiple matching numeric rules returned in order and string rules ignored",
                            all, RestrictionFixtures.otherItems(25, 500.0), List.of("PRICE > 100.0", "VOLUME > 10.0")));
        }

        record OtherItemsCase(
                String label,
                List<RestrictionControl<?>> configuredRules,
                SellableItemList.OtherItems otherItems,
                List<String> expectedDescriptions
        ) {
            @Override
            public String toString() {
                return label;
            }
        }
    }

    @Nested
    @DisplayName("Container slot lookup and visual identity")
    class StackLookupAndVisualIdentity {
        @Test
        @DisplayName("matches canonical and visual-replaced container stacks by identity while excluding player slots")
        void matchesCanonicalAndVisualStacksByIdentity() {
            ItemStack targetStack = ItemInfoFixtures.itemStack("Target");
            ItemStack visualStack = ItemInfoFixtures.itemStack("Visual Target");
            ItemStack playerStack = ItemInfoFixtures.itemStack("Player Item");
            Inventory playerInventory = StubContainer.stubPlayerInventory(11, playerStack);

            StubContainer container = StubContainer.chest(3).put(11, targetStack);
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            ScreenContext context = screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);
            visualItems.setVisualItem(targetStack, visualStack);

            var helper = helper(2, List.of());

            // Canonical reference matches; structurally equal copy does not.
            assertSame(container.slot(screen, 11), helper.findContainerSlot(targetStack, context).orElseThrow());
            assertTrue(helper.findContainerSlot(targetStack.copy(), context).isEmpty());

            // Visual replacement resolves back to its owning container slot.
            assertSame(container.slot(screen, 11), helper.findContainerSlot(visualStack, context).orElseThrow());

            // Falls back to ScreenManager.getInstance().currentOrNull() when context is null.
            assertSame(container.slot(screen, 11), helper.findContainerSlot(targetStack, null).orElseThrow());

            // Excludes player-inventory slots even when holding the exact reference.
            assertTrue(helper.findContainerSlot(playerStack, context).isEmpty());

            // Non-container screen and empty current screen return empty.
            Screen nonContainer = Mockito.mock(Screen.class, Mockito.withSettings().stubOnly());
            assertTrue(helper.findContainerSlot(targetStack, new ScreenContext(nonContainer, BazaarScreenType.MAIN_PAGE)).isEmpty());

            screenFixture.clearCurrentScreen();
            assertTrue(helper.findContainerSlot(targetStack, null).isEmpty());
        }
    }

    @Nested
    @DisplayName("Retriggering slot modifiers")
    class RetriggerSlotModifier {
        @Test
        @DisplayName("clears then retries modifier on non-empty container slots when a screen is active")
        void clearsThenRetriesOnActiveContainerSlot() {
            ItemStack stack = ItemInfoFixtures.itemStack("Target");
            StubContainer container = StubContainer.chest(3).put(11, stack);
            ContainerScreen screen = container.asContainerScreen();
            ScreenContext context = screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);
            Slot slot = container.slot(screen, 11);

            helper(2, List.of()).retriggerSlotModifier(slot);

            assertEquals(
                    List.of(
                            new ItemModifiersFixture.ClearCall(stack),
                            new ItemModifiersFixture.TryModifyCall(
                                    stack, AbstractItemModifier.ModifierSource.CONTAINER, context, slot)),
                    itemModifiers.events());
        }

        @Test
        @DisplayName("skips ItemModifiers for player inventory slots, empty stacks, and absent current screen")
        void guardsPlayerInventoryEmptyStackAndNullContext() {
            ItemStack stack = ItemInfoFixtures.itemStack("Target");
            Inventory playerInventory = StubContainer.stubPlayerInventory(11, stack);
            StubContainer container = StubContainer.chest(3).put(11, stack);
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);

            var helper = helper(2, List.of());

            helper.retriggerSlotModifier(container.playerSlot(screen, 11));
            helper.retriggerSlotModifier(container.slot(screen, 12));

            screenFixture.clearCurrentScreen();
            helper.retriggerSlotModifier(container.slot(screen, 11));

            itemModifiers.assertNoInteractions();
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private TestBaseRestrictionHelper helper(int threshold, List<RestrictionControl<?>> rules) {
        return new TestBaseRestrictionHelper("Base sell", threshold, "Sell protected:", rules);
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private static final class TestBaseRestrictionHelper extends RestrictionHelper<String> {
        private final int threshold;
        private final String messagePrefix;
        private final List<RestrictionControl<?>> rules;

        private TestBaseRestrictionHelper(
                String name,
                int threshold,
                String messagePrefix,
                List<RestrictionControl<?>> rules
        ) {
            super(name);
            this.threshold = threshold;
            this.messagePrefix = messagePrefix;
            this.rules = rules;
        }

        @Override
        protected int getClicksOverride() {
            return threshold;
        }

        @Override
        protected String getMessagePrefix() {
            return messagePrefix;
        }

        @Override
        protected List<RestrictionControl<?>> getRestrictors() {
            return rules;
        }

        @Override
        protected Optional<String> makeState(@NotNull ContainerLoadedEvent event) {
            return Optional.empty();
        }

        @Override
        protected void onStateLoaded(@NotNull Optional<String> loaded) {}

        @Override
        protected void handleSlotClicked(@NotNull SlotInteractionEvent event) {}

        @Override
        public boolean isEnabled() {
            return true;
        }

        @Override
        public ScreenMatcher<BazaarScreenType> screenConstraints() {
            return ScreenMatcher.any(BazaarScreenType.class);
        }

        @Override
        public boolean appliesTo(ItemStack stack) {
            return false;
        }

        @Override
        public Result appendDebugTooltip(
                @NotNull ItemStack stack,
                @NotNull List<Component> tooltip,
                @Nullable ScreenContext context
        ) {
            return Result.UNMODIFIED;
        }
    }
}
