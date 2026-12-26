package com.github.mkram17.bazaarutils.features.gui.inventory;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.config.features.gui.InventoryConfigFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BazaarDataRegistryFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.modifier.DebugTooltipFixture;
import com.github.mkram17.bazaarutils.utils.Result;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderSlotPosition;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.item.SlotHighlight;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("OrderStatusHighlight")
class OrderStatusHighlightTest {
    private static final int ORDER_SLOT = 10;
    private static final int SETTLED_COLOR = 0xFFEEEEEE;
    private static final int COMPETITIVE_COLOR = 0xFF55FF55;
    private static final int MATCHED_COLOR = 0xFFFFFF55;
    private static final int OUTBID_COLOR = 0xFFFF5555;

    @org.junit.jupiter.api.Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @org.junit.jupiter.api.Order(2)
    @RegisterExtension
    final BazaarDataRegistryFixture registry = BazaarDataRegistryFixture.extension();

    @org.junit.jupiter.api.Order(3)
    @RegisterExtension
    final ProfileSessionFixture profileSession = ProfileSessionFixture.extension();

    @org.junit.jupiter.api.Order(4)
    @RegisterExtension
    final BazaarScreenFixture screenFixture = BazaarScreenFixture.extension();

    @RegisterExtension
    final InventoryConfigFixture config = InventoryConfigFixture.extension();

    @RegisterExtension
    final DebugTooltipFixture debugTooltip = DebugTooltipFixture.extension();

    private OrderStatusHighlight modifier;
    private StubContainer container;
    private ContainerScreen screen;
    private ScreenContext context;
    private Slot slot;
    private ItemStack stack;

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void setUp() {
        config.setOrderStatusHighlightEnabled(true)
                .setOrderStatusHighlightStyle(SlotHighlight.HighlightStyle.BACKGROUND)
                .setOrderStatusSelfOutbid(false)
                .setOrderStatusColors(SETTLED_COLOR, COMPETITIVE_COLOR, MATCHED_COLOR, OUTBID_COLOR);

        modifier = new OrderStatusHighlight();
        stack = ItemInfoFixtures.itemStack("BUY Mithril", "Amount: 64x");
        container = StubContainer.chest(4).put(ORDER_SLOT, stack);
        screen = container.asContainerScreen();
        context = screenFixture.setCurrentScreen(screen, BazaarScreenType.ORDERS_PAGE);
        slot = container.slot(screen, ORDER_SLOT);
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Highlight states and lore")
    class HighlightStatesAndLore {
        @ParameterizedTest(name = "{0}")
        @MethodSource("highlightCases")
        @DisplayName("computes highlight state, color, and lore across all order lifecycle states")
        void computesHighlightAndLoreAcrossLifecycle(HighlightCase testCase) {
            BookFixtures.product("MITHRIL").apiAt(1_000L).bid(testCase.marketBidPrice(), testCase.marketBidVol(), testCase.marketBidCount()).seed();
            screenFixture.bindRenderedOrder(ORDER_SLOT, testCase.order());

            assertEquals(testCase.expectedApplies(), modifier.appliesTo(stack, slot, context));
            assertTrue(modifier.appliesToDebug(stack, slot, context));

            List<Component> lore = new ArrayList<>(List.of(Component.literal("BUY Mithril"), Component.literal("Body")));
            Result result = modifier.modifyLore(stack, lore, null, slot, context);

            if (testCase.expectedApplies()) {
                assertEquals(Optional.of(testCase.expectedColor()), modifier.highlightColor(stack, slot));
                assertEquals(Result.HANDLED, result);
                assertEquals("BUY Mithril", lore.get(0).getString());
                assertEquals(testCase.expectedLabel(), lore.get(1).getString());
                assertEquals(TextColor.fromRgb(testCase.expectedColor() & 0xFFFFFF), lore.get(1).getStyle().getColor());
                assertTrue(lore.get(1).getStyle().isBold());
                if (testCase.expectMarketPriceLine()) {
                    assertTrue(lore.get(2).getString().startsWith("Market Price: "));
                    assertEquals("Body", lore.get(3).getString());
                } else {
                    assertEquals("Body", lore.get(2).getString());
                }
            } else {
                assertTrue(modifier.highlightColor(stack, slot).isEmpty());
                assertEquals(Result.UNMODIFIED, result);
            }
        }

        Stream<HighlightCase> highlightCases() {
            Order openBuy = OrderFixtures.buyOrder("MITHRIL", 10.0, 64, 1_000L);
            Order filledBuy = OrderFixtures.buy("MITHRIL").price(10.0).amount(64).placedAt(1_000L).filledAt(2_000L).build();
            Order expiredBuy = OrderFixtures.buy("MITHRIL")
                    .price(10.0).amount(64).fill(32).claimed(0)
                    .status(new OrderStatus.Expired(2_000L, new OrderStatus.Partial(1_500L, 1_800L)))
                    .placedAt(1_000L).lastUpdatedAt(2_000L).build();
            Order claimedBuy = OrderFixtures.buy("MITHRIL")
                    .price(10.0).amount(64).fill(64).claimed(64)
                    .slot(OrderSlotPosition.Terminal.INSTANCE)
                    .status(new OrderStatus.Claimed(2_000L))
                    .placedAt(1_000L).lastUpdatedAt(2_000L).build();
            Order cancelledBuy = OrderFixtures.buy("MITHRIL")
                    .price(10.0).amount(64).fill(0).claimed(0)
                    .slot(OrderSlotPosition.Terminal.INSTANCE)
                    .status(new OrderStatus.Cancelled(2_000L))
                    .placedAt(1_000L).lastUpdatedAt(2_000L).build();

            return Stream.of(
                    new HighlightCase("COMPETITIVE sole top bid", openBuy, 10.0, 64, 1,
                            true, COMPETITIVE_COLOR, "COMPETITIVE", false),
                    new HighlightCase("MATCHED shared top bid", openBuy, 10.0, 128, 2,
                            true, MATCHED_COLOR, "MATCHED", false),
                    new HighlightCase("OUTBID adds market price line", openBuy, 15.0, 64, 1,
                            true, OUTBID_COLOR, "OUTBID", true),
                    new HighlightCase("FILLED settled order", filledBuy, 10.0, 64, 1,
                            true, SETTLED_COLOR, "FILLED", false),
                    new HighlightCase("EXPIRED settled order", expiredBuy, 10.0, 64, 1,
                            true, SETTLED_COLOR, "EXPIRED", false),
                    new HighlightCase("Claimed terminal order inactive visually but debuggable", claimedBuy, 10.0, 64, 1,
                            false, null, null, false),
                    new HighlightCase("Cancelled terminal order inactive visually but debuggable", cancelledBuy, 10.0, 64, 1,
                            false, null, null, false));
        }

        record HighlightCase(
                String label,
                Order order,
                double marketBidPrice,
                long marketBidVol,
                int marketBidCount,
                boolean expectedApplies,
                @Nullable Integer expectedColor,
                @Nullable String expectedLabel,
                boolean expectMarketPriceLine
        ) {
            @Override
            public String toString() {
                return label;
            }
        }
    }

    @Nested
    @DisplayName("Highlight style routing")
    class HighlightStyleChannelRouting {
        @ParameterizedTest(name = "{0}")
        @EnumSource(SlotHighlight.HighlightStyle.class)
        @DisplayName("routes color strictly to the configured HighlightStyle channel")
        void routesColorToConfiguredChannel(SlotHighlight.HighlightStyle style) {
            config.setOrderStatusHighlightStyle(style);
            Order filled = OrderFixtures.buy("MITHRIL").price(10.0).amount(64).placedAt(1_000L).filledAt(2_000L).build();
            screenFixture.bindRenderedOrder(ORDER_SLOT, filled);

            assertEquals(style == SlotHighlight.HighlightStyle.BACKGROUND ? Optional.of(SETTLED_COLOR) : Optional.empty(),
                    modifier.backgroundColor(stack, slot));
            assertEquals(style == SlotHighlight.HighlightStyle.FOREGROUND ? Optional.of(SETTLED_COLOR) : Optional.empty(),
                    modifier.foregroundColor(stack, slot));
            assertEquals(style == SlotHighlight.HighlightStyle.BORDER ? Optional.of(SETTLED_COLOR) : Optional.empty(),
                    modifier.borderColor(stack, slot));
        }
    }

    @Nested
    @DisplayName("StackStateCache deduplication and invalidation")
    class StackStateCacheDeduplicationAndInvalidation {
        @Test
        @DisplayName("queries RenderedOrdersAPI once across all modifier and debug hooks for the same stack")
        void deduplicatesLookupsAcrossPipelineHooks() {
            Order filled = OrderFixtures.buy("MITHRIL").price(10.0).amount(64).placedAt(1_000L).filledAt(2_000L).build();
            screenFixture.bindRenderedOrder(ORDER_SLOT, filled);
            screenFixture.resetLookupCounts();

            assertTrue(modifier.appliesTo(stack, slot, context));
            assertEquals(Optional.of(SETTLED_COLOR), modifier.highlightColor(stack, slot));
            assertEquals(Result.HANDLED, modifier.modifyLore(stack, new ArrayList<>(List.of(Component.literal("BUY Mithril"))), null, slot, context));
            assertTrue(modifier.appliesToDebug(stack, slot, context));
            assertEquals(Result.HANDLED, modifier.appendDebugTooltip(stack, new ArrayList<>(List.of(Component.literal("BUY Mithril"))), slot, context));

            assertEquals(1, screenFixture.orderLookupCount());
        }

        @Test
        @DisplayName("invalidates when selfOutbid flips and carries forward highlight when id and status stay equal")
        void invalidatesOnSelfOutbidAndCarriesForwardOnMetadataUpdate() {
            // Two open self-orders at 10.0 (total 64 + 64 = 128) match market occupancy 128, count 2.
            Order primary = OrderFixtures.buyOrder("MITHRIL", 10.0, 64, 1_000L);
            Order sibling = OrderFixtures.buyOrder("MITHRIL", 10.0, 64, 1_100L);
            BookFixtures.product("MITHRIL").apiAt(1_000L).bid(10.0, 128, 2).seed();
            screenFixture.bindRenderedOrder(ORDER_SLOT, primary);
            screenFixture.bindRenderedOrder(11, sibling);

            assertEquals(Optional.of(COMPETITIVE_COLOR), modifier.highlightColor(stack, slot));

            // Flipping selfOutbid invalidates cache and changes COMPETITIVE -> MATCHED.
            config.setOrderStatusSelfOutbid(true);
            assertEquals(Optional.of(MATCHED_COLOR), modifier.highlightColor(stack, slot));

            // Same id + same status + same selfOutbid with bumped generation carries forward highlight while refreshing Order in debug tooltip.
            Order updatedClaim = OrderFixtures.buy("MITHRIL")
                    .price(10.0).amount(64).fill(0).claimed(0)
                    .placedAt(1_000L).lastUpdatedAt(2_000L)
                    .build().withId(primary.id());
            BookFixtures.product("MITHRIL").apiAt(2_000L).bid(99.0, 64, 1).seed();
            screenFixture.bindRenderedOrder(ORDER_SLOT, updatedClaim);
            // Because id, status, and selfOutbid are unchanged, highlight carries forward as MATCHED instead of recomputing OUTBID.
            assertEquals(Optional.of(MATCHED_COLOR), modifier.highlightColor(stack, slot));

            // Status transition (Set -> Filled) forces recomputation to SETTLED_COLOR.
            Order filledSameId = OrderFixtures.buy("MITHRIL").price(10.0).amount(64).placedAt(1_000L).filledAt(3_000L).build().withId(primary.id());
            screenFixture.bindRenderedOrder(ORDER_SLOT, filledSameId);
            assertEquals(Optional.of(SETTLED_COLOR), modifier.highlightColor(stack, slot));
        }
    }

    @Nested
    @DisplayName("Debug tooltip formatting")
    class DebugTooltipFormatting {
        @Test
        @DisplayName("appends shortId suffix and collapsed/expanded Order Data including missing-side dash")
        void formatsCollapsedAndExpandedDebugTooltip() {
            Order order = OrderFixtures.buy("MITHRIL").price(10.0).amount(64).placedAt(1_000L).filledAt(2_000L).build();
            // Seed BUY side only so SELL side displays "—".
            BookFixtures.product("MITHRIL").apiAt(1_000L).bid(10.0, 64, 1).seed();
            screenFixture.bindRenderedOrder(ORDER_SLOT, order);

            debugTooltip.setAltDown(false);
            List<Component> collapsed = new ArrayList<>(List.of(Component.literal("BUY Mithril")));
            assertEquals(Result.HANDLED, modifier.appendDebugTooltip(stack, collapsed, slot, context));
            assertEquals("BUY Mithril #" + order.shortId(), collapsed.get(0).getString());
            assertEquals("Order Data [Alt]", collapsed.get(2).getString());
            assertEquals(3, collapsed.size());

            debugTooltip.setAltDown(true);
            List<Component> expanded = new ArrayList<>(List.of(Component.literal("BUY Mithril")));
            assertEquals(Result.HANDLED, modifier.appendDebugTooltip(stack, expanded, slot, context));
            assertEquals("Order Data [ALT]", expanded.get(2).getString());
            assertTrue(expanded.get(3).getString().startsWith(" - Status: "));
            assertTrue(expanded.get(4).getString().contains("Sell: —"), () -> "Actual price line: " + expanded.get(4).getString());
            assertTrue(expanded.get(5).getString().startsWith(" - Slot: "));
            assertTrue(expanded.get(6).getString().startsWith(" - Attrib: "));
        }
    }

    @Nested
    @DisplayName("Constraints and null-slot guards")
    class ConstraintsAndNullSlotGuards {
        @Test
        @DisplayName("respects config toggle, ORDERS_PAGE screen constraint, CONTAINER source, and null/unmapped slots")
        void respectsConstraintsAndNullSlotGuards() {
            assertTrue(modifier.isEnabled());
            config.setOrderStatusHighlightEnabled(false);
            assertFalse(modifier.isEnabled());

            assertEquals(EnumSet.of(AbstractItemModifier.ModifierSource.CONTAINER), modifier.getModifierSources());
            Screen dummy = Mockito.mock(Screen.class, Mockito.withSettings().stubOnly());
            assertTrue(modifier.screenConstraints().matches(new ScreenContext(dummy, BazaarScreenType.ORDERS_PAGE)));
            assertFalse(modifier.screenConstraints().matches(new ScreenContext(dummy, BazaarScreenType.MAIN_PAGE)));

            assertFalse(modifier.appliesTo(stack, null, context));
            assertFalse(modifier.appliesToDebug(stack, null, context));
            assertTrue(modifier.highlightColor(stack, null).isEmpty());
            assertEquals(Result.UNMODIFIED, modifier.modifyLore(stack, new ArrayList<>(List.of(Component.literal("X"))), null, null, context));
            assertEquals(Result.UNMODIFIED, modifier.appendDebugTooltip(stack, new ArrayList<>(List.of(Component.literal("X"))), null, context));
        }
    }
}
