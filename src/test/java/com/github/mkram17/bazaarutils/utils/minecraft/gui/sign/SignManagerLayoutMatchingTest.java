package com.github.mkram17.bazaarutils.utils.minecraft.gui.sign;

import com.github.mkram17.bazaarutils.core.Result;
import com.github.mkram17.bazaarutils.events.minecraft.SignOpenEvent;
import com.github.mkram17.bazaarutils.mixins.accessors.AbstractSignEditScreenAccessor;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.BuyOrderLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OverviewLayouts;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.minecraft.client.gui.screens.inventory.SignEditScreen;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("SignManager & SignLayout")
class SignManagerLayoutMatchingTest {
    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @AfterEach
    void tearDown() {
        SignManager.clearPending();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("SignLayout-guarded queue semantics")
    class LayoutMatchingAndQueueSemantics {
        @Test
        @DisplayName("leaves handler queued on non-matching sign until matching sign opens")
        void leavesHandlerQueuedUntilMatchingSign() {
            AtomicInteger calls = new AtomicInteger();
            SignManager.runOnNextSignOpen(BuyOrderLayouts.CustomAmountSign.INSTANCE, event -> {
                calls.incrementAndGet();
                return Result.CONSUMED;
            });

            SignEditScreen sign = mock(SignEditScreen.class);
            SignOpenEvent openEvent = new SignOpenEvent(sign);

            SignManager.dispatch(openEvent, new ScreenContext(sign, BazaarScreenType.SEARCH_ITEM_INPUT));
            assertEquals(0, calls.get());
            assertEquals(1, SignManager.pendingCount());

            SignManager.dispatch(openEvent, new ScreenContext(sign, BazaarScreenType.BUY_ORDER_CUSTOM_AMOUNT_INPUT));
            assertEquals(1, calls.get());
            assertEquals(0, SignManager.pendingCount());
        }

        @ParameterizedTest(name = "terminalResult={0}")
        @MethodSource("terminalResults")
        @DisplayName("clears remaining pending handlers when a matching handler does not propagate")
        void nonPropagatingHandlerClearsRemaining(Result terminalResult) {
            AtomicInteger firstCalls = new AtomicInteger();
            AtomicInteger secondCalls = new AtomicInteger();

            SignManager.runOnNextSignOpen(BuyOrderLayouts.CustomAmountSign.INSTANCE, event -> {
                firstCalls.incrementAndGet();
                return terminalResult;
            });
            SignManager.runOnNextSignOpen(OverviewLayouts.SearchSign.INSTANCE, event -> {
                secondCalls.incrementAndGet();
                return Result.CONSUMED;
            });

            SignEditScreen sign = mock(SignEditScreen.class);
            SignManager.dispatch(
                    new SignOpenEvent(sign),
                    new ScreenContext(sign, BazaarScreenType.BUY_ORDER_CUSTOM_AMOUNT_INPUT));

            assertEquals(1, firstCalls.get());
            assertEquals(0, secondCalls.get());
            assertEquals(0, SignManager.pendingCount());
        }

        @ParameterizedTest(name = "propagatingResult={0}")
        @MethodSource("propagatingResults")
        @DisplayName("runs matching handlers in FIFO order while keeping non-matching handlers queued")
        void propagatingHandlersRunFifoAndPreserveNonMatching(Result propagatingResult) {
            List<String> order = new ArrayList<>();

            SignManager.runOnNextSignOpen(OverviewLayouts.SearchSign.INSTANCE, event -> {
                order.add("search");
                return Result.CONSUMED;
            });
            SignManager.runOnNextSignOpen(BuyOrderLayouts.CustomAmountSign.INSTANCE, event -> {
                order.add("amount-1");
                return propagatingResult;
            });
            SignManager.runOnNextSignOpen(BuyOrderLayouts.CustomAmountSign.INSTANCE, event -> {
                order.add("amount-2");
                return propagatingResult;
            });

            SignEditScreen sign = mock(SignEditScreen.class);
            SignManager.dispatch(
                    new SignOpenEvent(sign),
                    new ScreenContext(sign, BazaarScreenType.BUY_ORDER_CUSTOM_AMOUNT_INPUT));

            assertEquals(List.of("amount-1", "amount-2"), order);
            assertEquals(1, SignManager.pendingCount());

            SignManager.dispatch(
                    new SignOpenEvent(sign),
                    new ScreenContext(sign, BazaarScreenType.SEARCH_ITEM_INPUT));

            assertEquals(List.of("amount-1", "amount-2", "search"), order);
            assertEquals(0, SignManager.pendingCount());
        }

        @Test
        @DisplayName("dequeues a throwing handler before invoking it so subsequent dispatches do not replay it")
        void throwingHandlerIsAlreadyDequeued() {
            AtomicInteger calls = new AtomicInteger();
            SignManager.runOnNextSignOpen(BuyOrderLayouts.CustomAmountSign.INSTANCE, event -> {
                calls.incrementAndGet();
                throw new IllegalStateException("handler boom");
            });

            SignEditScreen sign = mock(SignEditScreen.class);
            ScreenContext context = new ScreenContext(sign, BazaarScreenType.BUY_ORDER_CUSTOM_AMOUNT_INPUT);

            assertThrows(IllegalStateException.class, () -> SignManager.dispatch(new SignOpenEvent(sign), context));
            assertEquals(0, SignManager.pendingCount());

            assertDoesNotThrow(() -> SignManager.dispatch(new SignOpenEvent(sign), context));
            assertEquals(1, calls.get());
        }

        Stream<Result> terminalResults() {
            return Stream.of(Result.CONSUMED, Result.CANCELLED);
        }

        Stream<Result> propagatingResults() {
            return Stream.of(Result.HANDLED, Result.UNMODIFIED);
        }
    }

    @Nested
    @DisplayName("SignLayout#readLines")
    class SignLayoutReadLines {
        @Test
        @DisplayName("returns lines only when context matches layout, screen is a sign, and messages are non-null")
        void readsLinesWithGuards() {
            AbstractSignEditScreen sign = mock(
                    AbstractSignEditScreen.class,
                    Mockito.withSettings().extraInterfaces(AbstractSignEditScreenAccessor.class));
            String[] lines = {"42", "^^^^^^^^^^^^^^^", "Enter amount", "to order"};
            when(((AbstractSignEditScreenAccessor) sign).bazaarutils$getMessages()).thenReturn(lines);

            var layout = BuyOrderLayouts.CustomAmountSign.INSTANCE;
            assertArrayEquals(lines, layout.readLines(new ScreenContext(sign, BazaarScreenType.BUY_ORDER_CUSTOM_AMOUNT_INPUT)).orElseThrow());
            assertTrue(layout.readLines(null).isEmpty());
            assertTrue(layout.readLines(new ScreenContext(sign, BazaarScreenType.SEARCH_ITEM_INPUT)).isEmpty());
            assertTrue(layout.readLines(new ScreenContext(mock(Screen.class), BazaarScreenType.BUY_ORDER_CUSTOM_AMOUNT_INPUT)).isEmpty());

            when(((AbstractSignEditScreenAccessor) sign).bazaarutils$getMessages()).thenReturn(null);
            assertTrue(layout.readLines(new ScreenContext(sign, BazaarScreenType.BUY_ORDER_CUSTOM_AMOUNT_INPUT)).isEmpty());
        }
    }
}
