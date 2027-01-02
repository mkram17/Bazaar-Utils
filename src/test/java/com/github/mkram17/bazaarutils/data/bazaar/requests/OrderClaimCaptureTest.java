package com.github.mkram17.bazaarutils.data.bazaar.requests;

import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderRejectionEvent;
import com.github.mkram17.bazaarutils.testsupport.assertions.OrderAssertions;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.requests.ContainerInputCase;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OrdersPageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mockito;

import java.util.List;
import java.util.OptionalInt;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@DisplayName("OrderClaimCapture — order claim, sack claim, inventory capacity, and Claim All Coins")
class OrderClaimCaptureTest extends OrderCaptureTestBase {
    private static final int ORDER_SLOT = 10;

    private Inventory playerInventory;

    @BeforeEach
    void setUp() {
        playerInventory = StubContainer.stubPlayerInventory();
        LocalPlayer localPlayer = mock(LocalPlayer.class);
        Mockito.lenient().when(localPlayer.getInventory()).thenReturn(playerInventory);
        profileSession.setLocalPlayer(localPlayer);

        eventBus.register(new OrderClaimCapture());
    }

    @Nested
    @DisplayName("Single-order click claims")
    class SingleOrderClaims {
        @Test
        @DisplayName("Claims full unclaimed volume for sell offers and ESSENCE_* buy orders without inventory lookup")
        void claimsFullUnclaimedForSellOfferAndEssenceBuyOrder() {
            Order sellOffer = OrderFixtures.sell("MITHRIL").price(12.0).amount(200).partiallyFilled(150, 2_000L).claimed(50).placedAt(1_000L).build();
            Order essenceBuy = OrderFixtures.buy("ESSENCE_WITHER").price(2500.0).amount(50).placedAt(1_000L).filledAt(2_000L).build();
            orderStore.seed(activeProfile(), sellOffer, essenceBuy);

            screenFixture.bindRenderedOrder(ORDER_SLOT, sellOffer);
            screenFixture.bindRenderedOrder(11, essenceBuy);

            StubContainer container = StubContainer.chest(4)
                    .put(ORDER_SLOT, ItemInfoFixtures.itemStack("SELL Mithril"))
                    .put(11, ItemInfoFixtures.itemStack("BUY Wither Essence"));
            ScreenContext context = openOrdersPage(container);

            eventBus.post(container.postClick(context, ORDER_SLOT));
            eventBus.post(container.postClick(context, 11));

            List<OrderRequest<?>> pending = outbox.pending(activeProfile());
            assertEquals(2, pending.size());
            OrderAssertions.assertPendingClaim(
                    pending.get(0), sellOffer, OptionalInt.of(100), OrderRequest.ClaimDestination.INVENTORY, null);
            OrderAssertions.assertPendingClaim(
                    pending.get(1), essenceBuy, OptionalInt.of(50), OrderRequest.ClaimDestination.INVENTORY, null);
        }

        @Test
        @DisplayName("Bounds physical buy claim projected amount by remaining inventory capacity")
        void boundsPhysicalBuyClaimByRemainingInventoryCapacity() {
            Order buyOrder = OrderFixtures.buy("MITHRIL").price(10.0).amount(256).partiallyFilled(128, 2_000L).placedAt(1_000L).build();
            orderStore.seed(activeProfile(), buyOrder);
            screenFixture.bindRenderedOrder(ORDER_SLOT, buyOrder);

            ItemStack slotStack = ItemInfoFixtures.itemStack("BUY Mithril");
            setFreeInventorySlots(1);

            StubContainer container = StubContainer.chest(4).put(ORDER_SLOT, slotStack);
            ScreenContext context = openOrdersPage(container);

            eventBus.post(container.postClick(context, ORDER_SLOT));

            OrderRequest.Claim claim = OrderAssertions.assertSinglePending(
                    outbox.pending(activeProfile()),
                    OrderRequest.Claim.class);
            OrderAssertions.assertPendingClaim(
                    claim, buyOrder, OptionalInt.of(64), OrderRequest.ClaimDestination.INVENTORY, null);
            assertFalse(claim.expectsRejection());
        }

        @Test
        @DisplayName("Attaches ClaimHint.NO_INVENTORY_SPACE when inventory capacity is zero")
        void attachesNoInventorySpaceHintWhenInventoryIsFull() {
            Order buyOrder = OrderFixtures.buy("MITHRIL").price(10.0).amount(256).partiallyFilled(128, 2_000L).placedAt(1_000L).build();
            orderStore.seed(activeProfile(), buyOrder);
            screenFixture.bindRenderedOrder(ORDER_SLOT, buyOrder);

            ItemStack slotStack = ItemInfoFixtures.itemStack("BUY Mithril");
            setFreeInventorySlots(0);

            StubContainer container = StubContainer.chest(4).put(ORDER_SLOT, slotStack);
            ScreenContext context = openOrdersPage(container);

            eventBus.post(container.postClick(context, ORDER_SLOT));

            OrderRequest.Claim claim = OrderAssertions.assertSinglePending(
                    outbox.pending(activeProfile()),
                    OrderRequest.Claim.class);
            OrderAssertions.assertPendingClaim(
                    claim, buyOrder, OptionalInt.of(0), OrderRequest.ClaimDestination.INVENTORY,
                    OrderRequest.ClaimHint.NO_INVENTORY_SPACE);
            assertTrue(claim.expectsRejection());
        }

        @Test
        @DisplayName("Submits SACKS claim with empty projection on shift-left-click when item advertises sacks")
        void claimsToSacksOnShiftLeftClickWhenSackClaimable() {
            Order buyOrder = OrderFixtures.buy("MITHRIL").price(10.0).amount(256).partiallyFilled(128, 2_000L).placedAt(1_000L).build();
            orderStore.seed(activeProfile(), buyOrder);
            screenFixture.bindRenderedOrder(ORDER_SLOT, buyOrder);

            ItemStack sackStack = ItemInfoFixtures.itemStack(
                    "BUY Mithril",
                    "§eShift Left-click to claim into Sacks!");
            StubContainer container = StubContainer.chest(4).put(ORDER_SLOT, sackStack);
            ScreenContext context = openOrdersPage(container);

            eventBus.post(container.postClick(context, ORDER_SLOT, ContainerAction.SHIFT_LEFT, false));

            OrderRequest.Claim claim = OrderAssertions.assertSinglePending(
                    outbox.pending(activeProfile()),
                    OrderRequest.Claim.class);
            OrderAssertions.assertPendingClaim(
                    claim, buyOrder, OptionalInt.empty(), OrderRequest.ClaimDestination.SACKS, null);
        }

        @Test
        @DisplayName("Ignores right-click OPTIONS actions and player-inventory clicks")
        void ignoresOptionsAndPlayerInventoryClicks() {
            Order filledBuy = OrderFixtures.buy("MITHRIL").price(10.0).amount(128).placedAt(1_000L).filledAt(2_000L).build();
            orderStore.seed(activeProfile(), filledBuy);
            screenFixture.bindRenderedOrder(ORDER_SLOT, filledBuy);

            StubContainer container = StubContainer.chest(4);
            ScreenContext context = openOrdersPage(container);

            eventBus.post(container.postClick(context, ORDER_SLOT, ContainerAction.RIGHT, false));
            eventBus.post(StubContainer.actionOn(playerInventory, ORDER_SLOT).context(context).click(ContainerAction.LEFT).post());

            assertTrue(outbox.pending(activeProfile()).isEmpty());
        }

        @Nested
        @DisplayName("ORDER_GRID input profile boundaries")
        class OrderGridInputBoundaries {
            @ParameterizedTest(name = "{0}")
            @MethodSource("com.github.mkram17.bazaarutils.data.bazaar.requests.OrderClaimCaptureTest#orderGridInputs")
            @DisplayName("Honors ORDER_SLOT profile and burst suppression on order claims")
            void honorsOrderSlotProfile(ContainerInputCase testCase) {
                Order sellOffer = OrderFixtures.sell("MITHRIL").price(12.0).amount(100).placedAt(1_000L).filledAt(2_000L).build();
                orderStore.seed(activeProfile(), sellOffer);
                screenFixture.bindRenderedOrder(ORDER_SLOT, sellOffer);

                StubContainer container = StubContainer.chest(4).put(ORDER_SLOT, ItemInfoFixtures.itemStack("SELL Mithril"));
                ScreenContext context = openOrdersPage(container);

                eventBus.post(container.postClick(context, ORDER_SLOT, testCase.action(), testCase.burst()));
                assertEquals(testCase.expectedSubmitted() ? 1 : 0, outbox.pending(activeProfile()).size());
            }
        }
    }

    @Nested
    @DisplayName("Claim All Coins hopper")
    class ClaimAllCoins {
        @Test
        @DisplayName("Submits claims for active sell offers with unclaimed fill sorted by display order")
        void submitsClaimsForClaimableSellOffersInDisplayOrder() {
            Order sellZebra = OrderFixtures.sell("ZEBRA_ITEM").price(20.0).amount(100).partiallyFilled(40, 2_000L).placedAt(1_000L).build();
            Order sellAlpha = OrderFixtures.sell("ALPHA_ITEM").price(15.0).amount(100).claimed(25).placedAt(1_000L).filledAt(2_000L).build();
            Order sellUnfilled = OrderFixtures.sellOrder("COAL", 5.0, 100, 1_000L);
            Order buyFilled = OrderFixtures.buy("ALPHA_ITEM").price(10.0).amount(64).placedAt(1_000L).filledAt(2_000L).build();
            orderStore.seed(activeProfile(), sellZebra, buyFilled, sellUnfilled, sellAlpha);

            ItemStack hopperStack = ItemInfoFixtures.itemStack(Items.HOPPER, "Claim All Coins", "Click to claim!");

            StubContainer container = StubContainer.chest(4);
            int hopperSlot = container.put(OrdersPageLayout.CLAIM_ALL_COINS, hopperStack);
            ScreenContext context = openOrdersPage(container);

            eventBus.post(container.postClick(context, hopperSlot));

            List<OrderRequest<?>> pending = outbox.pending(activeProfile());
            assertEquals(2, pending.size());
            OrderAssertions.assertPendingClaim(
                    pending.get(0), sellAlpha, OptionalInt.of(75), OrderRequest.ClaimDestination.INVENTORY, null);
            OrderAssertions.assertPendingClaim(
                    pending.get(1), sellZebra, OptionalInt.of(40), OrderRequest.ClaimDestination.INVENTORY, null);
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("com.github.mkram17.bazaarutils.data.bazaar.requests.OrderClaimCaptureTest#hopperInputs")
        @DisplayName("Honors CLAIM_ALL_COINS input profile including Ctrl+Q DROP_STACK")
        void honorsClaimAllCoinsProfile(ContainerInputCase testCase) {
            Order sellAlpha = OrderFixtures.sell("ALPHA_ITEM").price(15.0).amount(100).placedAt(1_000L).filledAt(2_000L).build();
            orderStore.seed(activeProfile(), sellAlpha);
            ItemStack hopperStack = ItemInfoFixtures.itemStack(Items.HOPPER, "Claim All Coins", "Click to claim!");
            StubContainer container = StubContainer.chest(4);
            int hopperSlot = container.put(OrdersPageLayout.CLAIM_ALL_COINS, hopperStack);
            ScreenContext context = openOrdersPage(container);

            eventBus.post(container.postClick(context, hopperSlot, testCase.action(), testCase.burst()));
            assertEquals(testCase.expectedSubmitted() ? 1 : 0, outbox.pending(activeProfile()).size());
        }
    }

    @Nested
    @DisplayName("Venue claim rejection aborts")
    class VenueRejectionAborts {
        @Test
        @DisplayName("Aborts pending Claim request on NotEnoughSpaceToClaim error")
        void abortsPendingClaimOnNotEnoughSpace() {
            Order buyOrder = OrderFixtures.buy("MITHRIL").price(10.0).amount(128).placedAt(1_000L).filledAt(2_000L).build();
            orderStore.seed(activeProfile(), buyOrder);
            screenFixture.bindRenderedOrder(ORDER_SLOT, buyOrder);
            setFreeInventorySlots(1);

            StubContainer container = StubContainer.chest(4).put(ORDER_SLOT, ItemInfoFixtures.itemStack("BUY Mithril"));
            ScreenContext context = openOrdersPage(container);

            eventBus.post(container.postClick(context, ORDER_SLOT));
            assertEquals(1, outbox.pending(activeProfile()).size());

            eventBus.post(new OrderRejectionEvent.Claim.NotEnoughSpace(
                    clock.millis(), "[Bazaar] You don't have the space required to claim that!"));
            assertTrue(outbox.pending(activeProfile()).isEmpty());
        }

        @Test
        @DisplayName("Aborts pending Claim request on SacksFullToClaim error")
        void abortsPendingClaimOnSacksFull() {
            Order buyOrder = OrderFixtures.buy("MITHRIL").price(10.0).amount(128).placedAt(1_000L).filledAt(2_000L).build();
            orderStore.seed(activeProfile(), buyOrder);
            screenFixture.bindRenderedOrder(ORDER_SLOT, buyOrder);

            ItemStack sackStack = ItemInfoFixtures.itemStack(
                    "BUY Mithril", "Shift Left-click to claim into Sacks!");
            StubContainer container = StubContainer.chest(4).put(ORDER_SLOT, sackStack);
            ScreenContext context = openOrdersPage(container);

            eventBus.post(container.postClick(context, ORDER_SLOT, ContainerAction.SHIFT_LEFT, false));
            assertEquals(1, outbox.pending(activeProfile()).size());

            eventBus.post(new OrderRejectionEvent.Claim.SacksFull(
                    clock.millis(), "[Bazaar] Your Sacks are full!"));
            assertTrue(outbox.pending(activeProfile()).isEmpty());
        }
    }

    // ── Method Sources & Helpers ──────────────────────────────────────────

    static Stream<ContainerInputCase> orderGridInputs() {
        return Stream.of(
                new ContainerInputCase("hotbar swap accepted", new ContainerAction.Swap(new ContainerAction.SwapTarget.Hotbar(0)), false, true),
                new ContainerInputCase("DROP_ONE accepted", ContainerAction.DROP_ONE, false, true),
                new ContainerInputCase("CLONE rejected", ContainerAction.CLONE, false, false),
                new ContainerInputCase("doubleClickBurst rejected", ContainerAction.LEFT, true, false));
    }

    static Stream<ContainerInputCase> hopperInputs() {
        return Stream.of(
                new ContainerInputCase("LEFT accepted", ContainerAction.LEFT, false, true),
                new ContainerInputCase("RIGHT accepted", ContainerAction.RIGHT, false, true),
                new ContainerInputCase("hotbar swap accepted", new ContainerAction.Swap(new ContainerAction.SwapTarget.Hotbar(0)), false, true),
                new ContainerInputCase("DROP_ONE accepted", ContainerAction.DROP_ONE, false, true),
                new ContainerInputCase("DROP_STACK (Ctrl+Q) accepted", ContainerAction.DROP_STACK, false, true),
                new ContainerInputCase("SHIFT_LEFT rejected", ContainerAction.SHIFT_LEFT, false, false),
                new ContainerInputCase("SWAP_OFFHAND rejected", ContainerAction.SWAP_OFFHAND, false, false),
                new ContainerInputCase("CLONE rejected", ContainerAction.CLONE, false, false),
                new ContainerInputCase("doubleClickBurst rejected", ContainerAction.LEFT, true, false));
    }

    private void setFreeInventorySlots(int emptySlots) {
        ItemStack filler = new ItemStack(Items.STONE, 64);
        for (int i = 0; i < StubContainer.PLAYER_INVENTORY_SIZE; i++) {
            playerInventory.setItem(i, i < emptySlots ? ItemStack.EMPTY : filler.copy());
        }
    }

    private ScreenContext openOrdersPage(StubContainer container) {
        return openScreen(container, BazaarScreenType.ORDERS_PAGE);
    }
}
