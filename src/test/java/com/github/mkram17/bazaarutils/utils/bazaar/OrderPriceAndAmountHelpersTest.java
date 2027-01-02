package com.github.mkram17.bazaarutils.utils.bazaar;

import com.github.mkram17.bazaarutils.data.bazaar.sources.remote.ApiSnapshotDataSource;
import com.github.mkram17.bazaarutils.features.gui.buttons.inputhelper.amount.BuyOrderAmountHelper;
import com.github.mkram17.bazaarutils.features.gui.buttons.inputhelper.amount.InstantBuyAmountHelper;
import com.github.mkram17.bazaarutils.features.gui.buttons.inputhelper.amount.SellOfferAmountHelper;
import com.github.mkram17.bazaarutils.features.gui.buttons.inputhelper.price.BuyOrderPriceHelper;
import com.github.mkram17.bazaarutils.features.gui.buttons.inputhelper.price.FlipOrderPriceHelper;
import com.github.mkram17.bazaarutils.features.gui.buttons.inputhelper.price.SellOfferPriceHelper;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.data.HandledOrderApiFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BazaarDataRegistryFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.conversions.BazaarConversionsFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.InMemoryOrderStore;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.ProductInfoFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PricingPosition;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;

import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("Concrete price and amount input helpers")
class OrderPriceAndAmountHelpersTest {
    @org.junit.jupiter.api.Order(1)
    @RegisterExtension
    final FabricRuntimeFixture fabricRuntime = FabricRuntimeFixture.extension();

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
    final HandledOrderApiFixture handledOrder = HandledOrderApiFixture.extension();

    @org.junit.jupiter.api.Order(7)
    @RegisterExtension
    final BazaarConversionsFixture conversions = BazaarConversionsFixture.extension();

    @org.junit.jupiter.api.Order(8)
    @RegisterExtension
    final ProductInfoFixture productInfo = ProductInfoFixture.extension();

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @BeforeEach
    void seedProducts() {
        conversions.seedDefaults(Map.of(
                "MITHRIL", "Mithril",
                "GOLD_INGOT", "Gold Ingot"));
        productInfo.register("MITHRIL", "Mithril")
                .register("GOLD_INGOT", "Gold Ingot")
                .delegateItemStackToDisplayName();
    }

    @Test
    @DisplayName("respects live book pricing, selfOutbid, and pre/post-snapshot empty-book behavior on BuyOrderPriceHelper")
    void buyOrderPriceHelperPricingAndSnapshotDefer() {
        ProductInfo mithril = ProductInfo.fromProductId("MITHRIL").orElseThrow();
        StubContainer container = StubContainer.chest(4);
        ScreenContext context = screenFixture.setCurrentScreen(container.asContainerScreen(), BazaarScreenType.BUY_ORDER_PRICE);
        ItemInfo sign = new ItemInfo(16, ItemInfoFixtures.itemStack(Items.OAK_SIGN, "Custom Price"));
        SignInputHelper.TransactionCost.TransactionState state = new SignInputHelper.TransactionCost.TransactionState(
                profileSession.requireActiveProfile(), mithril, sign, context);

        BookFixtures.product("MITHRIL").apiAt(1_000L).bid(10.0, 64, 1).seed();
        orderStore.seed(profileSession.requireActiveProfile(),
                OrderFixtures.buyOrder("MITHRIL", 10.0, 64, 1_000L));

        BuyOrderPriceHelper holdSelf = new BuyOrderPriceHelper(0, PricingPosition.COMPETITIVE);
        holdSelf.selfOutbid = false;
        assertEquals("10", holdSelf.resolveInput(state).orElseThrow().format());

        BuyOrderPriceHelper outbidSelf = new BuyOrderPriceHelper(0, PricingPosition.COMPETITIVE);
        outbidSelf.selfOutbid = true;
        assertEquals("10.1", outbidSelf.resolveInput(state).orElseThrow().format());

        BuyOrderPriceHelper matched = new BuyOrderPriceHelper(0, PricingPosition.MATCHED);
        assertEquals("10", matched.resolveInput(state).orElseThrow().format());

        dataRegistry.clear();
        BuyOrderPriceHelper fallbackHelper = new BuyOrderPriceHelper(0, PricingPosition.COMPETITIVE);
        fallbackHelper.emptyMarketPrice = 50.0;

        try (MockedStatic<ApiSnapshotDataSource> dataSource = Mockito.mockStatic(ApiSnapshotDataSource.class)) {
            dataSource.when(ApiSnapshotDataSource::hasAppliedSnapshot).thenReturn(false);
            assertTrue(fallbackHelper.resolveInput(state).isEmpty());

            dataSource.when(ApiSnapshotDataSource::hasAppliedSnapshot).thenReturn(true);
            assertEquals("50.1", fallbackHelper.resolveInput(state).orElseThrow().format());
        }
    }

    @Test
    @DisplayName("prices SellOfferPriceHelper and FlipOrderPriceHelper (sourced from HandledOrderAPI)")
    void sellOfferAndFlipPriceHelpers() {
        ProductInfo mithril = ProductInfo.fromProductId("MITHRIL").orElseThrow();
        StubContainer container = StubContainer.chest(4)
                .put(15, ItemInfoFixtures.itemStack(Items.NAME_TAG, "Flip Order", "Click to pick new price!"));
        ScreenContext context = screenFixture.setCurrentScreen(
                container.asContainerScreen(), BazaarScreenType.COMPLETED_BUY_ORDER_OPTIONS);
        ItemInfo flipSlot = new ItemInfo(15, container.getItem(15));
        SignInputHelper.TransactionCost.TransactionState state = new SignInputHelper.TransactionCost.TransactionState(
                profileSession.requireActiveProfile(), mithril, flipSlot, context);

        BookFixtures.product("MITHRIL").apiAt(1_000L).ask(25.0, 64, 1).seed();
        SellOfferPriceHelper sellHelper = new SellOfferPriceHelper(0, PricingPosition.COMPETITIVE);
        assertEquals("24.9", sellHelper.resolveInput(state).orElseThrow().format());

        FlipOrderPriceHelper flipHelper = new FlipOrderPriceHelper(0, PricingPosition.MATCHED);
        handledOrder.clearOrder();
        assertTrue(flipHelper.getItemProductInfo().isEmpty());

        Order filledBuy = OrderFixtures.buy("MITHRIL").price(10.0).amount(64).placedAt(1_000L).filledAt(2_000L).build();
        handledOrder.setOrder(filledBuy);
        assertEquals("MITHRIL", flipHelper.getItemProductInfo().orElseThrow().getProductId());
        assertEquals("25", flipHelper.resolveInput(state).orElseThrow().format());
    }

    @Test
    @DisplayName("computes BuyOrderAmountHelper FIXED, purse/71680/sign-limit MAX, and empty-book defer")
    void buyOrderAmountHelper() {
        ProductInfo mithril = ProductInfo.fromProductId("MITHRIL").orElseThrow();
        StubContainer container = StubContainer.chest(4);
        ScreenContext context = screenFixture.setCurrentScreen(container.asContainerScreen(), BazaarScreenType.BUY_ORDER_AMOUNT);
        Inventory inventory = StubContainer.stubPlayerInventory();
        ItemInfo limitedSign = new ItemInfo(16, ItemInfoFixtures.itemStack(Items.OAK_SIGN, "Custom Amount", "Buy up to 500x."));
        ItemInfo unlimitedSign = new ItemInfo(16, ItemInfoFixtures.itemStack(Items.OAK_SIGN, "Custom Amount"));
        ItemInfo productItem = new ItemInfo(13, ItemInfoFixtures.itemStack("Mithril"));

        BuyOrderAmountHelper helper = new BuyOrderAmountHelper(0);
        helper.amountStrategy = SignInputHelper.TransactionAmount.AmountStrategy.FIXED;
        helper.fixedAmount = 123;
        var limitedState = new SignInputHelper.TransactionAmount.TransactionState(
                1_000_000.0, mithril, productItem, limitedSign, inventory, context);
        assertEquals("123", helper.resolveInput(limitedState).orElseThrow().format());

        helper.amountStrategy = SignInputHelper.TransactionAmount.AmountStrategy.MAX;
        BookFixtures.product("MITHRIL").apiAt(1_000L).bid(10.0, 64, 1).seed();
        assertEquals("500", helper.resolveInput(limitedState).orElseThrow().format());

        var capState = new SignInputHelper.TransactionAmount.TransactionState(
                10_000_000.0, mithril, productItem, unlimitedSign, inventory, context);
        assertEquals("71680", helper.resolveInput(capState).orElseThrow().format());

        dataRegistry.clear();
        helper.emptyMarketPrice = 20.0;
        try (MockedStatic<ApiSnapshotDataSource> dataSource = Mockito.mockStatic(ApiSnapshotDataSource.class)) {
            dataSource.when(ApiSnapshotDataSource::hasAppliedSnapshot).thenReturn(false);
            assertTrue(helper.resolveInput(capState).isEmpty());

            dataSource.when(ApiSnapshotDataSource::hasAppliedSnapshot).thenReturn(true);
            var smallPurseState = new SignInputHelper.TransactionAmount.TransactionState(
                    200.0, mithril, productItem, unlimitedSign, inventory, context);
            assertEquals("10", helper.resolveInput(smallPurseState).orElseThrow().format());
        }
    }

    @Test
    @DisplayName("computes InstantBuyAmountHelper from sign lore or inventory capacity fallback and SellOfferAmountHelper sum")
    void instantBuyAndSellOfferAmountHelpers() {
        ProductInfo mithril = ProductInfo.fromProductId("MITHRIL").orElseThrow();
        Inventory inventory = StubContainer.stubPlayerInventory();
        ItemStack mithril64 = ItemInfoFixtures.itemStack(Items.COBBLESTONE, "Mithril");
        mithril64.setCount(20);
        inventory.setItem(0, mithril64);
        ItemStack gold10 = ItemInfoFixtures.itemStack(Items.GOLD_INGOT, "Gold Ingot");
        gold10.setCount(10);
        inventory.setItem(1, gold10);

        StubContainer withFillSign = StubContainer.chest(4)
                .put(14, ItemInfoFixtures.itemStack(Items.OAK_SIGN, "Fill my inventory!", "Amount: 256.9x"));
        ContainerScreen signScreen = withFillSign.asContainerScreen();
        ScreenContext signCtx = screenFixture.setCurrentScreen(signScreen, BazaarScreenType.INSTANT_BUY);
        ItemInfo productItem = new ItemInfo(13, new ItemStack(Items.COBBLESTONE));
        ItemInfo customSign = new ItemInfo(16, ItemInfoFixtures.itemStack(Items.OAK_SIGN, "Custom Amount"));

        InstantBuyAmountHelper instantBuy = new InstantBuyAmountHelper(0);
        assertEquals("256", instantBuy.resolveInput(new SignInputHelper.TransactionAmount.TransactionState(
                0.0, mithril, productItem, customSign, inventory, signCtx)).orElseThrow().format());

        StubContainer withoutFillSign = StubContainer.chest(4);
        ScreenContext fallbackCtx = screenFixture.setCurrentScreen(
                withoutFillSign.asContainerScreen(), BazaarScreenType.INSTANT_BUY);
        int expectedCap = (34 * 64) + 44; // slot 0 has 20 Mithril, slot 1 has Gold Ingot
        assertEquals(String.valueOf(expectedCap), instantBuy.resolveInput(
                new SignInputHelper.TransactionAmount.TransactionState(
                        0.0, mithril, productItem, customSign, inventory, fallbackCtx)).orElseThrow().format());

        SellOfferAmountHelper sellOffer = new SellOfferAmountHelper(0);
        assertEquals("20", sellOffer.resolveInput(new SignInputHelper.TransactionAmount.TransactionState(
                0.0, mithril, productItem, customSign, inventory, fallbackCtx)).orElseThrow().format());
        sellOffer.amountStrategy = SignInputHelper.TransactionAmount.AmountStrategy.FIXED;
        sellOffer.fixedAmount = 7;
        assertEquals("7", sellOffer.resolveInput(new SignInputHelper.TransactionAmount.TransactionState(
                0.0, mithril, productItem, customSign, inventory, fallbackCtx)).orElseThrow().format());
    }
}
