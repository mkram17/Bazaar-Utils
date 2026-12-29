package com.github.mkram17.bazaarutils.utils.bazaar;

import com.github.mkram17.bazaarutils.core.Result;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.book.remote.BazaarApiFetcher;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversionsTestBridge;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.minecraft.SignOpenEvent;
import com.github.mkram17.bazaarutils.features.gui.buttons.inputhelper.amount.BuyOrderAmountHelper;
import com.github.mkram17.bazaarutils.features.gui.buttons.inputhelper.amount.InstantBuyAmountHelper;
import com.github.mkram17.bazaarutils.features.gui.buttons.inputhelper.amount.SellOfferAmountHelper;
import com.github.mkram17.bazaarutils.features.gui.buttons.inputhelper.price.BuyOrderPriceHelper;
import com.github.mkram17.bazaarutils.features.gui.buttons.inputhelper.price.FlipOrderPriceHelper;
import com.github.mkram17.bazaarutils.features.gui.buttons.inputhelper.price.SellOfferPriceHelper;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.assertions.RestrictionAssertions;
import com.github.mkram17.bazaarutils.testsupport.data.HandledOrderApiFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BazaarDataRegistryFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.stored.InMemoryOrderStore;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.features.ItemModifiersFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.components.CustomDataComponentsFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerControllerFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.SignTriggerLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.BuyOrderLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.InstantLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OrderOptionsLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.SellOfferLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PricingPosition;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.components.CustomDataComponents;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.sign.SignManager;
import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemRef;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.SignEditScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("InputHelper & SignInputHelper")
class SignInputHelperTest {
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
    final PlayerControllerFixture playerController = PlayerControllerFixture.extension();

    @org.junit.jupiter.api.Order(8)
    @RegisterExtension
    final ItemModifiersFixture itemModifiers = ItemModifiersFixture.extension();

    @org.junit.jupiter.api.Order(9)
    @RegisterExtension
    final CustomDataComponentsFixture customDataComponents = CustomDataComponentsFixture.extension();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @BeforeEach
    void seedConversions() {
        BazaarConversionsTestBridge.seedDefaults(Map.of(
                "MITHRIL", "Mithril",
                "GOLD_INGOT", "Gold Ingot"));
    }

    @AfterEach
    void clearPendingSigns() {
        invokeSignManager("clearPending", new Class<?>[0]);
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("ResolvedInput formatting")
    class ResolvedInputFormatting {
        @ParameterizedTest(name = "{0} -> \"{1}\"")
        @CsvSource(delimiter = '|', value = {
                "100.0     | 100",
                "12.3      | 12.3",
                "12.35     | 12.4",
                "9.95      | 10",
                "NaN       | 0",
                "Infinity  | 0",
                "-Infinity | 0"
        })
        @DisplayName("formats finite numbers HALF_UP stripping .0 and maps non-finite values to 0")
        void formatsNumbers(double value, String expected) {
            assertEquals(expected, new SignInputHelper.ResolvedInput.Value(value).format());
        }

        @Test
        @DisplayName("stays locale-invariant under Locale.GERMANY and passes ItemSearch through verbatim")
        void formatsLocaleInvariantly() {
            Locale previous = Locale.getDefault();
            try {
                Locale.setDefault(Locale.GERMANY);
                assertEquals("1234.5", new SignInputHelper.ResolvedInput.Value(1234.5).format());
                assertEquals("100", new SignInputHelper.ResolvedInput.Value(100.0).format());
                assertEquals("Enchanted Mithril", new SignInputHelper.ResolvedInput.ItemSearch("Enchanted Mithril").format());
            } finally {
                Locale.setDefault(previous);
            }
        }
    }

    @Nested
    @DisplayName("WorkingValue, InputHelper, and SignInputHelper#handleAction lifecycle")
    class LifecycleAndHandleAction {
        @Test
        @DisplayName("loads state on matching screen, patches name/CUSTOM_SIZE, and resets on wrong screen")
        void loadsAndResetsAcrossScreens() {
            StubContainer container = StubContainer.chest(4).put(16, ItemInfoFixtures.itemStack(Items.OAK_SIGN, "Custom Amount"));
            ContainerScreen screen = container.asContainerScreen();
            screenFixture.setCurrentScreen(screen, BazaarScreenType.BUY_ORDER_AMOUNT);

            TestSignHelper helper = new TestSignHelper(BuyOrderLayouts.Amount.INSTANCE);
            helper.nextResult = Optional.of(new SignInputHelper.ResolvedInput.Value(42));
            helper.onContainerLoaded(container.loadedEvent(screen, BazaarScreenType.BUY_ORDER_AMOUNT, "How many?"));

            assertTrue(helper.getState().isPresent());
            assertEquals("Set 42", helper.nameOverride(ItemStack.EMPTY, null).orElseThrow().getString());
            var patch = helper.patchComponents(ItemStack.EMPTY, null);
            RestrictionAssertions.assertSafetyClicksPatch(patch, 42);

            helper.onContainerLoaded(container.loadedEvent(screen, BazaarScreenType.MAIN_PAGE, "Bazaar"));
            assertTrue(helper.getState().isEmpty());
            assertFalse(itemModifiers.retriggerAddressCalls().isEmpty());
        }

        @Test
        @DisplayName("memoizes resolved values while retrying Optional.empty() misses until data lands")
        void memoizesSuccessAndRetriesMisses() {
            StubContainer container = StubContainer.chest(4).put(16, ItemInfoFixtures.itemStack(Items.OAK_SIGN, "Custom Amount"));
            ContainerScreen screen = container.asContainerScreen();
            screenFixture.setCurrentScreen(screen, BazaarScreenType.BUY_ORDER_AMOUNT);

            TestSignHelper helper = new TestSignHelper(BuyOrderLayouts.Amount.INSTANCE);
            helper.nextResult = Optional.empty();
            helper.onContainerLoaded(container.loadedEvent(screen, BazaarScreenType.BUY_ORDER_AMOUNT, "How many?"));
            TestSignHelper.SimpleState state = helper.getState().orElseThrow();

            assertTrue(helper.getWorkingValue(state).get().isEmpty());
            assertTrue(helper.getWorkingValue(state).get().isEmpty());
            assertEquals(2, helper.resolveCalls.get());
            assertEquals("", helper.formatWorkingValue(state));

            helper.nextResult = Optional.of(new SignInputHelper.ResolvedInput.Value(25));
            assertEquals("25", helper.getWorkingValue(state).get().orElseThrow().format());
            assertEquals("25", helper.getWorkingValue(state).get().orElseThrow().format());
            assertEquals(4, helper.resolveCalls.get()); // 3rd resolved & cached, 4th reused cache
        }

        @Test
        @DisplayName("cancels empty-state click without sound and avoids opening sign when input is unresolved")
        void guardsEmptyStateAndUnresolvedInput() {
            StubContainer container = StubContainer.chest(4).put(16, ItemInfoFixtures.itemStack(Items.OAK_SIGN, "Custom Amount"));
            ContainerScreen screen = container.asContainerScreen();
            screenFixture.setCurrentScreen(screen, BazaarScreenType.BUY_ORDER_AMOUNT);

            TestSignHelper helper = new TestSignHelper(BuyOrderLayouts.Amount.INSTANCE);
            assertEquals(Result.CANCELLED, helper.onButtonClicked(ContainerAction.LEFT));
            playerController.assertNoSounds();

            helper.nextResult = Optional.empty();
            helper.onContainerLoaded(container.loadedEvent(screen, BazaarScreenType.BUY_ORDER_AMOUNT, "How many?"));

            try (MockedStatic<ContainerManager> manager = Mockito.mockStatic(ContainerManager.class)) {
                assertEquals(Result.CONSUMED, helper.onButtonClicked(ContainerAction.LEFT));
                assertEquals(1, playerController.playedSoundHolders().size());
                manager.verifyNoInteractions();
                assertEquals(0, SignManager.pendingCount());
            }
        }

        @Test
        @DisplayName("clicks trigger slot, queues SignLayout handler, sets sign text with closeAfter=true, and resets state on sign open")
        void clicksTriggerQueuesSignAndSetsText() {
            StubContainer container = StubContainer.chest(4).put(16, ItemInfoFixtures.itemStack(Items.OAK_SIGN, "Custom Amount"));
            ContainerScreen screen = container.asContainerScreen();
            screenFixture.setCurrentScreen(screen, BazaarScreenType.BUY_ORDER_AMOUNT);

            TestSignHelper helper = new TestSignHelper(BuyOrderLayouts.Amount.INSTANCE);
            helper.nextResult = Optional.of(new SignInputHelper.ResolvedInput.Value(64.5));
            helper.onContainerLoaded(container.loadedEvent(screen, BazaarScreenType.BUY_ORDER_AMOUNT, "How many?"));

            try (MockedStatic<ContainerManager> manager = Mockito.mockStatic(ContainerManager.class);
                 MockedStatic<SignManager> signManager = Mockito.mockStatic(SignManager.class, Mockito.CALLS_REAL_METHODS)) {
                AtomicReference<String> typedText = new AtomicReference<>();
                AtomicReference<Boolean> closeAfter = new AtomicReference<>();
                signManager.when(() -> SignManager.setSignText(Mockito.anyString(), Mockito.anyBoolean()))
                        .thenAnswer(inv -> {
                            typedText.set(inv.getArgument(0, String.class));
                            closeAfter.set(inv.getArgument(1, Boolean.class));
                            return null;
                        });

                assertEquals(Result.CONSUMED, helper.onButtonClicked(ContainerAction.LEFT));
                manager.verify(() -> ContainerManager.leftClick(16));
                assertEquals(1, SignManager.pendingCount());

                SignEditScreen sign = mock(SignEditScreen.class);
                invokeSignManager(
                        "dispatch",
                        new Class<?>[]{SignOpenEvent.class, ScreenContext.class},
                        new SignOpenEvent(sign),
                        new ScreenContext(sign, BazaarScreenType.BUY_ORDER_CUSTOM_AMOUNT_INPUT));

                assertEquals("64.5", typedText.get());
                assertEquals(Boolean.TRUE, closeAfter.get());
                assertTrue(helper.getState().isEmpty());
                assertEquals(0, SignManager.pendingCount());
            }
        }
    }

    @Nested
    @DisplayName("Concrete price and amount helpers")
    class ConcreteHelpers {
        @Test
        @DisplayName("respects live book pricing, selfOutbid, and pre/post-snapshot empty-book behavior on BuyOrderPriceHelper")
        void buyOrderPriceHelperPricingAndSnapshotDefer() {
            ProductInfo mithril = ProductInfo.fromProductId("MITHRIL").orElseThrow();
            StubContainer container = StubContainer.chest(4);
            ScreenContext context = screenFixture.setCurrentScreen(container.asContainerScreen(), BazaarScreenType.BUY_ORDER_PRICE);
            ItemInfo sign = new ItemInfo(16, ItemInfoFixtures.itemStack(Items.OAK_SIGN, "Custom Price"));
            SignInputHelper.TransactionCost.TransactionState state = new SignInputHelper.TransactionCost.TransactionState(
                    profileSession.requireActiveProfile(), mithril, sign, context);

            // Live book where player holds the sole top bid at 10.0.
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

            // Empty book: defer before snapshot, fallback after snapshot.
            dataRegistry.clear();
            BuyOrderPriceHelper fallbackHelper = new BuyOrderPriceHelper(0, PricingPosition.COMPETITIVE);
            fallbackHelper.emptyMarketPrice = 50.0;

            try (MockedStatic<BazaarApiFetcher> fetcher = Mockito.mockStatic(BazaarApiFetcher.class)) {
                fetcher.when(BazaarApiFetcher::hasAppliedSnapshot).thenReturn(false);
                assertTrue(fallbackHelper.resolveInput(state).isEmpty());

                fetcher.when(BazaarApiFetcher::hasAppliedSnapshot).thenReturn(true);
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
            try (MockedStatic<BazaarApiFetcher> fetcher = Mockito.mockStatic(BazaarApiFetcher.class)) {
                fetcher.when(BazaarApiFetcher::hasAppliedSnapshot).thenReturn(false);
                assertTrue(helper.resolveInput(capState).isEmpty());

                fetcher.when(BazaarApiFetcher::hasAppliedSnapshot).thenReturn(true);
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

            try (MockedStatic<ProductInfo> productInfoMock = Mockito.mockStatic(ProductInfo.class)) {
                productInfoMock.when(() -> ProductInfo.fromItemStack(Mockito.any(ItemStack.class))).thenAnswer(invocation -> {
                    ItemStack s = invocation.getArgument(0, ItemStack.class);
                    return s.isEmpty() ? Optional.empty() : ProductInfo.fromDisplayName(s.getHoverName().getString());
                });
                productInfoMock.when(() -> ProductInfo.fromDisplayName(Mockito.anyString())).thenCallRealMethod();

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
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static void invokeSignManager(String name, Class<?>[] paramTypes, Object... args) {
        try {
            var method = SignManager.class.getDeclaredMethod(name, paramTypes);
            method.setAccessible(true);
            method.invoke(null, args);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("Failed to invoke SignManager#" + name, exception);
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private static final class TestSignHelper extends SignInputHelper<TestSignHelper.SimpleState> {
        private final AtomicInteger resolveCalls = new AtomicInteger();

        private Optional<ResolvedInput> nextResult = Optional.empty();

        private TestSignHelper(SignTriggerLayout layout) {
            super("Test Sign Helper", layout);
        }

        @Override public int getSlotIndex() { return 0; }

        @Override public ItemRef getItemRef() { return ItemRef.of(new ItemStackTemplate(Items.STONE)); }

        @Override public ScreenMatcher<BazaarScreenType> screenConstraints() {
            return BazaarScreenMatcher.of(layout.getScreen());
        }

        @Override protected TransactionType getTransactionType() { return TransactionType.BUY_ORDER; }

        @Override protected Optional<SimpleState> makeState(@NotNull ContainerLoadedEvent event) {
            return layout.resolveSignTrigger(event.asContext()).map(SimpleState::new);
        }

        @Override protected Component getButtonItemText(@NotNull SimpleState state) {
            return Component.literal("Set " + getButtonItemStackSize(state));
        }

        @Override protected String getButtonItemStackSize(@NotNull SimpleState state) {
            return formatWorkingValue(state);
        }

        @Override protected Optional<ResolvedInput> resolveInput(@NotNull SimpleState state) {
            resolveCalls.incrementAndGet();
            return nextResult;
        }

        record SimpleState(@NotNull ItemInfo inputSign) implements SignInputState {}
    }
}
