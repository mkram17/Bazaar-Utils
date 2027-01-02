package com.github.mkram17.bazaarutils.utils.bazaar;

import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.core.Result;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.minecraft.SignOpenEvent;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.assertions.RestrictionAssertions;
import com.github.mkram17.bazaarutils.testsupport.features.ItemModifiersFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.LocaleFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerControllerFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.SignTriggerLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.BuyOrderLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.sign.SignManager;
import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemRef;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.SignEditScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("SignInputHelper")
class SignInputHelperTest {
    @Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @Order(2)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    @Order(3)
    @RegisterExtension
    final BazaarScreenFixture screenFixture = BazaarScreenFixture.extension();

    @Order(4)
    @RegisterExtension
    final PlayerControllerFixture playerController = PlayerControllerFixture.extension();

    @Order(5)
    @RegisterExtension
    final ItemModifiersFixture itemModifiers = ItemModifiersFixture.extension();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void registerSignManager() {
        SignManager.cancelPending();
        eventBus.register(new SignManager());
    }

    @AfterEach
    void clearPendingSigns() {
        SignManager.cancelPending();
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
            try (LocaleFixture ignored = LocaleFixture.using(Locale.GERMANY)) {
                assertEquals("1234.5", new SignInputHelper.ResolvedInput.Value(1234.5).format());
                assertEquals("100", new SignInputHelper.ResolvedInput.Value(100.0).format());
                assertEquals("Enchanted Mithril", new SignInputHelper.ResolvedInput.ItemSearch("Enchanted Mithril").format());
            }
        }
    }

    @Nested
    @DisplayName("WorkingValue, InputHelper, and SignInputHelper#handleAction lifecycle")
    class LifecycleAndHandleAction {
        @Test
        @DisplayName("loads state on matching screen, patches name/CUSTOM_SIZE, and clears on mismatched screen")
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
        }

        @Test
        @DisplayName("memoizes resolved values while retrying Optional.empty() misses and recomputes when inputGeneration bumps")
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
            assertEquals(4, helper.resolveCalls.get());

            helper.nextResult = Optional.of(new SignInputHelper.ResolvedInput.Value(99));
            helper.upstreamGeneration.bump();
            assertEquals("99", helper.getWorkingValue(state).get().orElseThrow().format());
            assertEquals(5, helper.resolveCalls.get());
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
                assertTrue(SignManager.pendingLayout().isEmpty());
            }
        }

        @Test
        @DisplayName("clicks trigger slot, arms SignLayout handler, sets sign text with closeAfter=true, and resets state on sign open")
        void clicksTriggerArmsSignAndSetsText() {
            StubContainer container = StubContainer.chest(4).put(16, ItemInfoFixtures.itemStack(Items.OAK_SIGN, "Custom Amount"));
            ContainerScreen screen = container.asContainerScreen();
            screenFixture.setCurrentScreen(screen, BazaarScreenType.BUY_ORDER_AMOUNT);

            TestSignHelper helper = new TestSignHelper(BuyOrderLayouts.Amount.INSTANCE);
            helper.nextResult = Optional.of(new SignInputHelper.ResolvedInput.Value(64.5));
            helper.onContainerLoaded(container.loadedEvent(screen, BazaarScreenType.BUY_ORDER_AMOUNT, "How many?"));

            try (MockedStatic<ContainerManager> manager = Mockito.mockStatic(ContainerManager.class);
                 MockedStatic<SignManager> signManager = Mockito.mockStatic(SignManager.class, Mockito.CALLS_REAL_METHODS)) {
                AtomicReference<SignEditScreen> targetSign = new AtomicReference<>();
                AtomicReference<String> typedText = new AtomicReference<>();
                AtomicReference<Boolean> closeAfter = new AtomicReference<>();
                signManager.when(() -> SignManager.setSignText(Mockito.any(), Mockito.anyString(), Mockito.anyBoolean()))
                        .thenAnswer(invocation -> {
                            targetSign.set(invocation.getArgument(0, SignEditScreen.class));
                            typedText.set(invocation.getArgument(1, String.class));
                            closeAfter.set(invocation.getArgument(2, Boolean.class));
                            return null;
                        });

                assertEquals(Result.CONSUMED, helper.onButtonClicked(ContainerAction.LEFT));
                manager.verify(() -> ContainerManager.leftClick(16));
                assertEquals(Optional.of(BuyOrderLayouts.CustomAmountSign.INSTANCE), SignManager.pendingLayout());

                SignEditScreen sign = mock(SignEditScreen.class);
                eventBus.post(new SignOpenEvent(
                        sign, new ScreenContext(sign, BazaarScreenType.BUY_ORDER_CUSTOM_AMOUNT_INPUT)));

                assertSame(sign, targetSign.get());
                assertEquals("64.5", typedText.get());
                assertEquals(Boolean.TRUE, closeAfter.get());
                assertTrue(helper.getState().isEmpty());
                assertTrue(SignManager.pendingLayout().isEmpty());
            }
        }
    }

    private static final class TestSignHelper extends SignInputHelper<TestSignHelper.SimpleState> {
        private final AtomicInteger resolveCalls = new AtomicInteger();
        private final GenerationKeyed.Counter upstreamGeneration = GenerationKeyed.counter();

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

        @Override protected Generation inputGeneration(@NotNull SimpleState state) {
            return Generation.of(upstreamGeneration);
        }

        @Override protected Optional<ResolvedInput> resolveInput(@NotNull SimpleState state) {
            resolveCalls.incrementAndGet();
            return nextResult;
        }

        record SimpleState(@NotNull ItemInfo inputSign) implements SignInputState {}
    }
}
