package com.github.mkram17.bazaarutils.features.gui.inventory;

import com.github.mkram17.bazaarutils.data.RenderedOrdersAPI;
import com.github.mkram17.bazaarutils.features.ItemModifiers;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.config.features.gui.InventoryConfigFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BazaarDataRegistryFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.InMemoryOrderStore;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.features.ItemModifiersRegistryFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.modifier.DebugTooltipFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.VisualItemFixture;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.item.SlotHighlight;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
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
import org.mockito.Mockito;
import tech.thatgravyboat.skyblockapi.api.events.screen.ItemTooltipEvent;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("OrderCoopHighlight")
class OrderCoopHighlightTest {
    private static final int ORDER_SLOT = 10;
    private static final int SECOND_SLOT = 11;
    private static final int COOP_COLOR = 0xFF55FFFF;
    private static final int ALT_COOP_COLOR = 0xFFFF8800;
    private static final int SETTLED_COLOR = 0xFFEEEEEE;

    @org.junit.jupiter.api.Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @org.junit.jupiter.api.Order(2)
    @RegisterExtension
    final BazaarDataRegistryFixture dataRegistry = BazaarDataRegistryFixture.extension();

    @org.junit.jupiter.api.Order(3)
    @RegisterExtension
    final ProfileSessionFixture profileSession = ProfileSessionFixture.extension();

    @org.junit.jupiter.api.Order(4)
    @RegisterExtension
    final InMemoryOrderStore orderStore = InMemoryOrderStore.extension();

    @org.junit.jupiter.api.Order(5)
    @RegisterExtension
    final BazaarScreenFixture screenFixture = BazaarScreenFixture.extension();

    @org.junit.jupiter.api.Order(6)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    @RegisterExtension
    final InventoryConfigFixture config = InventoryConfigFixture.extension();

    @RegisterExtension
    final VisualItemFixture visualItems = VisualItemFixture.extension();

    @RegisterExtension
    final DebugTooltipFixture debugTooltip = DebugTooltipFixture.extension();

    @RegisterExtension
    final ItemModifiersRegistryFixture modifierRegistry = ItemModifiersRegistryFixture.extension();

    private OrderCoopHighlight modifier;
    private StubContainer container;
    private ContainerScreen screen;
    private ScreenContext context;
    private Slot slot;
    private Slot secondSlot;
    private ItemStack stack;
    private ItemStack secondStack;

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void setUp() {
        config.setOrderCoopHighlightEnabled(true)
                .setOrderCoopHighlightStyle(SlotHighlight.HighlightStyle.BORDER)
                .setOrderCoopHighlightColor(COOP_COLOR)
                .setOrderStatusHighlightEnabled(true)
                .setOrderStatusHighlightStyle(SlotHighlight.HighlightStyle.BACKGROUND)
                .setOrderStatusColors(SETTLED_COLOR, 0xFF55FF55, 0xFFFFFF55, 0xFFFF5555);

        modifier = new OrderCoopHighlight();
        stack = ItemInfoFixtures.itemStack("SELL Mithril", "Offer amount: 64x");
        secondStack = ItemInfoFixtures.itemStack("SELL Diamond", "Offer amount: 32x");
        container = StubContainer.chest(4)
                .put(ORDER_SLOT, stack)
                .put(SECOND_SLOT, secondStack);
        screen = container.asContainerScreen();
        context = screenFixture.setCurrentScreen(screen, BazaarScreenType.ORDERS_PAGE);
        slot = container.slot(screen, ORDER_SLOT);
        secondSlot = container.slot(screen, SECOND_SLOT);
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Attribution filtering")
    class AttributionFiltering {
        @ParameterizedTest(name = "{0}")
        @MethodSource("attributionCases")
        @DisplayName("highlights only confirmed co-op peer orders and never Self or SelfInCoop")
        void highlightsOnlyConfirmedPeerOrders(AttributionCase testCase) {
            if (testCase.order() != null) {
                screenFixture.bindRenderedOrder(ORDER_SLOT, testCase.order());
            } else {
                screenFixture.openEmptyOrdersPage();
            }

            assertEquals(testCase.expectedHighlighted(), modifier.appliesTo(stack, slot, context));
            assertEquals(
                    testCase.expectedHighlighted() ? Optional.of(COOP_COLOR) : Optional.empty(),
                    modifier.highlightColor(stack, slot));
        }

        Stream<AttributionCase> attributionCases() {
            Order selfOpen = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).placedAt(1_000L).build();
            Order selfInCoopOpen = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).placedAt(1_000L).selfInCoop().build();
            Order selfInCoopFilled = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).fill(64)
                    .status(new OrderStatus.Filled(2_000L)).placedAt(1_000L).lastUpdatedAt(2_000L).selfInCoop().build();
            Order peerSet = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).placedAt(1_000L).coopPeer("Mate").build();
            Order peerPartial = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).fill(20)
                    .status(new OrderStatus.Partial(1_500L, 1_500L)).placedAt(1_000L).lastUpdatedAt(1_500L).coopPeer("Mate").build();
            Order peerFilled = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).fill(64)
                    .status(new OrderStatus.Filled(2_000L)).placedAt(1_000L).lastUpdatedAt(2_000L).coopPeer("Mate").build();
            Order peerExpired = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).fill(10)
                    .status(new OrderStatus.Expired(2_000L, new OrderStatus.Partial(1_500L, 1_500L)))
                    .placedAt(1_000L).lastUpdatedAt(2_000L).coopPeer("Mate").build();
            Order peerUnknown = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).placedAt(1_000L).unknownCoopPeer().build();

            return Stream.of(
                    new AttributionCase("Self open order excluded", selfOpen, false),
                    new AttributionCase("SelfInCoop open order excluded", selfInCoopOpen, false),
                    new AttributionCase("SelfInCoop filled order excluded", selfInCoopFilled, false),
                    new AttributionCase("Named CoopPeer Set highlighted", peerSet, true),
                    new AttributionCase("Named CoopPeer Partial highlighted", peerPartial, true),
                    new AttributionCase("Named CoopPeer Filled highlighted", peerFilled, true),
                    new AttributionCase("Named CoopPeer Expired highlighted", peerExpired, true),
                    new AttributionCase("Unnamed CoopPeer.UNKNOWN highlighted", peerUnknown, true),
                    new AttributionCase("Unmapped slot excluded", null, false));
        }

        record AttributionCase(
                String label,
                @Nullable Order order,
                boolean expectedHighlighted
        ) {
            @Override
            public String toString() {
                return label;
            }
        }
    }

    @Nested
    @DisplayName("Highlight style channel routing")
    class HighlightStyleChannelRouting {
        @ParameterizedTest(name = "{0}")
        @EnumSource(SlotHighlight.HighlightStyle.class)
        @DisplayName("routes color strictly to the configured HighlightStyle channel")
        void routesColorToConfiguredChannel(SlotHighlight.HighlightStyle style) {
            config.setOrderCoopHighlightStyle(style);
            Order peer = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).placedAt(1_000L).coopPeer("Mate").build();
            screenFixture.bindRenderedOrder(ORDER_SLOT, peer);

            assertEquals(style == SlotHighlight.HighlightStyle.BACKGROUND ? Optional.of(COOP_COLOR) : Optional.empty(),
                    modifier.backgroundColor(stack, slot));
            assertEquals(style == SlotHighlight.HighlightStyle.FOREGROUND ? Optional.of(COOP_COLOR) : Optional.empty(),
                    modifier.foregroundColor(stack, slot));
            assertEquals(style == SlotHighlight.HighlightStyle.BORDER ? Optional.of(COOP_COLOR) : Optional.empty(),
                    modifier.borderColor(stack, slot));
        }

        @Test
        @DisplayName("reflects live color and style config edits without needing a generation bump")
        void reflectsLiveConfigChangesWithoutInvalidation() {
            Order peer = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).placedAt(1_000L).coopPeer("Mate").build();
            screenFixture.bindRenderedOrder(ORDER_SLOT, peer);
            screenFixture.resetLookupCounts();

            assertEquals(Optional.of(COOP_COLOR), modifier.borderColor(stack, slot));
            assertTrue(modifier.backgroundColor(stack, slot).isEmpty());

            config.setOrderCoopHighlightColor(ALT_COOP_COLOR)
                    .setOrderCoopHighlightStyle(SlotHighlight.HighlightStyle.FOREGROUND);

            assertEquals(Optional.of(ALT_COOP_COLOR), modifier.highlightColor(stack, slot));
            assertEquals(Optional.of(ALT_COOP_COLOR), modifier.foregroundColor(stack, slot));
            assertTrue(modifier.borderColor(stack, slot).isEmpty());
            assertTrue(modifier.backgroundColor(stack, slot).isEmpty());
            assertEquals(1, screenFixture.orderLookupCount());
        }
    }

    @Nested
    @DisplayName("StackStateCache deduplication and invalidation")
    class StackStateCacheDeduplicationAndInvalidation {
        @Test
        @DisplayName("caches positive, SelfInCoop negative, and unmapped negative resolutions to one lookup each")
        void deduplicatesPositiveAndNegativeLookups() {
            Order peer = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).placedAt(1_000L).coopPeer("Mate").build();
            Order selfInCoop = OrderFixtures.sell("DIAMOND").price(20.0).amount(32).placedAt(1_000L).selfInCoop().build();
            ItemStack unmappedStack = ItemInfoFixtures.itemStack("Glass");
            container.put(12, unmappedStack);
            screen = container.asContainerScreen();
            context = screenFixture.setCurrentScreen(screen, BazaarScreenType.ORDERS_PAGE);
            Slot peerSlot = container.slot(screen, ORDER_SLOT);
            Slot selfSlot = container.slot(screen, SECOND_SLOT);
            Slot unmappedSlot = container.slot(screen, 12);

            screenFixture.bindRenderedOrders(Map.of(ORDER_SLOT, peer, SECOND_SLOT, selfInCoop));
            screenFixture.resetLookupCounts();

            assertTrue(modifier.appliesTo(stack, peerSlot, context));
            assertEquals(Optional.of(COOP_COLOR), modifier.highlightColor(stack, peerSlot));
            assertEquals(Optional.of(COOP_COLOR), modifier.borderColor(stack, peerSlot));
            assertTrue(modifier.backgroundColor(stack, peerSlot).isEmpty());
            assertTrue(modifier.foregroundColor(stack, peerSlot).isEmpty());
            assertEquals(1, screenFixture.orderLookupCount());

            assertFalse(modifier.appliesTo(secondStack, selfSlot, context));
            assertTrue(modifier.highlightColor(secondStack, selfSlot).isEmpty());
            assertEquals(2, screenFixture.orderLookupCount());

            assertFalse(modifier.appliesTo(unmappedStack, unmappedSlot, context));
            assertTrue(modifier.highlightColor(unmappedStack, unmappedSlot).isEmpty());
            assertEquals(3, screenFixture.orderLookupCount());
        }

        @Test
        @DisplayName("invalidates when RenderedOrdersAPI.update replaces attribution at the same slot")
        void invalidatesOnUpdate() {
            Order selfInCoop = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).placedAt(1_000L).selfInCoop().build();
            Order peer = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).placedAt(1_000L).coopPeer("Mate").build();

            screenFixture.bindRenderedOrder(ORDER_SLOT, selfInCoop);
            assertFalse(modifier.appliesTo(stack, slot, context));

            screenFixture.bindRenderedOrder(ORDER_SLOT, peer);
            assertTrue(modifier.appliesTo(stack, slot, context));
            assertEquals(Optional.of(COOP_COLOR), modifier.highlightColor(stack, slot));

            screenFixture.bindRenderedOrder(ORDER_SLOT, selfInCoop);
            assertFalse(modifier.appliesTo(stack, slot, context));
        }

        @Test
        @DisplayName("invalidates on projectRemoval when a co-op peer order shifts into the freed slot")
        void invalidatesOnProjectRemovalSlotShift() {
            Order selfEarlier = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).slot(ORDER_SLOT).placedAt(1_000L).selfInCoop().build();
            Order peerLater = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).slot(SECOND_SLOT).placedAt(2_000L).coopPeer("Mate").build();

            screenFixture.bindRenderedOrders(Map.of(ORDER_SLOT, selfEarlier, SECOND_SLOT, peerLater));
            assertFalse(modifier.appliesTo(stack, slot, context));

            RenderedOrdersAPI.projectRemoval(profileSession.requireActiveProfile(), selfEarlier.id());
            assertEquals(Optional.of(peerLater.id()), RenderedOrdersAPI.get(ORDER_SLOT).map(Order::id));
            assertTrue(modifier.appliesTo(stack, slot, context));
            assertEquals(Optional.of(COOP_COLOR), modifier.highlightColor(stack, slot));
        }

        @Test
        @DisplayName("falls back to live storage while closed and refreshes when FrozenPage seals")
        void fallsBackToLiveStorageAndUpdatesWhenSealed() {
            screenFixture.clearFrozenOrders();
            assertFalse(RenderedOrdersAPI.isOpen());

            Order peer = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).slot(ORDER_SLOT).placedAt(1_000L).coopPeer("Mate").build();
            orderStore.seed(profileSession.requireActiveProfile(), peer);

            assertTrue(modifier.appliesTo(stack, slot, context));
            assertEquals(Optional.of(COOP_COLOR), modifier.highlightColor(stack, slot));

            Order selfInCoop = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).slot(ORDER_SLOT).placedAt(1_000L).selfInCoop().build();
            screenFixture.bindRenderedOrder(ORDER_SLOT, selfInCoop);
            assertTrue(RenderedOrdersAPI.isOpen());
            assertFalse(modifier.appliesTo(stack, slot, context));
        }
    }

    @Nested
    @DisplayName("Pipeline composition with OrderStatusHighlight")
    class PipelineCompositionWithOrderStatusHighlight {
        @Test
        @DisplayName("composes orthogonal BORDER and BACKGROUND channels alongside status lore by default")
        void composesOrthogonalChannelsAndStatusLore() {
            eventBus.register(new ItemModifiers());
            OrderStatusHighlight statusHighlight = new OrderStatusHighlight();
            modifierRegistry.setStaticModifiers(statusHighlight);
            modifierRegistry.registerDynamic(modifier);

            Order filledPeer = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).fill(64)
                    .status(new OrderStatus.Filled(2_000L)).placedAt(1_000L).lastUpdatedAt(2_000L).coopPeer("Mate").build();
            screenFixture.bindRenderedOrder(ORDER_SLOT, filledPeer);

            ItemModifiers.tryModify(stack, AbstractItemModifier.ModifierSource.CONTAINER, context, slot);
            var recorded = visualItems.replacement(stack).orElseThrow();
            assertEquals(COOP_COLOR, recorded.builder().getBorderColor());
            assertEquals(SETTLED_COLOR, recorded.builder().getBackgroundColor());

            List<Component> tooltip = new ArrayList<>(List.of(Component.literal("SELL Mithril"), Component.literal("Body")));
            eventBus.post(new ItemTooltipEvent(recorded.visual(), tooltip));
            assertTrue(tooltip.stream().anyMatch(line -> line.getString().equals("FILLED")));
        }

        @Test
        @DisplayName("gives Priority.HIGH OrderCoopHighlight first-wins on shared channel while preserving status lore and SelfInCoop styling")
        void prioritizesCoopHighlightOnSharedChannelWithoutAffectingSelfOrLore() {
            eventBus.register(new ItemModifiers());
            OrderStatusHighlight statusHighlight = new OrderStatusHighlight();
            // Register OrderStatusHighlight as static and OrderCoopHighlight dynamically to exercise priority sorting.
            modifierRegistry.setStaticModifiers(statusHighlight);
            modifierRegistry.registerDynamic(modifier);

            config.setOrderCoopHighlightStyle(SlotHighlight.HighlightStyle.BACKGROUND)
                    .setOrderStatusHighlightStyle(SlotHighlight.HighlightStyle.BACKGROUND);

            Order filledPeer = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).fill(64)
                    .status(new OrderStatus.Filled(2_000L)).placedAt(1_000L).lastUpdatedAt(2_000L).coopPeer("Mate").build();
            Order filledSelfInCoop = OrderFixtures.sell("DIAMOND").price(20.0).amount(32).fill(32)
                    .status(new OrderStatus.Filled(2_000L)).placedAt(1_000L).lastUpdatedAt(2_000L).selfInCoop().build();

            Inventory playerInventory = StubContainer.stubPlayerInventory();
            LocalPlayer player = mock(LocalPlayer.class, Mockito.withSettings().stubOnly());
            when(player.getInventory()).thenReturn(playerInventory);
            profileSession.setLocalPlayer(player);

            screen = container.asContainerScreen(playerInventory);
            context = screenFixture.setCurrentScreen(screen, BazaarScreenType.ORDERS_PAGE);
            slot = container.slot(screen, ORDER_SLOT);
            secondSlot = container.slot(screen, SECOND_SLOT);
            screenFixture.bindRenderedOrders(Map.of(ORDER_SLOT, filledPeer, SECOND_SLOT, filledSelfInCoop));

            ItemModifiers.tryModify(stack, AbstractItemModifier.ModifierSource.CONTAINER, context, slot);
            ItemModifiers.tryModify(secondStack, AbstractItemModifier.ModifierSource.CONTAINER, context, secondSlot);

            var peerReplacement = visualItems.replacement(stack).orElseThrow();
            var selfReplacement = visualItems.replacement(secondStack).orElseThrow();
            assertEquals(COOP_COLOR, peerReplacement.builder().getBackgroundColor());
            assertEquals(SETTLED_COLOR, selfReplacement.builder().getBackgroundColor());

            List<Component> peerTooltip = new ArrayList<>(List.of(Component.literal("SELL Mithril"), Component.literal("Body")));
            eventBus.post(new ItemTooltipEvent(peerReplacement.visual(), peerTooltip));
            assertTrue(peerTooltip.stream().anyMatch(line -> line.getString().equals("FILLED")));
        }
    }

    @Nested
    @DisplayName("Constraints and null-slot guards")
    class ConstraintsAndNullSlotGuards {
        @Test
        @DisplayName("respects config toggle, HIGH priority, CONTAINER source, and null/empty guards")
        void respectsTogglePrioritySourceAndNullGuards() {
            assertTrue(modifier.isEnabled());
            config.setOrderCoopHighlightEnabled(false);
            assertFalse(modifier.isEnabled());

            assertEquals(Priority.HIGH, modifier.getPriority());
            assertEquals(EnumSet.of(AbstractItemModifier.ModifierSource.CONTAINER), modifier.getModifierSources());

            Order peer = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).placedAt(1_000L).coopPeer("Mate").build();
            screenFixture.bindRenderedOrder(ORDER_SLOT, peer);
            screenFixture.resetLookupCounts();

            assertFalse(modifier.appliesTo(stack, null, context));
            assertTrue(modifier.highlightColor(stack, null).isEmpty());
            assertFalse(modifier.appliesTo(ItemStack.EMPTY, slot, context));
            assertTrue(modifier.highlightColor(ItemStack.EMPTY, slot).isEmpty());
            assertEquals(0, screenFixture.orderLookupCount());
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(BazaarScreenType.class)
        @DisplayName("matches only ORDERS_PAGE")
        void matchesOnlyOrdersPage(BazaarScreenType screenType) {
            Screen dummy = mock(Screen.class, Mockito.withSettings().stubOnly());
            assertEquals(
                    screenType == BazaarScreenType.ORDERS_PAGE,
                    modifier.screenConstraints().matches(new ScreenContext(dummy, screenType)));
        }

        @Test
        @DisplayName("appends collapsed and Alt-expanded debug tooltips when tooltips/order_status is enabled")
        void appendsDebugTooltipForCoopHighlight() {
            Order peer = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).placedAt(1_000L).coopPeer("Mate").build();
            Order selfInCoop = OrderFixtures.sell("DIAMOND").price(20.0).amount(32).placedAt(1_000L).selfInCoop().build();
            screenFixture.bindRenderedOrders(Map.of(ORDER_SLOT, peer, SECOND_SLOT, selfInCoop));

            assertFalse(modifier.isDebugEnabled());
            assertTrue(modifier.appliesToDebug(stack, slot, context));
            assertFalse(modifier.appliesToDebug(stack, null, context));

            debugTooltip.setOrderStatusDebugEnabled(true).setAltDown(false);
            assertTrue(modifier.isDebugEnabled());

            List<Component> collapsed = new ArrayList<>(List.of(Component.literal("SELL Mithril")));
            modifier.appendDebugTooltip(stack, collapsed, slot, context);
            String collapsedText = String.join("\n", collapsed.stream().map(Component::getString).toList());
            assertTrue(collapsedText.contains("Co-op Highlight: peer"), collapsedText);
            assertFalse(collapsedText.contains("Attrib:"), collapsedText);

            debugTooltip.setAltDown(true);
            List<Component> expanded = new ArrayList<>(List.of(Component.literal("SELL Diamond")));
            modifier.appendDebugTooltip(secondStack, expanded, secondSlot, context);
            String expandedText = String.join("\n", expanded.stream().map(Component::getString).toList());
            assertTrue(expandedText.contains("Co-op Highlight: clear"), expandedText);
            assertTrue(expandedText.contains("Attrib:"), expandedText);
            assertTrue(expandedText.contains("Style: BORDER"), expandedText);
            assertEquals("SELL Diamond", expanded.getFirst().getString());
        }
    }
}
