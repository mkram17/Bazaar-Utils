package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.conversions.BazaarConversionsFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import tech.thatgravyboat.skyblockapi.api.events.location.ServerDisconnectEvent;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("TransactionAPI — pre-submit staging lifecycle")
class TransactionApiTest {
    @Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @Order(2)
    @RegisterExtension
    final ProfileSessionFixture profileSession = ProfileSessionFixture.extension();

    @Order(3)
    @RegisterExtension
    final BazaarScreenFixture screenFixture = BazaarScreenFixture.extension();

    @Order(4)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    @Order(5)
    @RegisterExtension
    final BazaarConversionsFixture conversions = BazaarConversionsFixture.extension();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void setUp() {
        conversions.seedDefaults(Map.of("FIG_LOG", "Fig Log", "MITHRIL", "Mithril"));
        eventBus.register(new TransactionAPI());
    }

    @AfterEach
    void resetSingleton() {
        eventBus.post(new ProfileChangeEvent("cleanup"));
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Test
    @DisplayName("stages BUY_ORDER and SELL_OFFER confirmations and preserves across confirmation-to-confirmation screen change")
    void stagesBuyAndSellConfirmationsAndPreservesAcrossConfirmationTransition() {
        ContainerScreen buyScreen = stageConfirmation(
                buyConfirmationContainer(),
                BazaarScreenType.BUY_ORDER_CONFIRMATION,
                "Confirm Buy Order");

        var stagedBuy = TransactionAPI.get().orElseThrow();
        assertEquals("FIG_LOG", stagedBuy.productId());
        assertEquals(TransactionType.Side.BUY, stagedBuy.side());

        ContainerScreen sellScreen = stageConfirmation(
                sellConfirmationContainer(),
                BazaarScreenType.SELL_OFFER_CONFIRMATION,
                "Confirm Sell Offer");

        assertEquals(TransactionType.Side.SELL, TransactionAPI.get().orElseThrow().side());

        eventBus.post(new ScreenChangeEvent.Post(buyScreen, sellScreen));
        assertTrue(TransactionAPI.get().isPresent());
    }

    @Test
    @DisplayName("clears staged confirmation when cursor carries an item or confirm slot lore is malformed")
    void clearsOnCarriedCursorAndMalformedLore() {
        StubContainer buyContainer = buyConfirmationContainer();
        stageConfirmation(buyContainer, BazaarScreenType.BUY_ORDER_CONFIRMATION, "Confirm Buy Order");
        assertTrue(TransactionAPI.get().isPresent());

        ContainerScreen carriedScreen = buyContainer.screen()
                .playerInventory(null)
                .containerId(2)
                .carried(new ItemStack(Items.STONE))
                .build();
        screenFixture.setCurrentScreen(carriedScreen, BazaarScreenType.BUY_ORDER_CONFIRMATION);
        eventBus.post(buyContainer.loadedEvent(carriedScreen, BazaarScreenType.BUY_ORDER_CONFIRMATION, "Confirm Buy Order"));
        assertTrue(TransactionAPI.get().isEmpty());

        stageConfirmation(sellConfirmationContainer(), BazaarScreenType.SELL_OFFER_CONFIRMATION, "Confirm Sell Offer");
        assertTrue(TransactionAPI.get().isPresent());

        StubContainer malformed = StubContainer.chest(3)
                .put(13, ItemInfoFixtures.itemStack("Confirm Sell Offer", "Broken lore"));
        stageConfirmation(malformed, BazaarScreenType.SELL_OFFER_CONFIRMATION, "Confirm Sell Offer");
        assertTrue(TransactionAPI.get().isEmpty());
    }

    @Test
    @DisplayName("clears staged confirmation on screen exit, profile switch, and server disconnect")
    void clearsOnExitProfileSwitchAndDisconnect() {
        ContainerScreen sellScreen = stageConfirmation(
                sellConfirmationContainer(),
                BazaarScreenType.SELL_OFFER_CONFIRMATION,
                "Confirm Sell Offer");
        Screen main = mock(Screen.class);
        screenFixture.setCurrentScreen(main, BazaarScreenType.MAIN_PAGE);
        eventBus.post(new ScreenChangeEvent.Post(sellScreen, main));
        assertTrue(TransactionAPI.get().isEmpty());

        stageConfirmation(sellConfirmationContainer(), BazaarScreenType.SELL_OFFER_CONFIRMATION, "Confirm Sell Offer");
        eventBus.post(new ProfileChangeEvent("switch"));
        assertTrue(TransactionAPI.get().isEmpty());

        stageConfirmation(sellConfirmationContainer(), BazaarScreenType.SELL_OFFER_CONFIRMATION, "Confirm Sell Offer");
        eventBus.post(ServerDisconnectEvent.INSTANCE);
        assertTrue(TransactionAPI.get().isEmpty());
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private ContainerScreen stageConfirmation(StubContainer container, BazaarScreenType type, String title) {
        ContainerScreen screen = container.asContainerScreen();
        screenFixture.setCurrentScreen(screen, type);
        eventBus.post(container.loadedEvent(screen, type, title));

        return screen;
    }

    private static StubContainer buyConfirmationContainer() {
        return StubContainer.chest(3).put(13, ItemInfoFixtures.itemStack(
                "Confirm Buy Order",
                "§7Price per unit: §63.8 coins",
                "§7Order: §a1,000x §fFig Log"));
    }

    private static StubContainer sellConfirmationContainer() {
        return StubContainer.chest(3).put(13, ItemInfoFixtures.itemStack(
                "Confirm Sell Offer",
                "§7Price per unit: §612.5 coins",
                "§7Selling: §a250x §fFig Log"));
    }
}
