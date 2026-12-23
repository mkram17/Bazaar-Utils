package com.github.mkram17.bazaarutils.utils.minecraft.gui.sign;

import com.github.mkram17.bazaarutils.events.minecraft.SignOpenEvent;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.utils.Result;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.BuyOrderLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OverviewLayouts;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import net.minecraft.client.gui.screens.inventory.SignEditScreen;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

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

    @Test
    void nonMatchingSignLeavesHandlerQueuedUntilMatchingSignOpens() {
        AtomicInteger amountCalls = new AtomicInteger();
        SignManager.runOnNextSignOpen(BuyOrderLayouts.CustomAmountSign.INSTANCE, event -> {
            amountCalls.incrementAndGet();
            return Result.CONSUMED;
        });

        SignEditScreen sign = mock(SignEditScreen.class);
        SignOpenEvent openEvent = new SignOpenEvent(sign);

        SignManager.dispatch(openEvent, new ScreenContext(sign, BazaarScreenType.SEARCH_ITEM_INPUT));
        assertEquals(0, amountCalls.get());
        assertEquals(1, SignManager.pendingCount());

        SignManager.dispatch(openEvent, new ScreenContext(sign, BazaarScreenType.BUY_ORDER_CUSTOM_AMOUNT_INPUT));
        assertEquals(1, amountCalls.get());
        assertEquals(0, SignManager.pendingCount());
    }

    @Test
    void consumingMatchingHandlerClearsRemainingPendingHandlers() {
        AtomicInteger firstCalls = new AtomicInteger();
        AtomicInteger secondCalls = new AtomicInteger();

        SignManager.runOnNextSignOpen(BuyOrderLayouts.CustomAmountSign.INSTANCE, event -> {
            firstCalls.incrementAndGet();
            return Result.CONSUMED;
        });
        SignManager.runOnNextSignOpen(OverviewLayouts.SearchSign.INSTANCE, event -> {
            secondCalls.incrementAndGet();
            return Result.CONSUMED;
        });

        SignEditScreen sign = mock(SignEditScreen.class);
        SignManager.dispatch(new SignOpenEvent(sign), new ScreenContext(sign, BazaarScreenType.BUY_ORDER_CUSTOM_AMOUNT_INPUT));

        assertEquals(1, firstCalls.get());
        assertEquals(0, secondCalls.get());
        assertEquals(0, SignManager.pendingCount());
    }
}
