package com.github.mkram17.bazaarutils.data.bazaar.requests;

import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversionsTestBridge;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderRejectionEvent;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.assertions.OrderAssertions;
import com.github.mkram17.bazaarutils.testsupport.data.TransactionApiFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.pipeline.OrderRequestBufferFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser.ParsedConfirmation;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser.PlacementRejection;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("OrderPlaceCapture — confirmation click promotion and placement rejection aborts")
class OrderPlaceCaptureTest {
    private static final int CONFIRM_SLOT = 13;

    @Order(1)
    private final AtomicLong clockMs = new AtomicLong(1_000_000_000L);

    @Order(2)
    @RegisterExtension
    final ProfileSessionFixture profileSession = ProfileSessionFixture.extension();

    @Order(3)
    @RegisterExtension
    final OrderRequestBufferFixture outbox = OrderRequestBufferFixture.extension(clockMs::get, null);

    @Order(4)
    @RegisterExtension
    final BazaarScreenFixture screenFixture = BazaarScreenFixture.extension();

    @Order(5)
    @RegisterExtension
    final TransactionApiFixture transactionApi = TransactionApiFixture.extension();

    @Order(6)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void setUp() {
        BazaarConversionsTestBridge.seedDefaults(Map.of("FIG_LOG", "Fig Log"));
        eventBus.register(new OrderPlaceCapture());
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Confirmation promotion into OrderRequestBuffer")
    class ConfirmationPromotion {
        @Test
        @DisplayName("Promotes staged TransactionAPI confirmation without needing fallback parsing")
        void promotesStagedConfirmationIntoOutbox() {
            OrderInfo stagedInfo = OrderInfo.of("Fig Log", "FIG_LOG", TransactionType.Side.BUY, 15.5, 640, true);
            ParsedConfirmation.Valid staged = new ParsedConfirmation.Valid(stagedInfo);
            transactionApi.setSubmitted(staged);

            ItemStack confirmStack = confirmationStack("Confirm Buy Order", "Unrelated lore");
            StubContainer container = StubContainer.chest(3).put(CONFIRM_SLOT, confirmStack);
            ContainerScreen screen = openConfirmationScreen(BazaarScreenType.BUY_ORDER_CONFIRMATION, container);

            eventBus.post(container.click(screen, CONFIRM_SLOT, false));

            OrderRequest.Place place = OrderAssertions.assertSinglePending(
                    outbox.pending(profileSession.requireActiveProfile()),
                    OrderRequest.Place.class);
            assertEquals(staged, place.confirmation());
            assertFalse(place.expectsRejection());
        }

        @Test
        @DisplayName("Falls back to parsing Buy Order confirmation item when TransactionAPI is empty")
        void fallsBackToParsingBuyConfirmationWhenUnstaged() {
            ItemStack confirmStack = confirmationStack(
                    "Confirm Buy Order",
                    "§7Price per unit: §63.8 coins",
                    "§7Order: §a1,000x §fFig Log");
            StubContainer container = StubContainer.chest(3).put(CONFIRM_SLOT, confirmStack);
            ContainerScreen screen = openConfirmationScreen(BazaarScreenType.BUY_ORDER_CONFIRMATION, container);

            eventBus.post(container.click(screen, CONFIRM_SLOT, false));

            OrderRequest.Place place = OrderAssertions.assertSinglePending(
                    outbox.pending(profileSession.requireActiveProfile()),
                    OrderRequest.Place.class);
            assertFalse(place.expectsRejection());
            assertEquals(
                    Optional.of(OrderInfo.of("Fig Log", "FIG_LOG", TransactionType.Side.BUY, 3.8, 1_000, true)),
                    place.validInfo());
        }

        @Test
        @DisplayName("Captures Sell Offer confirmation with UI rejection marker as expectsRejection Place")
        void capturesRejectedSellConfirmation() {
            ItemStack confirmStack = confirmationStack(
                    "Confirm Sell Offer",
                    "§7Price per unit: §612.5 coins",
                    "§7Selling: §a250x §fFig Log",
                    "§cToo many orders!");
            StubContainer container = StubContainer.chest(3).put(CONFIRM_SLOT, confirmStack);
            ContainerScreen screen = openConfirmationScreen(BazaarScreenType.SELL_OFFER_CONFIRMATION, container);

            eventBus.post(container.click(screen, CONFIRM_SLOT, false));

            OrderRequest.Place place = OrderAssertions.assertSinglePending(
                    outbox.pending(profileSession.requireActiveProfile()),
                    OrderRequest.Place.class);
            assertTrue(place.expectsRejection());
            ParsedConfirmation.Rejected rejected = assertInstanceOf(ParsedConfirmation.Rejected.class, place.confirmation());
            assertEquals(PlacementRejection.MAX_ORDERS_REACHED, rejected.rejection());
        }
    }

    @Nested
    @DisplayName("Non-actionable clicks, predicates, and missing context guards")
    class GuardsAndNonActionableClicks {
        @Test
        @DisplayName("Ignores player-inventory clicks, wrong slots, and double-click bursts")
        void ignoresNonConfirmClicks() {
            ItemStack confirmStack = confirmationStack(
                    "Confirm Buy Order",
                    "Price per unit: 3.8 coins",
                    "Order: 100x Fig Log");
            StubContainer container = StubContainer.chest(3).put(CONFIRM_SLOT, confirmStack);
            ContainerScreen screen = openConfirmationScreen(BazaarScreenType.BUY_ORDER_CONFIRMATION, container);

            eventBus.post(container.click(screen, 10, false));
            eventBus.post(container.click(screen, CONFIRM_SLOT, true));
            eventBus.post(StubContainer.clickOn(
                    screen, mock(Inventory.class), CONFIRM_SLOT, 0, ContainerInput.PICKUP, false));

            assertTrue(outbox.pending(profileSession.requireActiveProfile()).isEmpty());
        }

        @Test
        @DisplayName("Drops unparseable confirmation lore and clicks without an active profile")
        void dropsUnparseableLoreAndMissingProfile() {
            ItemStack malformed = confirmationStack("Confirm Buy Order", "Missing price and quantity");
            StubContainer malformedContainer = StubContainer.chest(3).put(CONFIRM_SLOT, malformed);
            ContainerScreen malformedScreen = openConfirmationScreen(
                    BazaarScreenType.BUY_ORDER_CONFIRMATION, malformedContainer);

            eventBus.post(malformedContainer.click(malformedScreen, CONFIRM_SLOT, false));
            assertTrue(outbox.pending(profileSession.requireActiveProfile()).isEmpty());

            ItemStack valid = confirmationStack(
                    "Confirm Buy Order",
                    "Price per unit: 4.0 coins",
                    "Order: 64x Fig Log");
            StubContainer validContainer = StubContainer.chest(3).put(CONFIRM_SLOT, valid);
            ContainerScreen validScreen = openConfirmationScreen(
                    BazaarScreenType.BUY_ORDER_CONFIRMATION, validContainer);
            var originalProfile = profileSession.requireActiveProfile();
            profileSession.setActiveProfile(null);

            eventBus.post(validContainer.click(validScreen, CONFIRM_SLOT, false));
            assertTrue(outbox.pending(originalProfile).isEmpty());
        }

        @Test
        @DisplayName("EventBus predicates block clicks on non-confirmation screens and off SkyBlock")
        void predicatesBlockWrongScreenAndOffSkyBlock() {
            ItemStack confirmStack = confirmationStack(
                    "Confirm Buy Order",
                    "Price per unit: 3.8 coins",
                    "Order: 100x Fig Log");
            StubContainer container = StubContainer.chest(3).put(CONFIRM_SLOT, confirmStack);

            ContainerScreen wrongScreen = openConfirmationScreen(BazaarScreenType.ORDERS_PAGE, container);
            eventBus.post(container.click(wrongScreen, CONFIRM_SLOT, false));
            assertTrue(outbox.pending(profileSession.requireActiveProfile()).isEmpty());

            ContainerScreen confirmScreen = openConfirmationScreen(BazaarScreenType.BUY_ORDER_CONFIRMATION, container);
            eventBus.setOnSkyBlock(false);
            eventBus.post(container.click(confirmScreen, CONFIRM_SLOT, false));
            assertTrue(outbox.pending(profileSession.requireActiveProfile()).isEmpty());
        }
    }

    @Nested
    @DisplayName("Venue placement rejection aborts")
    class VenueRejectionAborts {
        @Test
        @DisplayName("Aborts pending Place request when Hypixel emits a placement error event")
        void abortsPendingPlaceRequestOnPlacementError() {
            ItemStack confirmStack = confirmationStack(
                    "Confirm Buy Order",
                    "Price per unit: 3.8 coins",
                    "Order: 100x Fig Log");
            StubContainer container = StubContainer.chest(3).put(CONFIRM_SLOT, confirmStack);
            ContainerScreen screen = openConfirmationScreen(BazaarScreenType.BUY_ORDER_CONFIRMATION, container);

            eventBus.post(container.click(screen, CONFIRM_SLOT, false));
            assertEquals(1, outbox.pending(profileSession.requireActiveProfile()).size());

            eventBus.post(new OrderRejectionEvent.Placement.NotEnoughCoins(
                    clockMs.get(), "[Bazaar] You cannot afford this quantity at this price!"));

            assertTrue(outbox.pending(profileSession.requireActiveProfile()).isEmpty());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private ContainerScreen openConfirmationScreen(BazaarScreenType screenType, StubContainer container) {
        ContainerScreen screen = container.asContainerScreen();
        screenFixture.setCurrentScreen(screen, screenType);
        return screen;
    }

    private static ItemStack confirmationStack(String customName, String... loreLines) {
        return ItemInfoFixtures.itemStack(customName, loreLines);
    }
}
