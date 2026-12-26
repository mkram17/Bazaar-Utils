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
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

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
            ScreenContext context = openConfirmationScreen(BazaarScreenType.BUY_ORDER_CONFIRMATION, container);

            eventBus.post(container.postClick(context, CONFIRM_SLOT));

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
            ScreenContext context = openConfirmationScreen(BazaarScreenType.BUY_ORDER_CONFIRMATION, container);

            eventBus.post(container.postClick(context, CONFIRM_SLOT));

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
            ScreenContext context = openConfirmationScreen(BazaarScreenType.SELL_OFFER_CONFIRMATION, container);

            eventBus.post(container.postClick(context, CONFIRM_SLOT));

            OrderRequest.Place place = OrderAssertions.assertSinglePending(
                    outbox.pending(profileSession.requireActiveProfile()),
                    OrderRequest.Place.class);
            assertTrue(place.expectsRejection());
            ParsedConfirmation.Rejected rejected = assertInstanceOf(ParsedConfirmation.Rejected.class, place.confirmation());
            assertEquals(PlacementRejection.MAX_ORDERS_REACHED, rejected.rejection());
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Non-actionable clicks, predicates, and missing context guards")
    class GuardsAndNonActionableClicks {
        @ParameterizedTest(name = "{0}")
        @MethodSource("confirmInputs")
        @DisplayName("honors STANDARD_BUTTON profile on ConfirmSpec")
        void honorsStandardButtonProfile(ConfirmInputCase testCase) {
            ItemStack confirmStack = confirmationStack(
                    "Confirm Buy Order",
                    "Price per unit: 3.8 coins",
                    "Order: 100x Fig Log");
            StubContainer container = StubContainer.chest(3).put(CONFIRM_SLOT, confirmStack);
            ScreenContext context = openConfirmationScreen(BazaarScreenType.BUY_ORDER_CONFIRMATION, container);

            eventBus.post(container.postClick(context, CONFIRM_SLOT, testCase.action(), false));
            assertEquals(testCase.expectedSubmitted() ? 1 : 0, outbox.pending(profileSession.requireActiveProfile()).size());
        }

        @Test
        @DisplayName("Ignores player-inventory clicks, wrong slots, and double-click bursts")
        void ignoresNonConfirmClicks() {
            ItemStack confirmStack = confirmationStack(
                    "Confirm Buy Order",
                    "Price per unit: 3.8 coins",
                    "Order: 100x Fig Log");
            StubContainer container = StubContainer.chest(3).put(CONFIRM_SLOT, confirmStack);
            ScreenContext context = openConfirmationScreen(BazaarScreenType.BUY_ORDER_CONFIRMATION, container);

            eventBus.post(container.postClick(context, 10));
            eventBus.post(container.postClick(context, CONFIRM_SLOT, ContainerAction.LEFT, true));
            eventBus.post(StubContainer.actionOn(mock(Inventory.class), CONFIRM_SLOT).context(context).click(ContainerAction.LEFT).post());

            assertTrue(outbox.pending(profileSession.requireActiveProfile()).isEmpty());
        }

        @Test
        @DisplayName("Drops unparseable confirmation lore and clicks without an active profile")
        void dropsUnparseableLoreAndMissingProfile() {
            ItemStack malformed = confirmationStack("Confirm Buy Order", "Missing price and quantity");
            StubContainer malformedContainer = StubContainer.chest(3).put(CONFIRM_SLOT, malformed);
            ScreenContext malformedCtx = openConfirmationScreen(
                    BazaarScreenType.BUY_ORDER_CONFIRMATION, malformedContainer);

            eventBus.post(malformedContainer.postClick(malformedCtx, CONFIRM_SLOT));
            assertTrue(outbox.pending(profileSession.requireActiveProfile()).isEmpty());

            ItemStack valid = confirmationStack(
                    "Confirm Buy Order",
                    "Price per unit: 4.0 coins",
                    "Order: 64x Fig Log");
            StubContainer validContainer = StubContainer.chest(3).put(CONFIRM_SLOT, valid);
            ScreenContext validCtx = openConfirmationScreen(
                    BazaarScreenType.BUY_ORDER_CONFIRMATION, validContainer);
            var originalProfile = profileSession.requireActiveProfile();
            profileSession.setActiveProfile(null);

            eventBus.post(validContainer.postClick(validCtx, CONFIRM_SLOT));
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

            ScreenContext wrongCtx = openConfirmationScreen(BazaarScreenType.ORDERS_PAGE, container);
            eventBus.post(container.postClick(wrongCtx, CONFIRM_SLOT));
            assertTrue(outbox.pending(profileSession.requireActiveProfile()).isEmpty());

            ScreenContext confirmCtx = openConfirmationScreen(BazaarScreenType.BUY_ORDER_CONFIRMATION, container);
            eventBus.setOnSkyBlock(false);
            eventBus.post(container.postClick(confirmCtx, CONFIRM_SLOT));
            assertTrue(outbox.pending(profileSession.requireActiveProfile()).isEmpty());
        }

        Stream<ConfirmInputCase> confirmInputs() {
            return Stream.of(
                    new ConfirmInputCase("RIGHT accepted", ContainerAction.RIGHT, true),
                    new ConfirmInputCase("hotbar swap accepted", new ContainerAction.Swap(new ContainerAction.SwapTarget.Hotbar(0)), true),
                    new ConfirmInputCase("DROP_ONE accepted", ContainerAction.DROP_ONE, true),
                    new ConfirmInputCase("SHIFT_LEFT rejected", ContainerAction.SHIFT_LEFT, false),
                    new ConfirmInputCase("SWAP_OFFHAND rejected", ContainerAction.SWAP_OFFHAND, false),
                    new ConfirmInputCase("DROP_STACK rejected", ContainerAction.DROP_STACK, false),
                    new ConfirmInputCase("CLONE rejected", ContainerAction.CLONE, false));
        }

        record ConfirmInputCase(String label, ContainerAction action, boolean expectedSubmitted) {
            @Override public String toString() { return label; }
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
            ScreenContext context = openConfirmationScreen(BazaarScreenType.BUY_ORDER_CONFIRMATION, container);

            eventBus.post(container.postClick(context, CONFIRM_SLOT));
            assertEquals(1, outbox.pending(profileSession.requireActiveProfile()).size());

            eventBus.post(new OrderRejectionEvent.Placement.NotEnoughCoins(
                    clockMs.get(), "[Bazaar] You cannot afford this quantity at this price!"));

            assertTrue(outbox.pending(profileSession.requireActiveProfile()).isEmpty());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private ScreenContext openConfirmationScreen(BazaarScreenType screenType, StubContainer container) {
        ContainerScreen screen = container.asContainerScreen();
        return screenFixture.setCurrentScreen(screen, screenType);
    }

    private static ItemStack confirmationStack(String customName, String... loreLines) {
        return ItemInfoFixtures.itemStack(customName, loreLines);
    }
}
