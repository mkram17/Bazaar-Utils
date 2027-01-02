package com.github.mkram17.bazaarutils.features.gui.inventory.highlights;

import com.github.mkram17.bazaarutils.data.RenderedOrdersAPI;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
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
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.VisualItemFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderSlotPosition;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import com.github.mkram17.bazaarutils.utils.minecraft.item.SlotHighlight;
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
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mockito;
import tech.thatgravyboat.skyblockapi.api.events.screen.ItemTooltipEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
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

    @org.junit.jupiter.api.Order(7)
    @RegisterExtension
    final InventoryConfigFixture config = InventoryConfigFixture.extension();

    @org.junit.jupiter.api.Order(8)
    @RegisterExtension
    final VisualItemFixture visualItems = VisualItemFixture.extension();

    @org.junit.jupiter.api.Order(9)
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
                    testCase.expectedHighlighted() ? OptionalInt.of(COOP_COLOR) : OptionalInt.empty(),
                    modifier.highlightColor(stack, slot));
        }

        static Stream<AttributionCase> attributionCases() {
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
    @DisplayName("Live highlight config updates")
    class LiveHighlightConfigUpdates {
        @Test
        @DisplayName("reflects live color and style config edits without needing a generation bump")
        void reflectsLiveConfigChangesWithoutInvalidation() {
            Order peer = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).placedAt(1_000L).coopPeer("Mate").build();
            screenFixture.bindRenderedOrder(ORDER_SLOT, peer);
            screenFixture.resetLookupCounts();

            assertEquals(OptionalInt.of(COOP_COLOR), modifier.borderColor(stack, slot));
            assertTrue(modifier.backgroundColor(stack, slot).isEmpty());

            config.setOrderCoopHighlightColor(ALT_COOP_COLOR)
                    .setOrderCoopHighlightStyle(SlotHighlight.HighlightStyle.FOREGROUND);

            assertEquals(OptionalInt.of(ALT_COOP_COLOR), modifier.highlightColor(stack, slot));
            assertEquals(OptionalInt.of(ALT_COOP_COLOR), modifier.foregroundColor(stack, slot));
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
            assertEquals(OptionalInt.of(COOP_COLOR), modifier.highlightColor(stack, peerSlot));
            assertEquals(OptionalInt.of(COOP_COLOR), modifier.borderColor(stack, peerSlot));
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
            assertEquals(OptionalInt.of(COOP_COLOR), modifier.highlightColor(stack, slot));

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
            Order shifted = RenderedOrdersAPI.get(ORDER_SLOT);
            assertNotNull(shifted);
            assertEquals(peerLater.id(), shifted.id());
            assertTrue(modifier.appliesTo(stack, slot, context));
            assertEquals(OptionalInt.of(COOP_COLOR), modifier.highlightColor(stack, slot));
        }

        @Test
        @DisplayName("falls back to live storage while closed and refreshes when FrozenPage seals")
        void fallsBackToLiveStorageAndUpdatesWhenSealed() {
            screenFixture.clearFrozenOrders();
            assertFalse(RenderedOrdersAPI.isOpen());

            Order peer = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).slot(ORDER_SLOT).placedAt(1_000L).coopPeer("Mate").build();
            orderStore.seed(profileSession.requireActiveProfile(), peer);

            assertTrue(modifier.appliesTo(stack, slot, context));
            assertEquals(OptionalInt.of(COOP_COLOR), modifier.highlightColor(stack, slot));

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
        @DisplayName("gives Priority.HIGH OrderCoopHighlight first-wins on shared channel while preserving status lore and SelfInCoop styling")
        void prioritizesCoopHighlightOnSharedChannelWithoutAffectingSelfOrLore() {
            eventBus.register(new ItemModifiers(List.of(), List.of()));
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

            ItemModifiers.tryModify(stack, SlotZone.TOP_CONTAINER, context, slot);
            ItemModifiers.tryModify(secondStack, SlotZone.TOP_CONTAINER, context, secondSlot);

            var peerReplacement = visualItems.replacement(stack).orElseThrow();
            var selfReplacement = visualItems.replacement(secondStack).orElseThrow();
            assertEquals(COOP_COLOR, peerReplacement.builder().getBackgroundColor());
            assertEquals(SETTLED_COLOR, selfReplacement.builder().getBackgroundColor());

            List<Component> peerTooltip = new ArrayList<>(List.of(Component.literal("SELL Mithril"), Component.literal("Body")));
            eventBus.post(new ItemTooltipEvent(peerReplacement.visual(), peerTooltip));
            assertTrue(peerTooltip.stream().anyMatch(line -> line.getString().equals("FILLED")));
        }

        @Test
        @DisplayName("refreshes the shifted peer slot visual on terminal UserOrderEvent.Claimed")
        void refreshesShiftedPeerVisualOnClaimedEvent() {
            eventBus.register(new RenderedOrdersAPI());
            eventBus.register(modifier);
            eventBus.register(new ItemModifiers(List.of(), List.of()));
            modifierRegistry.setStaticModifiers(modifier);

            Order selfEarlier = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).slot(ORDER_SLOT).placedAt(1_000L).selfInCoop().build();
            Order peerLater = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).slot(SECOND_SLOT).placedAt(2_000L).coopPeer("Mate").build();
            screenFixture.bindRenderedOrders(Map.of(ORDER_SLOT, selfEarlier, SECOND_SLOT, peerLater));

            ItemModifiers.tryModify(stack, SlotZone.TOP_CONTAINER, context, slot);
            assertTrue(visualItems.replacement(stack).isEmpty());

            Order claimedSelf = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).fill(64).claimed(64)
                    .slot(OrderSlotPosition.Terminal.INSTANCE)
                    .status(new OrderStatus.Claimed(3_000L))
                    .placedAt(1_000L).lastUpdatedAt(3_000L).selfInCoop().build()
                    .withId(selfEarlier.id());
            eventBus.post(new UserOrderEvent.Claimed(claimedSelf, 64, profileSession.requireActiveProfile()));

            assertEquals(COOP_COLOR, visualItems.replacement(stack).orElseThrow().builder().getBorderColor());
        }

        @Test
        @DisplayName("ignores non-terminal UserOrderEvent.Claimed without shifting peer visual")
        void ignoresNonTerminalClaimedEvent() {
            eventBus.register(new RenderedOrdersAPI());
            eventBus.register(modifier);
            eventBus.register(new ItemModifiers(List.of(), List.of()));
            modifierRegistry.setStaticModifiers(modifier);

            Order selfEarlier = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).slot(ORDER_SLOT).placedAt(1_000L).selfInCoop().build();
            Order peerLater = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).slot(SECOND_SLOT).placedAt(2_000L).coopPeer("Mate").build();
            screenFixture.bindRenderedOrders(Map.of(ORDER_SLOT, selfEarlier, SECOND_SLOT, peerLater));

            ItemModifiers.tryModify(stack, SlotZone.TOP_CONTAINER, context, slot);
            assertTrue(visualItems.replacement(stack).isEmpty());

            Order partialClaim = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).fill(32).claimed(16)
                    .slot(ORDER_SLOT)
                    .status(new OrderStatus.Partial(1_000L, 2_000L))
                    .placedAt(1_000L).lastUpdatedAt(2_000L).selfInCoop().build()
                    .withId(selfEarlier.id());
            eventBus.post(new UserOrderEvent.Claimed(partialClaim, 16, profileSession.requireActiveProfile()));

            assertTrue(visualItems.replacement(stack).isEmpty());
        }
    }

    @Nested
    @DisplayName("Constraints and null-slot guards")
    class ConstraintsAndNullSlotGuards {
        @Test
        @DisplayName("guards null slots and empty stacks without performing order lookups")
        void guardsNullSlotAndEmptyStackWithoutOrderLookups() {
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
    }
}
