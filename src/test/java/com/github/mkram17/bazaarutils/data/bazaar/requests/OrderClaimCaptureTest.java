package com.github.mkram17.bazaarutils.data.bazaar.requests;

import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderRejectionEvent;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.assertions.OrderAssertions;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.pipeline.OrderRequestBufferFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.InMemoryOrderStore;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarSlots;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.NonNullList;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.Mockito;

import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("OrderClaimCapture — order claim, sack claim, inventory capacity, and Claim All Coins")
class OrderClaimCaptureTest {
    private static final int ORDER_SLOT = 10;

    @org.junit.jupiter.api.Order(1)
    private final AtomicLong clockMs = new AtomicLong(1_000_000_000L);

    @org.junit.jupiter.api.Order(2)
    @RegisterExtension
    final ProfileSessionFixture profileSession = ProfileSessionFixture.extension();

    @org.junit.jupiter.api.Order(3)
    @RegisterExtension
    final InMemoryOrderStore orderStore = InMemoryOrderStore.extension();

    @org.junit.jupiter.api.Order(4)
    @RegisterExtension
    final OrderRequestBufferFixture outbox = OrderRequestBufferFixture.extension(clockMs::get, orderStore);

    @org.junit.jupiter.api.Order(5)
    @RegisterExtension
    final BazaarScreenFixture screenFixture = BazaarScreenFixture.extension();

    @org.junit.jupiter.api.Order(6)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    private Inventory playerInventory;

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void setUp() {
        playerInventory = mock(Inventory.class);
        LocalPlayer localPlayer = mock(LocalPlayer.class);
        Mockito.lenient().when(localPlayer.getInventory()).thenReturn(playerInventory);
        profileSession.setLocalPlayer(localPlayer);

        eventBus.register(new OrderClaimCapture());
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Single-order click claims")
    class SingleOrderClaims {
        @Test
        @DisplayName("Claims full unclaimed volume for sell offers and ESSENCE_* buy orders without inventory lookup")
        void claimsFullUnclaimedForSellOfferAndEssenceBuyOrder() {
            Order sellOffer = OrderFixtures.sell("MITHRIL").price(12.0).amount(200).partiallyFilled(150, 2_000L).claimed(50).placedAt(1_000L).build();
            Order essenceBuy = OrderFixtures.buy("ESSENCE_WITHER").price(2500.0).amount(50).placedAt(1_000L).filledAt(2_000L).build();
            orderStore.seed(profileSession.requireActiveProfile(), sellOffer, essenceBuy);

            screenFixture.bindRenderedOrder(ORDER_SLOT, sellOffer);
            screenFixture.bindRenderedOrder(11, essenceBuy);

            StubContainer container = StubContainer.chest(4)
                    .put(ORDER_SLOT, ItemInfoFixtures.itemStack("SELL Mithril"))
                    .put(11, ItemInfoFixtures.itemStack("BUY Wither Essence"));
            ContainerScreen screen = openOrdersPage(container);

            eventBus.post(container.click(screen, ORDER_SLOT));
            eventBus.post(container.click(screen, 11));

            List<OrderRequest<?>> pending = outbox.pending(profileSession.requireActiveProfile());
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
            orderStore.seed(profileSession.requireActiveProfile(), buyOrder);
            screenFixture.bindRenderedOrder(ORDER_SLOT, buyOrder);

            ItemStack slotStack = ItemInfoFixtures.itemStack("BUY Mithril");
            setFreeInventorySlots(1);

            StubContainer container = StubContainer.chest(4).put(ORDER_SLOT, slotStack);
            ContainerScreen screen = openOrdersPage(container);

            eventBus.post(container.click(screen, ORDER_SLOT));

            OrderRequest.Claim claim = OrderAssertions.assertSinglePending(
                    outbox.pending(profileSession.requireActiveProfile()),
                    OrderRequest.Claim.class);
            OrderAssertions.assertPendingClaim(
                    claim, buyOrder, OptionalInt.of(64), OrderRequest.ClaimDestination.INVENTORY, null);
            assertFalse(claim.expectsRejection());
        }

        @Test
        @DisplayName("Attaches ClaimHint.NO_INVENTORY_SPACE when inventory capacity is zero")
        void attachesNoInventorySpaceHintWhenInventoryIsFull() {
            Order buyOrder = OrderFixtures.buy("MITHRIL").price(10.0).amount(256).partiallyFilled(128, 2_000L).placedAt(1_000L).build();
            orderStore.seed(profileSession.requireActiveProfile(), buyOrder);
            screenFixture.bindRenderedOrder(ORDER_SLOT, buyOrder);

            ItemStack slotStack = ItemInfoFixtures.itemStack("BUY Mithril");
            setFreeInventorySlots(0);

            StubContainer container = StubContainer.chest(4).put(ORDER_SLOT, slotStack);
            ContainerScreen screen = openOrdersPage(container);

            eventBus.post(container.click(screen, ORDER_SLOT));

            OrderRequest.Claim claim = OrderAssertions.assertSinglePending(
                    outbox.pending(profileSession.requireActiveProfile()),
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
            orderStore.seed(profileSession.requireActiveProfile(), buyOrder);
            screenFixture.bindRenderedOrder(ORDER_SLOT, buyOrder);

            ItemStack sackStack = ItemInfoFixtures.itemStack(
                    "BUY Mithril",
                    "§eShift Left-click to claim into Sacks!");
            StubContainer container = StubContainer.chest(4).put(ORDER_SLOT, sackStack);
            ContainerScreen screen = openOrdersPage(container);

            eventBus.post(container.click(screen, ORDER_SLOT, 0, ContainerInput.QUICK_MOVE, false));

            OrderRequest.Claim claim = OrderAssertions.assertSinglePending(
                    outbox.pending(profileSession.requireActiveProfile()),
                    OrderRequest.Claim.class);
            OrderAssertions.assertPendingClaim(
                    claim, buyOrder, OptionalInt.empty(), OrderRequest.ClaimDestination.SACKS, null);
        }

        @Test
        @DisplayName("Ignores right-click OPTIONS actions and player-inventory clicks")
        void ignoresOptionsAndPlayerInventoryClicks() {
            Order filledBuy = OrderFixtures.buy("MITHRIL").price(10.0).amount(128).placedAt(1_000L).filledAt(2_000L).build();
            orderStore.seed(profileSession.requireActiveProfile(), filledBuy);
            screenFixture.bindRenderedOrder(ORDER_SLOT, filledBuy);

            StubContainer container = StubContainer.chest(4);
            ContainerScreen screen = openOrdersPage(container);

            eventBus.post(container.click(screen, ORDER_SLOT, 1, ContainerInput.PICKUP, false));
            eventBus.post(StubContainer.clickOn(
                    screen, playerInventory, ORDER_SLOT, 0, ContainerInput.PICKUP, false));

            assertTrue(outbox.pending(profileSession.requireActiveProfile()).isEmpty());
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
            orderStore.seed(profileSession.requireActiveProfile(), sellZebra, buyFilled, sellUnfilled, sellAlpha);

            ItemStack hopperStack = ItemInfoFixtures.itemStack(Items.HOPPER, "Claim All Coins", "Click to claim!");

            StubContainer container = StubContainer.chest(4);
            int hopperSlot = container.put(BazaarSlots.ORDERS_PAGE.CLAIM_ALL_COINS.slot, hopperStack);
            ContainerScreen screen = openOrdersPage(container);

            eventBus.post(container.click(screen, hopperSlot));

            List<OrderRequest<?>> pending = outbox.pending(profileSession.requireActiveProfile());
            assertEquals(2, pending.size());
            OrderAssertions.assertPendingClaim(
                    pending.get(0), sellAlpha, OptionalInt.of(75), OrderRequest.ClaimDestination.INVENTORY, null);
            OrderAssertions.assertPendingClaim(
                    pending.get(1), sellZebra, OptionalInt.of(40), OrderRequest.ClaimDestination.INVENTORY, null);
        }
    }

    @Nested
    @DisplayName("Venue claim rejection aborts")
    class VenueRejectionAborts {
        @Test
        @DisplayName("Aborts pending Claim request on NotEnoughSpaceToClaim and SacksFullToClaim errors")
        void abortsPendingClaimOnVenueErrors() {
            Order buyOrder = OrderFixtures.buy("MITHRIL").price(10.0).amount(128).placedAt(1_000L).filledAt(2_000L).build();
            orderStore.seed(profileSession.requireActiveProfile(), buyOrder);
            screenFixture.bindRenderedOrder(ORDER_SLOT, buyOrder);

            ItemStack slotStack = ItemInfoFixtures.itemStack("BUY Mithril");
            setFreeInventorySlots(1);

            StubContainer container = StubContainer.chest(4).put(ORDER_SLOT, slotStack);
            ContainerScreen screen = openOrdersPage(container);

            eventBus.post(container.click(screen, ORDER_SLOT));
            assertEquals(1, outbox.pending(profileSession.requireActiveProfile()).size());

            eventBus.post(new OrderRejectionEvent.Claim.NotEnoughSpace(
                    clockMs.get(), "[Bazaar] You don't have the space required to claim that!"));
            assertTrue(outbox.pending(profileSession.requireActiveProfile()).isEmpty());

            ItemStack sackStack = ItemInfoFixtures.itemStack(
                    "BUY Mithril", "Shift Left-click to claim into Sacks!");
            container.put(ORDER_SLOT, sackStack);
            eventBus.post(container.click(screen, ORDER_SLOT, 0, ContainerInput.QUICK_MOVE, false));
            assertEquals(1, outbox.pending(profileSession.requireActiveProfile()).size());

            eventBus.post(new OrderRejectionEvent.Claim.SacksFull(
                    clockMs.get(), "[Bazaar] Your Sacks are full!"));
            assertTrue(outbox.pending(profileSession.requireActiveProfile()).isEmpty());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private void setFreeInventorySlots(int emptySlots) {
        Mockito.when(playerInventory.getNonEquipmentItems()).thenReturn(NonNullList.withSize(emptySlots, ItemStack.EMPTY));
    }

    private ContainerScreen openOrdersPage(StubContainer container) {
        ContainerScreen screen = container.asContainerScreen();
        screenFixture.setCurrentScreen(screen, BazaarScreenType.ORDERS_PAGE);
        return screen;
    }
}
