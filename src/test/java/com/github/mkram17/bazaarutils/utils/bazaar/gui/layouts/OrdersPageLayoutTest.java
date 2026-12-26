package com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.utils.bazaar.components.PageOrderParser;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OrdersPageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderSlotPosition;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrdersPageGrid;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerInteraction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.InteractionSource;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("OrdersPageLayout")
class OrdersPageLayoutTest {
    private static final Set<Integer> EXPECTED_CONTENT_SLOTS = Set.of(
            10, 11, 12, 13, 14, 15, 16,
            19, 20, 21, 22, 23, 24, 25,
            28, 29, 30, 31, 32, 33, 34,
            37, 38, 39, 40, 41, 42, 43
    );

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Grid geometry")
    class GridGeometry {
        @ParameterizedTest(name = "logical {0} -> screen slot {1}")
        @DisplayName("maps logical rank to 54-slot screen index")
        @CsvSource({
                "0, 10",
                "6, 16",
                "7, 19",
                "13, 25",
                "14, 28",
                "20, 34",
                "21, 37",
                "27, 43"
        })
        void mapsLogicalRankToFiftyFourSlotScreenIndex(int logicalPos, int expectedScreenSlot) {
            assertEquals(expectedScreenSlot, OrdersPageGrid.toScreenSlot(logicalPos));
        }

        @Test
        @DisplayName("identifies all 28 order slots and excludes borders and out-of-bounds")
        void identifiesOrderSlotsAndExcludesBordersAndOutOfBounds() {
            for (int slot = -1; slot <= 54; slot++) {
                boolean expected = EXPECTED_CONTENT_SLOTS.contains(slot);
                assertEquals(expected, OrdersPageLayout.isOrderSlot(slot, 54), "slot=" + slot);
            }
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Side capacity and exhaustiveness")
    class SideCapacityAndExhaustiveness {
        @ParameterizedTest(name = "{0} with {1} opposite orders -> capacity {2}")
        @DisplayName("reserves at least one row per side across all opposite-side counts")
        @CsvSource({
                "BUY, 0, 21",
                "BUY, 6, 21",
                "BUY, 7, 21",
                "BUY, 8, 14",
                "BUY, 13, 14",
                "BUY, 14, 14",
                "BUY, 15, 7",
                "BUY, 20, 7",
                "BUY, 21, 7",
                "BUY, 22, 7",
                "BUY, 28, 7",
                "SELL, 0, 21",
                "SELL, 6, 21",
                "SELL, 7, 21",
                "SELL, 8, 21",
                "SELL, 13, 21",
                "SELL, 14, 21",
                "SELL, 15, 21",
                "SELL, 20, 21",
                "SELL, 21, 21",
                "SELL, 22, 21",
                "SELL, 28, 21"
        })
        void reservesAtLeastOneRowPerSideAcrossAllOtherSideCounts(
                TransactionType.Side side, int otherSideCount, int expectedCapacity
        ) {
            assertEquals(expectedCapacity, OrdersPageGrid.sideCapacity(side, otherSideCount));
            assertTrue(OrdersPageGrid.isSideExhaustive(side, expectedCapacity - 1, otherSideCount));
            assertFalse(OrdersPageGrid.isSideExhaustive(side, expectedCapacity, otherSideCount));
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Row reservation, sorting, and unknown slots")
    class RowReservationSortingAndUnknown {
        @ParameterizedTest(name = "{0} sell offers -> first buy slot {1}")
        @DisplayName("shifts buy starting row based on sell offer count")
        @CsvSource({
                "0, 19",
                "1, 19",
                "7, 19",
                "8, 28",
                "14, 28",
                "15, 37",
                "21, 37"
        })
        void shiftsBuyStartingRowBasedOnSellOfferCount(int sellCount, int expectedFirstBuySlot) {
            List<Order> active = new ArrayList<>();
            for (int index = 0; index < sellCount; index++) {
                active.add(OrderFixtures.sellOrder("ENCHANTED_COAL", 10.0, 64, 1_000L + index));
            }
            Order buy = OrderFixtures.buyOrder("BOOSTER_COOKIE", 100.0, 1, 2_000L);
            active.add(buy);

            List<Order> reindexed = OrdersPageGrid.reindexActive(active);
            Order reindexedBuy = Order.findById(reindexed, buy.id()).orElseThrow();
            assertEquals(new OrderSlotPosition.OnScreen(expectedFirstBuySlot), reindexedBuy.slotPosition());
            assertEquals(
                    reindexedBuy.slotPosition(),
                    OrdersPageGrid.computeScreenSlot(
                            buy.productId(), TransactionType.BUY_ORDER, buy.price(),
                            buy.placedAt(), buy.isFilled(), active.subList(0, sellCount)));
        }

        @Test
        @DisplayName("overflows 22nd sell off-screen while keeping buy visible at slot 37")
        void overflowsTwentySecondSellOffScreenWhileKeepingBuyVisible() {
            List<Order> active = new ArrayList<>();
            for (int index = 0; index < 22; index++) {
                active.add(OrderFixtures.sellOrder("ENCHANTED_COAL", 10.0, 64, 1_000L + index));
            }
            Order lastSell = active.get(21);
            Order buy = OrderFixtures.buyOrder("BOOSTER_COOKIE", 100.0, 1, 5_000L);
            active.add(buy);

            List<Order> reindexed = OrdersPageGrid.reindexActive(active);
            assertEquals(new OrderSlotPosition.OffScreen(21), Order.findById(reindexed, lastSell.id()).orElseThrow().slotPosition());
            assertEquals(new OrderSlotPosition.OnScreen(37), Order.findById(reindexed, buy.id()).orElseThrow().slotPosition());
        }

        @Test
        @DisplayName("places sells before buys and sorts buys by descending price")
        void sortsSellsBeforeBuysAndBuysByDescendingPrice() {
            Order sellLowerEarlier = OrderFixtures.sellOrder("MITHRIL", 50.0, 64, 100L);
            Order sellHigherLater = OrderFixtures.sellOrder("MITHRIL", 200.0, 64, 200L);
            Order sellFilled = OrderFixtures.sell("MITHRIL").price(300.0).amount(64).placedAt(300L).filledAt(400L).build();

            Order buyLow = OrderFixtures.buyOrder("ALPHA_ITEM", 100.0, 64, 50L);
            Order buyHigh = OrderFixtures.buyOrder("ALPHA_ITEM", 150.0, 64, 250L);
            Order buyHighFilled = OrderFixtures.buy("ALPHA_ITEM").price(150.0).amount(64).placedAt(300L).filledAt(400L).build();

            List<Order> sorted = Stream.of(buyLow, sellHigherLater, buyHigh, sellLowerEarlier, buyHighFilled, sellFilled)
                    .sorted(OrdersPageGrid.BY_DISPLAY_ORDER)
                    .toList();

            assertEquals(
                    List.of(sellFilled.id(), sellLowerEarlier.id(), sellHigherLater.id(),
                            buyHighFilled.id(), buyHigh.id(), buyLow.id()),
                    sorted.stream().map(Order::id).toList());
        }

        @Test
        @DisplayName("breaks equal-key sell ties by placement time then UUID")
        void breaksEqualKeySellTiesByPlacedAtThenUuid() {
            UUID lowId = UUID.fromString("00000000-0000-0000-0000-000000000001");
            UUID highId = UUID.fromString("00000000-0000-0000-0000-000000000002");
            Order firstByUuid = OrderFixtures.sellOrder("MITHRIL", 250.0, 64, 500L).withId(lowId);
            Order secondByUuid = OrderFixtures.sellOrder("MITHRIL", 100.0, 64, 500L).withId(highId);

            List<Order> reindexed = OrdersPageGrid.reindexActive(List.of(secondByUuid, firstByUuid));
            assertEquals(
                    new OrderSlotPosition.OnScreen(10),
                    Order.findById(reindexed, firstByUuid.id()).orElseThrow().slotPosition());
            assertEquals(
                    new OrderSlotPosition.OnScreen(11),
                    Order.findById(reindexed, secondByUuid.id()).orElseThrow().slotPosition());
        }

        @Test
        @DisplayName("preserves terminal and unknown-price orders without shifting rows")
        void preservesTerminalAndUnknownPricePositionsWithoutRowShift() {
            Order unknownSell = OrderFixtures.sell("ENCHANTED_COAL").unknownPrice().unknownSlot().amount(64).placedAt(100L).filledAt(100L).build();
            Order terminalClaimed = OrderFixtures.buy("ENCHANTED_COAL")
                    .price(10.0)
                    .amount(64)
                    .fill(64)
                    .claimed(64)
                    .slot(OrderSlotPosition.Terminal.INSTANCE)
                    .status(new OrderStatus.Claimed(200L))
                    .placedAt(100L)
                    .lastUpdatedAt(200L)
                    .build();
            Order liveBuy = OrderFixtures.buyOrder("MITHRIL", 12.0, 64, 150L);

            List<Order> reindexed = OrdersPageGrid.reindexActive(List.of(unknownSell, terminalClaimed, liveBuy));

            assertEquals(
                    OrderSlotPosition.Unknown.INSTANCE,
                    Order.findById(reindexed, unknownSell.id()).orElseThrow().slotPosition());
            assertEquals(
                    OrderSlotPosition.Terminal.INSTANCE,
                    Order.findById(reindexed, terminalClaimed.id()).orElseThrow().slotPosition());
            assertEquals(
                    new OrderSlotPosition.OnScreen(19),
                    Order.findById(reindexed, liveBuy.id()).orElseThrow().slotPosition());
            assertEquals(28, OrdersPageGrid.logicalPositionOf(unknownSell, List.of(unknownSell, liveBuy)));
            assertEquals(OrderSlotPosition.Unknown.INSTANCE, OrdersPageGrid.demoteOffScreen(unknownSell, List.of(liveBuy)).slotPosition());
            assertEquals(OrderSlotPosition.Terminal.INSTANCE, OrdersPageGrid.demoteOffScreen(terminalClaimed, List.of(liveBuy)).slotPosition());
            assertEquals(new OrderSlotPosition.OffScreen(7), OrdersPageGrid.demoteOffScreen(liveBuy, List.of(liveBuy)).slotPosition());
            assertEquals(new OrderSlotPosition.OffScreen(28), OrdersPageGrid.demoteOffScreen(liveBuy).slotPosition());
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Render scope boundaries")
    class RenderScopeBoundaries {
        @Test
        @DisplayName("behaves conservatively for None and Full visibility and capacity")
        void noneAndFullScopesBehaveConservativelyForVisibilityAndCapacity() {
            Order anchored = OrderFixtures.buyOrder("MITHRIL", 10.0, 64, 100L);
            Order unknownPrice = OrderFixtures.buy("MITHRIL").unknownPrice().unknownSlot().amount(64).placedAt(100L).filledAt(100L).build();

            assertFalse(OrdersPageGrid.RenderScope.None.INSTANCE.contains(anchored));
            assertTrue(OrdersPageGrid.RenderScope.None.INSTANCE.mayBePresent(anchored));
            assertFalse(OrdersPageGrid.RenderScope.None.INSTANCE.mayBePresent(unknownPrice));
            assertFalse(OrdersPageGrid.RenderScope.None.INSTANCE.isBeyondCapacity("MITHRIL", 10.0, false));

            assertTrue(OrdersPageGrid.RenderScope.Full.INSTANCE.contains(anchored));
            assertTrue(OrdersPageGrid.RenderScope.Full.INSTANCE.mayBePresent(anchored));
            assertFalse(OrdersPageGrid.RenderScope.Full.INSTANCE.isBeyondCapacity("MITHRIL", 10.0, false));

            assertSame(
                    OrdersPageGrid.RenderScope.None.INSTANCE,
                    OrdersPageGrid.RenderScope.of(TransactionType.Side.BUY, false, List.of(anchored), 0));
            assertSame(
                    OrdersPageGrid.RenderScope.Full.INSTANCE,
                    OrdersPageGrid.RenderScope.of(TransactionType.Side.BUY, true, List.of(anchored), 0));
        }

        @Test
        @DisplayName("enforces strict containment and inclusive horizon for buy UpTo scope")
        void buyUpToScopeEnforcesStrictContainsAndInclusiveHorizon() {
            List<Order> visibleBuys = new ArrayList<>();
            for (int index = 0; index < 7; index++) {
                visibleBuys.add(OrderFixtures.buyOrder("MITHRIL", 100.0 - index, 64, 100L + index));
            }

            OrdersPageGrid.RenderScope scope = OrdersPageGrid.RenderScope.of(
                    TransactionType.Side.BUY, true, visibleBuys, 15);
            assertInstanceOf(OrdersPageGrid.RenderScope.UpTo.class, scope);

            Order strictlyBefore = OrderFixtures.buyOrder("MITHRIL", 95.0, 64, 200L);
            Order horizonTie = OrderFixtures.buyOrder("MITHRIL", 94.0, 64, 200L);
            Order strictlyPast = OrderFixtures.buyOrder("MITHRIL", 93.0, 64, 200L);

            assertTrue(scope.contains(strictlyBefore));
            assertTrue(scope.mayBePresent(strictlyBefore));
            assertFalse(scope.isBeyondCapacity("MITHRIL", 95.0, false));

            assertFalse(scope.contains(horizonTie));
            assertTrue(scope.mayBePresent(horizonTie));
            assertTrue(scope.isBeyondCapacity("MITHRIL", 94.0, false));

            assertFalse(scope.contains(strictlyPast));
            assertFalse(scope.mayBePresent(strictlyPast));
            assertTrue(scope.isBeyondCapacity("MITHRIL", 93.0, false));
        }

        @Test
        @DisplayName("ignores price differences within same product and fill state for sell UpTo scope")
        void sellUpToScopeIgnoresPriceDifferencesWithinSameProductAndFillFlag() {
            List<Order> visibleSells = new ArrayList<>();
            for (int index = 0; index < 21; index++) {
                visibleSells.add(OrderFixtures.sellOrder("MITHRIL", 100.0 + index, 64, 100L + index));
            }

            OrdersPageGrid.RenderScope scope = OrdersPageGrid.RenderScope.of(
                    TransactionType.Side.SELL, true, visibleSells, 0);
            var upTo = assertInstanceOf(OrdersPageGrid.RenderScope.UpTo.class, scope);

            Order higherPriceSameProductOpen = OrderFixtures.sellOrder("MITHRIL", 999.0, 64, 500L);
            Order lowerPriceSameProductOpen = OrderFixtures.sellOrder("MITHRIL", 1.0, 64, 500L);
            Order filledSameProduct = OrderFixtures.sell("MITHRIL").price(1.0).amount(64).placedAt(500L).filledAt(600L).build();

            assertEquals(0, new OrdersPageGrid.RenderScope.UpTo(
                    TransactionType.Side.SELL, "MITHRIL", 1.0, false).compareTo(upTo));
            assertFalse(scope.contains(higherPriceSameProductOpen));
            assertFalse(scope.contains(lowerPriceSameProductOpen));
            assertTrue(scope.mayBePresent(lowerPriceSameProductOpen));
            assertTrue(scope.isBeyondCapacity("MITHRIL", 1.0, false));

            assertTrue(scope.contains(filledSameProduct));
            assertFalse(scope.isBeyondCapacity("MITHRIL", 999.0, true));
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Click classification and sack claimability")
    class ClickClassificationAndSackClaimable {
        @ParameterizedTest(name = "{0}")
        @MethodSource("clickCases")
        @DisplayName("classifies order clicks")
        void classifiesOrderClicks(ClickCase testCase) {
            ItemStack stack = testCase.emptyStack()
                    ? ItemStack.EMPTY
                    : (testCase.toSacks()
                            ? ItemInfoFixtures.itemStack(
                                    "BUY Enchanted Mithril",
                                    "§7You have §a64 items §7to claim!",
                                    "§bShift Left-click to claim into Sacks!")
                            : ItemInfoFixtures.itemStack("BUY Enchanted Mithril", "§eLeft-click to claim!"));
            var backing = testCase.zone().isPlayerInventory()
                    ? StubContainer.stubPlayerInventory(testCase.slotIndex(), stack)
                    : StubContainer.chest(6).put(testCase.slotIndex(), stack);
            Slot slot = new Slot(backing, testCase.slotIndex(), 0, 0);
            slot.index = testCase.slotIndex();
            ContainerInteraction interaction = new ContainerInteraction(
                    slot, slot.index, testCase.zone(), testCase.action(), InteractionSource.USER, testCase.doubleClickBurst());
            assertEquals(testCase.expected(), OrdersPageLayout.classifyClick(testCase.order(), interaction));
        }

        @Test
        @DisplayName("detects sack-claimable lore while ignoring formatting codes")
        void detectsSackClaimableLoreIgnoringMinecraftFormattingCodes() {
            assertFalse(PageOrderParser.isSackClaimable(ItemStack.EMPTY));

            ItemStack sackStack = ItemInfoFixtures.itemStack(
                    "BUY Enchanted Mithril",
                    "§7You have §a64 items §7to claim!",
                    "§eLeft-click to claim!",
                    "§bShift Left-click to claim into Sacks!");
            assertTrue(PageOrderParser.isSackClaimable(sackStack));

            ItemStack regularClaimStack = ItemInfoFixtures.itemStack(
                    "BUY Enchanted Mithril",
                    "§7You have §a64 items §7to claim!",
                    "§eLeft-click to claim!");
            assertFalse(PageOrderParser.isSackClaimable(regularClaimStack));
        }

        Stream<ClickCase> clickCases() {
            Order offScreenBuy = OrderFixtures.withSlot(
                    OrderFixtures.buy("MITHRIL").price(10.0).amount(64).placedAt(1L).filledAt(2L).build(),
                    new OrderSlotPosition.OffScreen(21));
            Order openBuy = OrderFixtures.buyOrder("MITHRIL", 10.0, 64, 1L);
            Order filledBuy = OrderFixtures.buy("MITHRIL").price(10.0).amount(64).placedAt(1L).filledAt(2L).build();
            Order partialBuy = OrderFixtures.buy("MITHRIL").price(10.0).amount(64).partiallyFilled(32, 2L).placedAt(1L).build();
            Order filledSell = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).placedAt(1L).filledAt(2L).build();
            Order fullyClaimedVisible = OrderFixtures.buy("MITHRIL").price(10.0).amount(64).claimed(64).placedAt(1L).filledAt(2L).build();
            ContainerAction hotbar0 = new ContainerAction.Swap(new ContainerAction.SwapTarget.Hotbar(0));
            ContainerAction quickCraft = new ContainerAction.QuickCraft(
                    ContainerAction.DragPhase.CONTINUE, ContainerAction.DragMode.SPLIT_EVEN);

            return Stream.of(
                    ClickCase.of("invisible off-screen order returns null", offScreenBuy, ContainerAction.LEFT, false, null),
                    ClickCase.of("open unclaimable order left click opens options", openBuy, ContainerAction.LEFT, false, OrdersPageLayout.ClickAction.OPTIONS),
                    ClickCase.of("open unclaimable order right click opens options", openBuy, ContainerAction.RIGHT, false, OrdersPageLayout.ClickAction.OPTIONS),
                    ClickCase.of("open unclaimable order hotbar swap opens options", openBuy, hotbar0, false, OrdersPageLayout.ClickAction.OPTIONS),
                    ClickCase.of("filled visible order with zero unclaimed returns null", fullyClaimedVisible, ContainerAction.LEFT, false, null),
                    ClickCase.of("filled buy left click without sacks claims", filledBuy, ContainerAction.LEFT, false, OrdersPageLayout.ClickAction.CLAIM),
                    ClickCase.of("filled buy shift-left with sacks claims to sacks", filledBuy, ContainerAction.SHIFT_LEFT, true, OrdersPageLayout.ClickAction.CLAIM_TO_SACKS),
                    ClickCase.of("filled buy shift-left without sacks claims normally", filledBuy, ContainerAction.SHIFT_LEFT, false, OrdersPageLayout.ClickAction.CLAIM),
                    ClickCase.of("filled buy right click opens options", filledBuy, ContainerAction.RIGHT, false, OrdersPageLayout.ClickAction.OPTIONS),
                    ClickCase.of("filled buy shift-right opens options", filledBuy, ContainerAction.SHIFT_RIGHT, true, OrdersPageLayout.ClickAction.OPTIONS),
                    ClickCase.of("filled buy hotbar swap claims", filledBuy, hotbar0, false, OrdersPageLayout.ClickAction.CLAIM),
                    ClickCase.of("filled buy offhand swap claims", filledBuy, ContainerAction.SWAP_OFFHAND, false, OrdersPageLayout.ClickAction.CLAIM),
                    ClickCase.of("filled buy drop one claims", filledBuy, ContainerAction.DROP_ONE, false, OrdersPageLayout.ClickAction.CLAIM),
                    ClickCase.of("filled buy drop stack claims", filledBuy, ContainerAction.DROP_STACK, false, OrdersPageLayout.ClickAction.CLAIM),
                    ClickCase.of("partial buy left click without sacks claims", partialBuy, ContainerAction.LEFT, false, OrdersPageLayout.ClickAction.CLAIM),
                    ClickCase.of("partial buy shift-left with sacks claims to sacks", partialBuy, ContainerAction.SHIFT_LEFT, true, OrdersPageLayout.ClickAction.CLAIM_TO_SACKS),
                    ClickCase.of("partial buy right click still claims", partialBuy, ContainerAction.RIGHT, false, OrdersPageLayout.ClickAction.CLAIM),
                    ClickCase.of("claimable sell left click claims", filledSell, ContainerAction.LEFT, false, OrdersPageLayout.ClickAction.CLAIM),
                    ClickCase.of("claimable sell ignores sacks and claims normally", filledSell, ContainerAction.SHIFT_LEFT, true, OrdersPageLayout.ClickAction.CLAIM),
                    ClickCase.of("CLONE rejected", filledBuy, ContainerAction.CLONE, false, null),
                    ClickCase.of("PICKUP_ALL rejected", filledBuy, ContainerAction.PICKUP_ALL, false, null),
                    ClickCase.of("QUICK_CRAFT rejected", filledBuy, quickCraft, false, null),
                    new ClickCase("doubleClickBurst rejected", filledBuy, ContainerAction.LEFT, SlotZone.TOP_CONTAINER, 10, true, false, false, null),
                    new ClickCase("PLAYER_MAIN rejected", filledBuy, ContainerAction.LEFT, SlotZone.PLAYER_MAIN, 10, false, false, false, null),
                    new ClickCase("border slot 0 rejected", filledBuy, ContainerAction.LEFT, SlotZone.TOP_CONTAINER, 0, false, false, false, null),
                    new ClickCase("empty stack rejected", filledBuy, ContainerAction.LEFT, SlotZone.TOP_CONTAINER, 10, false, false, true, null)
            );
        }

        record ClickCase(
                String label,
                Order order,
                ContainerAction action,
                SlotZone zone,
                int slotIndex,
                boolean doubleClickBurst,
                boolean toSacks,
                boolean emptyStack,
                @Nullable OrdersPageLayout.ClickAction expected
        ) {
            @Override public String toString() { return label; }

            static ClickCase of(String label, Order order, ContainerAction action, boolean toSacks,
                                @Nullable OrdersPageLayout.ClickAction expected) {
                return new ClickCase(label, order, action, SlotZone.TOP_CONTAINER, 10, false, toSacks, false, expected);
            }
        }
    }
}
