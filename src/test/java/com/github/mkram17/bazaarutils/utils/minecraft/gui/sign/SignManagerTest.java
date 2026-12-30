package com.github.mkram17.bazaarutils.utils.minecraft.gui.sign;

import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.events.minecraft.SignOpenEvent;
import com.github.mkram17.bazaarutils.mixins.accessors.AbstractSignEditScreenAccessor;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.BuyOrderLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OverviewLayouts;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.minecraft.client.gui.screens.inventory.SignEditScreen;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.InOrder;
import org.mockito.Mockito;
import tech.thatgravyboat.skyblockapi.api.events.location.ServerDisconnectEvent;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("SignManager & SignLayout")
class SignManagerTest {
    @Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @Order(2)
    @RegisterExtension
    final MinecraftClientFixture minecraft = MinecraftClientFixture.extension();

    @Order(3)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void setUp() {
        SignManager.cancelPending();
        eventBus.register(new SignManager());
    }

    @AfterEach
    void tearDown() {
        SignManager.cancelPending();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Single-slot pending sign lifecycle")
    class SingleSlotLifecycle {
        @Test
        @DisplayName("invokes callback with the opening SignEditScreen on matching layout and clears pending")
        void invokesCallbackOnMatchingSignAndClearsPending() {
            AtomicReference<SignEditScreen> received = new AtomicReference<>();
            SignManager.onNextSignOpen(BuyOrderLayouts.CustomAmountSign.INSTANCE, received::set);

            assertEquals(Optional.of(BuyOrderLayouts.CustomAmountSign.INSTANCE), SignManager.pendingLayout());

            SignEditScreen sign = mock(SignEditScreen.class);
            ScreenContext context = new ScreenContext(sign, BazaarScreenType.BUY_ORDER_CUSTOM_AMOUNT_INPUT);
            eventBus.post(new SignOpenEvent(sign, context));

            assertSame(sign, received.get());
            assertTrue(SignManager.pendingLayout().isEmpty());
        }

        @Test
        @DisplayName("discards pending action on non-matching sign so it cannot hijack a later sign")
        void discardsPendingOnNonMatchingSign() {
            AtomicInteger calls = new AtomicInteger();
            SignManager.onNextSignOpen(BuyOrderLayouts.CustomAmountSign.INSTANCE, sign -> calls.incrementAndGet());

            SignEditScreen otherSign = mock(SignEditScreen.class);
            eventBus.post(new SignOpenEvent(
                    otherSign, new ScreenContext(otherSign, BazaarScreenType.SEARCH_ITEM_INPUT)));

            assertEquals(0, calls.get());
            assertTrue(SignManager.pendingLayout().isEmpty());

            SignEditScreen matchingSign = mock(SignEditScreen.class);
            eventBus.post(new SignOpenEvent(
                    matchingSign, new ScreenContext(matchingSign, BazaarScreenType.BUY_ORDER_CUSTOM_AMOUNT_INPUT)));

            assertEquals(0, calls.get());
        }

        @Test
        @DisplayName("overwrites any prior pending action on re-arm (last-write-wins)")
        void overwritesPriorPendingAction() {
            AtomicInteger firstCalls = new AtomicInteger();
            AtomicInteger secondCalls = new AtomicInteger();

            SignManager.onNextSignOpen(BuyOrderLayouts.CustomAmountSign.INSTANCE, sign -> firstCalls.incrementAndGet());
            SignManager.onNextSignOpen(OverviewLayouts.SearchSign.INSTANCE, sign -> secondCalls.incrementAndGet());

            assertEquals(Optional.of(OverviewLayouts.SearchSign.INSTANCE), SignManager.pendingLayout());

            SignEditScreen sign = mock(SignEditScreen.class);
            eventBus.post(new SignOpenEvent(sign, new ScreenContext(sign, BazaarScreenType.SEARCH_ITEM_INPUT)));

            assertEquals(0, firstCalls.get());
            assertEquals(1, secondCalls.get());
            assertTrue(SignManager.pendingLayout().isEmpty());
        }

        @Test
        @DisplayName("clears pending when another non-sign screen opens, but preserves it across null close")
        void clearsOnNonSignScreenAndPreservesOnNullClose() {
            SignManager.onNextSignOpen(BuyOrderLayouts.CustomAmountSign.INSTANCE, sign -> {});

            Screen container = mock(Screen.class);
            eventBus.post(new ScreenChangeEvent.Pre(container, null));
            assertEquals(Optional.of(BuyOrderLayouts.CustomAmountSign.INSTANCE), SignManager.pendingLayout());

            Screen otherContainer = mock(Screen.class);
            eventBus.post(new ScreenChangeEvent.Pre(null, otherContainer));
            assertTrue(SignManager.pendingLayout().isEmpty());
        }

        @Test
        @DisplayName("clears pending on ProfileChangeEvent and ServerDisconnectEvent")
        void clearsOnProfileChangeAndDisconnect() {
            SignManager.onNextSignOpen(BuyOrderLayouts.CustomAmountSign.INSTANCE, sign -> {});
            eventBus.post(new ProfileChangeEvent("switch"));
            assertTrue(SignManager.pendingLayout().isEmpty());

            SignManager.onNextSignOpen(BuyOrderLayouts.CustomAmountSign.INSTANCE, sign -> {});
            eventBus.post(ServerDisconnectEvent.INSTANCE);
            assertTrue(SignManager.pendingLayout().isEmpty());
        }

        @Test
        @DisplayName("clears pending before invoking callback so a throwing callback is never replayed")
        void throwingCallbackIsAlreadyCleared() {
            AtomicInteger calls = new AtomicInteger();
            SignManager.onNextSignOpen(BuyOrderLayouts.CustomAmountSign.INSTANCE, sign -> {
                calls.incrementAndGet();
                throw new IllegalStateException("handler boom");
            });

            SignEditScreen sign = mock(SignEditScreen.class);
            ScreenContext context = new ScreenContext(sign, BazaarScreenType.BUY_ORDER_CUSTOM_AMOUNT_INPUT);

            assertThrows(IllegalStateException.class, () -> eventBus.post(new SignOpenEvent(sign, context)));
            assertTrue(SignManager.pendingLayout().isEmpty());

            assertDoesNotThrow(() -> eventBus.post(new SignOpenEvent(sign, context)));
            assertEquals(1, calls.get());
        }
    }

    @Nested
    @DisplayName("SignManager#setSignText and closeSign")
    class SetSignTextAndCloseSign {
        @Test
        @DisplayName("writes four lines synchronously onto the bound SignEditScreen and restores cursor row")
        void writesFourLinesAndRestoresRow() {
            SignEditScreen sign = mock(
                    SignEditScreen.class,
                    Mockito.withSettings().extraInterfaces(AbstractSignEditScreenAccessor.class));
            AbstractSignEditScreenAccessor accessor = (AbstractSignEditScreenAccessor) sign;
            when(accessor.bazaarutils$getLine()).thenReturn(2);

            SignManager.setSignText(sign, "64.5\nsecond", false);

            InOrder order = inOrder(accessor);
            order.verify(accessor).bazaarutils$setLine(0);
            order.verify(accessor).bazaarutils$setMessage("64.5");
            order.verify(accessor).bazaarutils$setLine(1);
            order.verify(accessor).bazaarutils$setMessage("second");
            order.verify(accessor).bazaarutils$setLine(2);
            order.verify(accessor).bazaarutils$setMessage("");
            order.verify(accessor).bazaarutils$setLine(3);
            order.verify(accessor).bazaarutils$setMessage("");
            order.verify(accessor).bazaarutils$setLine(2);
            assertTrue(minecraft.queuedTasks().isEmpty());
        }

        @Test
        @DisplayName("defers onClose via client.schedule when closeAfter is true and closes only if the same sign is still active")
        void defersCloseViaClientSchedule() {
            SignEditScreen sign = mock(
                    SignEditScreen.class,
                    Mockito.withSettings().extraInterfaces(AbstractSignEditScreenAccessor.class));
            minecraft.runTasksImmediately(false).withScreen(sign);

            SignManager.setSignText(sign, "42", true);

            verify(sign, never()).onClose();
            assertEquals(1, minecraft.queuedTasks().size());

            minecraft.drainTasks();
            verify(sign).onClose();
        }

        @Test
        @DisplayName("skips scheduled onClose when a different screen replaced the bound sign before the task runs")
        void skipsCloseWhenActiveScreenChanged() {
            SignEditScreen originalSign = mock(SignEditScreen.class);
            SignEditScreen replacementSign = mock(SignEditScreen.class);
            minecraft.runTasksImmediately(false).withScreen(originalSign);

            SignManager.closeSign(originalSign);
            assertEquals(1, minecraft.queuedTasks().size());

            minecraft.withScreen(replacementSign);
            minecraft.drainTasks();

            verify(originalSign, never()).onClose();
            verify(replacementSign, never()).onClose();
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
