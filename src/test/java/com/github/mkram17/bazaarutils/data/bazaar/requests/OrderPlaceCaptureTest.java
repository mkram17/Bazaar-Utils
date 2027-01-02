package com.github.mkram17.bazaarutils.data.bazaar.requests;

import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderRejectionEvent;
import com.github.mkram17.bazaarutils.testsupport.assertions.OrderAssertions;
import com.github.mkram17.bazaarutils.testsupport.data.TransactionApiFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.conversions.BazaarConversionsFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.requests.ContainerInputCase;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@DisplayName("OrderPlaceCapture — confirmation click promotion and placement rejection aborts")
class OrderPlaceCaptureTest extends OrderCaptureTestBase {
    private static final int CONFIRM_SLOT = 13;

    @Order(7)
    @RegisterExtension
    final TransactionApiFixture transactionApi = TransactionApiFixture.extension();

    @Order(8)
    @RegisterExtension
    final BazaarConversionsFixture conversions = BazaarConversionsFixture.extension();

    @BeforeEach
    void setUp() {
        conversions.seedDefaults(Map.of("FIG_LOG", "Fig Log"));
        eventBus.register(new OrderPlaceCapture());
    }

    @Nested
    @DisplayName("Confirmation promotion into OrderRequestBuffer")
    class ConfirmationPromotion {
        @Test
        @DisplayName("Promotes staged TransactionAPI confirmation without needing fallback parsing")
        void promotesStagedConfirmationIntoOutbox() {
            OrderInfo stagedInfo = OrderInfo.of("Fig Log", "FIG_LOG", TransactionType.Side.BUY, 15.5, 640, true);
            TransactionConfirmationParser.ParsedConfirmation.Valid staged = new TransactionConfirmationParser.ParsedConfirmation.Valid(stagedInfo);
            transactionApi.setSubmitted(staged);

            ItemStack confirmStack = confirmationStack("Confirm Buy Order", "Unrelated lore");
            StubContainer container = StubContainer.chest(3).put(CONFIRM_SLOT, confirmStack);
            ScreenContext context = openScreen(container, BazaarScreenType.BUY_ORDER_CONFIRMATION);

            eventBus.post(container.postClick(context, CONFIRM_SLOT));

            OrderRequest.Place place = OrderAssertions.assertSinglePending(
                    outbox.pending(activeProfile()),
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
            ScreenContext context = openScreen(container, BazaarScreenType.BUY_ORDER_CONFIRMATION);

            eventBus.post(container.postClick(context, CONFIRM_SLOT));

            OrderRequest.Place place = OrderAssertions.assertSinglePending(
                    outbox.pending(activeProfile()),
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
            ScreenContext context = openScreen(container, BazaarScreenType.SELL_OFFER_CONFIRMATION);

            eventBus.post(container.postClick(context, CONFIRM_SLOT));

            OrderRequest.Place place = OrderAssertions.assertSinglePending(
                    outbox.pending(activeProfile()),
                    OrderRequest.Place.class);
            assertTrue(place.expectsRejection());
            TransactionConfirmationParser.ParsedConfirmation.Rejected rejected = assertInstanceOf(TransactionConfirmationParser.ParsedConfirmation.Rejected.class, place.confirmation());
            assertEquals(TransactionConfirmationParser.PlacementRejection.MAX_ORDERS_REACHED, rejected.rejection());
        }
    }

    @Nested
    @DisplayName("Non-actionable clicks, predicates, and missing context guards")
    class GuardsAndNonActionableClicks {
        @ParameterizedTest(name = "{0}")
        @MethodSource("com.github.mkram17.bazaarutils.data.bazaar.requests.OrderPlaceCaptureTest#confirmInputs")
        @DisplayName("Honors STANDARD_BUTTON profile and ignores burst clicks on ConfirmSpec")
        void honorsStandardButtonProfile(ContainerInputCase testCase) {
            ItemStack confirmStack = confirmationStack(
                    "Confirm Buy Order",
                    "Price per unit: 3.8 coins",
                    "Order: 100x Fig Log");
            StubContainer container = StubContainer.chest(3).put(CONFIRM_SLOT, confirmStack);
            ScreenContext context = openScreen(container, BazaarScreenType.BUY_ORDER_CONFIRMATION);

            eventBus.post(container.postClick(context, CONFIRM_SLOT, testCase.action(), testCase.burst()));
            assertEquals(testCase.expectedSubmitted() ? 1 : 0, outbox.pending(activeProfile()).size());
        }

        @Test
        @DisplayName("Ignores wrong slots and player-inventory clicks")
        void ignoresWrongSlotAndPlayerInventoryClicks() {
            ItemStack confirmStack = confirmationStack(
                    "Confirm Buy Order",
                    "Price per unit: 3.8 coins",
                    "Order: 100x Fig Log");
            StubContainer container = StubContainer.chest(3).put(CONFIRM_SLOT, confirmStack);
            ScreenContext context = openScreen(container, BazaarScreenType.BUY_ORDER_CONFIRMATION);

            eventBus.post(container.postClick(context, 10));
            eventBus.post(StubContainer.actionOn(mock(Inventory.class), CONFIRM_SLOT).context(context).click(ContainerAction.LEFT).post());

            assertTrue(outbox.pending(activeProfile()).isEmpty());
        }

        @Test
        @DisplayName("Drops unparseable confirmation lore")
        void dropsUnparseableLore() {
            ItemStack malformed = confirmationStack("Confirm Buy Order", "Missing price and quantity");
            StubContainer container = StubContainer.chest(3).put(CONFIRM_SLOT, malformed);
            ScreenContext context = openScreen(container, BazaarScreenType.BUY_ORDER_CONFIRMATION);

            eventBus.post(container.postClick(context, CONFIRM_SLOT));
            assertTrue(outbox.pending(activeProfile()).isEmpty());
        }

        @Test
        @DisplayName("Drops confirmation clicks when active profile is missing")
        void dropsClickWithoutActiveProfile() {
            ItemStack valid = confirmationStack(
                    "Confirm Buy Order",
                    "Price per unit: 4.0 coins",
                    "Order: 64x Fig Log");
            StubContainer container = StubContainer.chest(3).put(CONFIRM_SLOT, valid);
            ScreenContext context = openScreen(container, BazaarScreenType.BUY_ORDER_CONFIRMATION);
            var originalProfile = activeProfile();
            profileSession.setActiveProfile(null);

            eventBus.post(container.postClick(context, CONFIRM_SLOT));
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

            ScreenContext wrongCtx = openScreen(container, BazaarScreenType.ORDERS_PAGE);
            eventBus.post(container.postClick(wrongCtx, CONFIRM_SLOT));
            assertTrue(outbox.pending(activeProfile()).isEmpty());

            ScreenContext confirmCtx = openScreen(container, BazaarScreenType.BUY_ORDER_CONFIRMATION);
            eventBus.setOnSkyBlock(false);
            eventBus.post(container.postClick(confirmCtx, CONFIRM_SLOT));
            assertTrue(outbox.pending(activeProfile()).isEmpty());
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
            ScreenContext context = openScreen(container, BazaarScreenType.BUY_ORDER_CONFIRMATION);

            eventBus.post(container.postClick(context, CONFIRM_SLOT));
            assertEquals(1, outbox.pending(activeProfile()).size());

            eventBus.post(new OrderRejectionEvent.Placement.NotEnoughCoins(
                    clock.millis(), "[Bazaar] You cannot afford this quantity at this price!"));

            assertTrue(outbox.pending(activeProfile()).isEmpty());
        }
    }

    // ── Method Sources & Helpers ──────────────────────────────────────────

    static List<ContainerInputCase> confirmInputs() {
        return ContainerInputCase.STANDARD_BUTTON;
    }

    private static ItemStack confirmationStack(String customName, String... loreLines) {
        return ItemInfoFixtures.itemStack(customName, loreLines);
    }
}
