package com.github.mkram17.bazaarutils.features.gui.inventory.restrictions;

import com.github.mkram17.bazaarutils.core.Result;
import com.github.mkram17.bazaarutils.data.HandledOrderAPI;
import com.github.mkram17.bazaarutils.data.RenderedOrdersAPI;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversionsTestBridge;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.bazaar.requests.OrderClaimCapture;
import com.github.mkram17.bazaarutils.data.bazaar.sources.gui.OrdersScreenDataSource;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerActionEvent;
import com.github.mkram17.bazaarutils.features.ItemModifiers;
import com.github.mkram17.bazaarutils.features.gui.inventory.highlights.OrderCoopHighlight;
import com.github.mkram17.bazaarutils.features.gui.inventory.highlights.OrderStatusHighlight;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.assertions.OrderAssertions;
import com.github.mkram17.bazaarutils.testsupport.assertions.RestrictionAssertions;
import com.github.mkram17.bazaarutils.testsupport.config.features.gui.InventoryConfigFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BazaarDataRegistryFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.pipeline.OrderRequestBufferFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.pipeline.OrderResolutionAuditFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.InMemoryOrderStore;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.features.ItemModifiersRegistryFixture;
import com.github.mkram17.bazaarutils.testsupport.features.gui.inventory.restrictions.RestrictionFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.components.CustomDataComponentsFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.VisualItemFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.modifier.DebugTooltipFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxContext;
import com.github.mkram17.bazaarutils.utils.minecraft.components.CustomDataComponents;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.item.SlotHighlight;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mockito;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;
import tech.thatgravyboat.skyblockapi.api.events.screen.ItemTooltipEvent;
import tech.thatgravyboat.skyblockapi.api.events.screen.ScreenInitializedEvent;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("OrderCoopRestrictions")
class OrderCoopRestrictionsTest {
    private static final int ALICE_SLOT = 10;
    private static final int UNKNOWN_PEER_SLOT = 11;
    private static final int SELF_IN_COOP_SLOT = 12;
    private static final int SELF_SLOT = 13;
    private static final int UNTRACKED_SLOT = 4;
    private static final int BOB_BUY_SLOT = 19;
    private static final int COOP_COLOR = 0xFF55FFFF;
    private static final int SETTLED_COLOR = 0xFFEEEEEE;
    private static final int COMPETITIVE_COLOR = 0xFF55FF55;

    private final AtomicLong clockMs = new AtomicLong(1_000_000_000L);

    @org.junit.jupiter.api.Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @org.junit.jupiter.api.Order(2)
    @RegisterExtension
    final BazaarDataRegistryFixture dataRegistry = BazaarDataRegistryFixture.extension();

    @org.junit.jupiter.api.Order(3)
    @RegisterExtension
    final OrderResolutionAuditFixture audit = OrderResolutionAuditFixture.extension(clockMs::get);

    @org.junit.jupiter.api.Order(4)
    @RegisterExtension
    final ProfileSessionFixture profileSession = ProfileSessionFixture.extension();

    @org.junit.jupiter.api.Order(5)
    @RegisterExtension
    final InMemoryOrderStore orderStore = InMemoryOrderStore.extension();

    @org.junit.jupiter.api.Order(6)
    @RegisterExtension
    final OrderRequestBufferFixture outbox = OrderRequestBufferFixture.extension(clockMs::get, orderStore);

    @org.junit.jupiter.api.Order(7)
    @RegisterExtension
    final BazaarScreenFixture screenFixture = BazaarScreenFixture.extension();

    @org.junit.jupiter.api.Order(8)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    @org.junit.jupiter.api.Order(9)
    @RegisterExtension
    final InventoryConfigFixture config = InventoryConfigFixture.extension();

    @org.junit.jupiter.api.Order(10)
    @RegisterExtension
    final PlayerChatFixture playerChat = PlayerChatFixture.extension();

    @org.junit.jupiter.api.Order(11)
    @RegisterExtension
    final VisualItemFixture visualItems = VisualItemFixture.extension();

    @org.junit.jupiter.api.Order(12)
    @RegisterExtension
    final ItemModifiersRegistryFixture modifierRegistry = ItemModifiersRegistryFixture.extension();

    @org.junit.jupiter.api.Order(13)
    @RegisterExtension
    final CustomDataComponentsFixture customDataComponents = CustomDataComponentsFixture.extension();

    @org.junit.jupiter.api.Order(14)
    @RegisterExtension
    final DebugTooltipFixture debugTooltip = DebugTooltipFixture.extension();

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Enablement, screen constraints, and rule decoupling")
    class EnablementAndScreenConstraints {
        @ParameterizedTest(name = "toggle={0}, preset={1} -> enabled={2}")
        @CsvSource(delimiter = '|', value = {
                "false | NONE         | false",
                "false | COOP_ORDERS  | false",
                "false | ALL          | false",
                "true  | NONE         | false",
                "true  | INSTANT_SELL | false",
                "true  | SELL_SACKS   | false",
                "true  | COOP_ORDERS  | true",
                "true  | ALL          | true"
        })
        @DisplayName("requires both master restrictions toggle and COOP_ORDERS feature selection")
        void requiresMasterToggleAndCoopOrdersFeature(boolean toggle, String preset, boolean expectedEnabled) {
            RestrictionFeature[] features = switch (preset) {
                case "NONE" -> new RestrictionFeature[0];
                case "INSTANT_SELL" -> new RestrictionFeature[]{RestrictionFeature.INSTANT_SELL};
                case "SELL_SACKS" -> new RestrictionFeature[]{RestrictionFeature.SELL_SACKS};
                case "COOP_ORDERS" -> new RestrictionFeature[]{RestrictionFeature.COOP_ORDERS};
                case "ALL" -> RestrictionFeature.values();
                default -> throw new IllegalArgumentException(preset);
            };
            config.setRestrictionsEnabled(toggle).enableFeatures(features);

            var restrictions = eventBus.register(new OrderCoopRestrictions());
            assertEquals(expectedEnabled, restrictions.isEnabled());
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(BazaarScreenType.class)
        @DisplayName("matches only ORDERS_PAGE")
        void matchesOnlyOrdersPage(BazaarScreenType screenType) {
            var restrictions = eventBus.register(new OrderCoopRestrictions());
            Screen dummy = mock(Screen.class, Mockito.withSettings().stubOnly());
            assertEquals(
                    screenType == BazaarScreenType.ORDERS_PAGE,
                    restrictions.screenConstraints().matches(new ScreenContext(dummy, screenType)));
        }

        @Test
        @DisplayName("operates independently of numeric and string rules and ignores SelfInCoop orders even when rules match")
        void operatesIndependentlyOfUserConfiguredRules() {
            config.setRestrictionsEnabled(true)
                    .enableFeatures(RestrictionFeature.COOP_ORDERS)
                    .setClicksOverride(2)
                    .setNumericRules(RestrictionFixtures.priceAbove(1).build())
                    .setStringRules(RestrictionFixtures.named("Mithril").build());

            Order peer = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).slot(ALICE_SLOT).placedAt(1_000L).coopPeer("Alice").build();
            Order selfInCoop = OrderFixtures.sell("MITHRIL").price(100.0).amount(64).slot(SELF_IN_COOP_SLOT).placedAt(1_000L).selfInCoop().build();

            ItemStack peerStack = ItemInfoFixtures.itemStack("SELL Mithril");
            ItemStack selfStack = ItemInfoFixtures.itemStack("SELL Mithril");
            StubContainer container = StubContainer.chest(4)
                    .put(ALICE_SLOT, peerStack)
                    .put(SELF_IN_COOP_SLOT, selfStack);
            ContainerScreen screen = container.asContainerScreen();
            ScreenContext context = screenFixture.setCurrentScreen(screen, BazaarScreenType.ORDERS_PAGE);
            screenFixture.bindRenderedOrders(Map.of(ALICE_SLOT, peer, SELF_IN_COOP_SLOT, selfInCoop));

            var restrictions = eventBus.register(new OrderCoopRestrictions());
            eventBus.post(container.loadedEvent(screen, BazaarScreenType.ORDERS_PAGE, "Co-op Bazaar Orders"));

            Slot selfSlot = container.slot(screen, SELF_IN_COOP_SLOT);
            assertEquals(Result.UNMODIFIED, restrictions.onClick(selfStack, container.preClick(screen, context, selfSlot)));

            config.clearRules();
            eventBus.post(container.loadedEvent(screen, BazaarScreenType.ORDERS_PAGE, "Co-op Bazaar Orders"));
            Slot aliceSlot = container.slot(screen, ALICE_SLOT);
            assertEquals(Result.CANCELLED, restrictions.onClick(peerStack, container.preClick(screen, context, aliceSlot)));
            assertEquals(1, restrictions.getClicks(ALICE_SLOT));
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("State loading guards")
    class StateLoadingGuards {
        @ParameterizedTest(name = "{0}")
        @MethodSource("loadGuardCases")
        @DisplayName("guards makeState on RenderedOrdersAPI.isOpen(), non-empty bySlot(), and in-bounds container slots")
        void guardsStateLoading(LoadGuardCase testCase) {
            config.setRestrictionsEnabled(true)
                    .enableFeatures(RestrictionFeature.COOP_ORDERS)
                    .setClicksOverride(2);

            ItemStack aliceStack = ItemInfoFixtures.itemStack("SELL Mithril");
            ItemStack selfStack = ItemInfoFixtures.itemStack("SELL Diamond");
            ItemStack nonOrderStack = ItemInfoFixtures.itemStack("Border Glass");
            StubContainer container = StubContainer.chest(4)
                    .put(ALICE_SLOT, aliceStack)
                    .put(UNKNOWN_PEER_SLOT, ItemInfoFixtures.itemStack("SELL Gold"))
                    .put(SELF_IN_COOP_SLOT, selfStack)
                    .put(SELF_SLOT, ItemInfoFixtures.itemStack("SELL Coal"))
                    .put(UNTRACKED_SLOT, nonOrderStack);
            ContainerScreen screen = container.asContainerScreen();
            ScreenContext context = screenFixture.setCurrentScreen(screen, BazaarScreenType.ORDERS_PAGE);

            if (testCase.openPage()) {
                if (testCase.ordersBySlot().isEmpty()) {
                    screenFixture.openEmptyOrdersPage();
                } else {
                    screenFixture.bindRenderedOrders(testCase.ordersBySlot());
                }
            } else {
                screenFixture.clearFrozenOrders();
                orderStore.seed(profileSession.requireActiveProfile(), testCase.ordersBySlot().values().stream().toList());
            }

            var restrictions = eventBus.register(new OrderCoopRestrictions());
            eventBus.post(container.loadedEvent(screen, BazaarScreenType.ORDERS_PAGE, "Co-op Bazaar Orders"));

            assertEquals(testCase.expectStatePresent(), restrictions.getState().isPresent());
            assertEquals(testCase.expectAliceRestricted(), restrictions.appliesTo(aliceStack, container.slot(screen, ALICE_SLOT), context));
            assertEquals(testCase.expectSelfClear(), appliesToDebugFor(restrictions, selfStack, container.slot(screen, SELF_IN_COOP_SLOT), context));
            assertFalse(restrictions.appliesTo(selfStack, container.slot(screen, SELF_IN_COOP_SLOT), context));
            assertFalse(appliesToDebugFor(restrictions, nonOrderStack, container.slot(screen, UNTRACKED_SLOT), context));

            Slot aliceSlot = container.slot(screen, ALICE_SLOT);
            Result clickResult = restrictions.onClick(aliceStack, container.preClick(screen, context, aliceSlot));
            assertEquals(testCase.expectAliceRestricted() ? Result.CANCELLED : Result.UNMODIFIED, clickResult);
        }

        Stream<LoadGuardCase> loadGuardCases() {
            Order alice = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).slot(ALICE_SLOT).placedAt(1_000L).coopPeer("Alice").build();
            Order unknown = OrderFixtures.sell("GOLD").price(5.0).amount(64).slot(UNKNOWN_PEER_SLOT).placedAt(1_000L).unknownCoopPeer().build();
            Order selfInCoop = OrderFixtures.sell("DIAMOND").price(20.0).amount(32).slot(SELF_IN_COOP_SLOT).placedAt(1_000L).selfInCoop().build();
            Order self = OrderFixtures.sell("COAL").price(2.0).amount(32).slot(SELF_SLOT).placedAt(1_000L).build();
            Order offBounds = OrderFixtures.sell("EMERALD").price(30.0).amount(16).slot(99).placedAt(1_000L).coopPeer("Alice").build();

            return Stream.of(
                    new LoadGuardCase("closed screen ignores live storage projection", false, Map.of(ALICE_SLOT, alice), false, false, false),
                    new LoadGuardCase("open empty Orders page stays empty", true, Map.of(), false, false, false),
                    new LoadGuardCase("order slot outside container bounds stays empty", true, Map.of(99, offBounds), false, false, false),
                    new LoadGuardCase("mixed open page restricts only peer slots and tracks self slots as clear", true,
                            Map.of(ALICE_SLOT, alice, UNKNOWN_PEER_SLOT, unknown, SELF_IN_COOP_SLOT, selfInCoop, SELF_SLOT, self),
                            true, true, true));
        }

        record LoadGuardCase(
                String label,
                boolean openPage,
                Map<Integer, Order> ordersBySlot,
                boolean expectStatePresent,
                boolean expectAliceRestricted,
                boolean expectSelfClear
        ) {
            @Override
            public String toString() {
                return label;
            }
        }
    }

    @Nested
    @DisplayName("Per-slot safety clicks, lore, chat, debug, and overlap isolation")
    class PerSlotSafetyClicksLoreChatAndDebug {
        private Order aliceOrder;
        private Order unknownPeerOrder;
        private Order selfInCoopOrder;
        private Order selfOrder;
        private ItemStack aliceStack;
        private ItemStack unknownStack;
        private ItemStack selfInCoopStack;
        private ItemStack selfStack;
        private ItemStack untrackedStack;
        private StubContainer container;
        private ContainerScreen screen;
        private ScreenContext context;
        private OrderCoopRestrictions restrictions;

        @BeforeEach
        void setUpScene() {
            config.setRestrictionsEnabled(true)
                    .enableFeatures(RestrictionFeature.COOP_ORDERS)
                    .setClicksOverride(2);

            aliceOrder = OrderFixtures.sell("MITHRIL").price(10.0).amount(64).slot(ALICE_SLOT).placedAt(1_000L).coopPeer("Alice").build();
            unknownPeerOrder = OrderFixtures.sell("GOLD").price(5.0).amount(64).slot(UNKNOWN_PEER_SLOT).placedAt(1_000L).unknownCoopPeer().build();
            selfInCoopOrder = OrderFixtures.sell("DIAMOND").price(20.0).amount(32).slot(SELF_IN_COOP_SLOT).placedAt(1_000L).selfInCoop().build();
            selfOrder = OrderFixtures.sell("COAL").price(2.0).amount(32).slot(SELF_SLOT).placedAt(1_000L).build();

            aliceStack = ItemInfoFixtures.itemStack("SELL Mithril", "Body A");
            unknownStack = ItemInfoFixtures.itemStack("SELL Gold", "Body U");
            selfInCoopStack = ItemInfoFixtures.itemStack("SELL Diamond", "Body S");
            selfStack = ItemInfoFixtures.itemStack("SELL Coal", "Body O");
            untrackedStack = ItemInfoFixtures.itemStack("Border Glass");

            Inventory playerInventory = StubContainer.stubPlayerInventory(ALICE_SLOT, aliceStack);
            container = StubContainer.chest(4)
                    .put(ALICE_SLOT, aliceStack)
                    .put(UNKNOWN_PEER_SLOT, unknownStack)
                    .put(SELF_IN_COOP_SLOT, selfInCoopStack)
                    .put(SELF_SLOT, selfStack)
                    .put(UNTRACKED_SLOT, untrackedStack);
            screen = container.asContainerScreen(playerInventory);
            context = screenFixture.setCurrentScreen(screen, BazaarScreenType.ORDERS_PAGE);
            screenFixture.bindRenderedOrders(Map.of(
                    ALICE_SLOT, aliceOrder,
                    UNKNOWN_PEER_SLOT, unknownPeerOrder,
                    SELF_IN_COOP_SLOT, selfInCoopOrder,
                    SELF_SLOT, selfOrder));

            restrictions = eventBus.register(new OrderCoopRestrictions());
            eventBus.post(container.loadedEvent(screen, BazaarScreenType.ORDERS_PAGE, "Co-op Bazaar Orders"));
        }

        @Test
        @DisplayName("isolates counters across named and unnamed peer slots, formats exact chat messages, and leaves Self/SelfInCoop clear")
        void isolatesCountersAndFormatsChatLoreAndDebug() {
            debugTooltip.setAltDown(true);

            Slot aliceSlot = container.slot(screen, ALICE_SLOT);
            Slot unknownSlot = container.slot(screen, UNKNOWN_PEER_SLOT);
            Slot selfInCoopSlot = container.slot(screen, SELF_IN_COOP_SLOT);
            Slot selfSlot = container.slot(screen, SELF_SLOT);
            Slot untrackedSlot = container.slot(screen, UNTRACKED_SLOT);
            Slot overlapPlayerSlot = container.playerSlot(screen, ALICE_SLOT);

            // Initial debug tooltips: Alice blocking (0/2), SelfInCoop/Self clear, untracked absent.
            List<Component> aliceDebug0 = RestrictionFixtures.mutableLore("SELL Mithril");
            assertEquals(Result.HANDLED, appendDebugFor(restrictions, aliceStack, aliceDebug0, aliceSlot, context));
            RestrictionAssertions.assertDebugTooltip(aliceDebug0, 1, "Order Coop Restrictions: blocking (0/2)", true,
                    List.of("Rule: CO-OP PEER (Alice)"));

            // Self and SelfInCoop proceed uncanceled with zero chat messages and clear debug status.
            for (Slot s : new Slot[]{selfInCoopSlot, selfSlot, untrackedSlot, overlapPlayerSlot}) {
                assertEquals(Result.UNMODIFIED, restrictions.onClick(s.getItem(), container.preClick(screen, context, s)));
                assertFalse(restrictions.appliesTo(s.getItem(), s, context));
                RestrictionAssertions.assertNoPatch(restrictions.patchComponents(s.getItem(), s));
            }
            assertTrue(playerChat.infoMessages().isEmpty());
            assertEquals(0, restrictions.getClicks(ALICE_SLOT));
            assertFalse(appliesToDebugFor(restrictions, aliceStack, overlapPlayerSlot, context));
            assertFalse(appliesToDebugFor(restrictions, untrackedStack, untrackedSlot, context));

            List<Component> selfDebug = RestrictionFixtures.mutableLore("SELL Diamond");
            assertEquals(Result.HANDLED, appendDebugFor(restrictions, selfInCoopStack, selfDebug, selfInCoopSlot, context));
            RestrictionAssertions.assertDebugTooltip(selfDebug, 1, "Order Coop Restrictions: clear", true, List.of("Rules: none"));

            // Click Alice twice (cancelled) -> third click proceeds.
            assertEquals(Result.CANCELLED, restrictions.onClick(aliceStack, container.preClick(screen, context, aliceSlot)));
            assertEquals("Co-op order protected: CO-OP PEER (Alice) (Safety Clicks Left: 1)", playerChat.infoMessages().getFirst().text());
            List<Component> aliceDebug1 = RestrictionFixtures.mutableLore("SELL Mithril");
            assertEquals(Result.HANDLED, appendDebugFor(restrictions, aliceStack, aliceDebug1, aliceSlot, context));
            RestrictionAssertions.assertDebugTooltip(aliceDebug1, 1, "Order Coop Restrictions: blocking (1/2)", true,
                    List.of("Rule: CO-OP PEER (Alice)"));

            assertEquals(Result.CANCELLED, restrictions.onClick(aliceStack, container.preClick(screen, context, aliceSlot)));
            assertEquals("Co-op order protected: CO-OP PEER (Alice) (Safety Clicks Left: 0)", playerChat.infoMessages().get(1).text());
            List<Component> aliceDebug2 = RestrictionFixtures.mutableLore("SELL Mithril");
            assertEquals(Result.HANDLED, appendDebugFor(restrictions, aliceStack, aliceDebug2, aliceSlot, context));
            RestrictionAssertions.assertDebugTooltip(aliceDebug2, 1, "Order Coop Restrictions: overridden (2/2)", true,
                    List.of("Rule: CO-OP PEER (Alice)"));

            assertEquals(Result.UNMODIFIED, restrictions.onClick(aliceStack, container.preClick(screen, context, aliceSlot)));

            // Unnamed peer slot remains untouched at 0 clicks with full safety lore & patch.
            assertEquals(0, restrictions.getClicks(UNKNOWN_PEER_SLOT));
            RestrictionAssertions.assertSafetyClicksPatch(restrictions.patchComponents(unknownStack, unknownSlot), 2);
            List<Component> unknownLore = RestrictionFixtures.mutableLore("SELL Gold", "Body U");
            assertEquals(Result.HANDLED, modifyLoreFor(restrictions, unknownStack, unknownLore, unknownSlot, context));
            RestrictionAssertions.assertSafetyClicksLore(unknownLore, "SELL Gold", 2, true, List.of("Body U"));

            assertEquals(Result.CANCELLED, restrictions.onClick(unknownStack, container.preClick(screen, context, unknownSlot)));
            assertEquals("Co-op order protected: CO-OP PEER (Safety Clicks Left: 1)", playerChat.infoMessages().get(2).text());
        }

        @ParameterizedTest(name = "action={0}")
        @MethodSource("gatedOrderActions")
        @DisplayName("gates ORDER_SLOT mouse and keyboard ContainerActions on peer slots")
        void gatesMouseAndKeyboardActions(ContainerAction gatedAction) {
            Slot aliceSlot = container.slot(screen, ALICE_SLOT);
            assertEquals(Result.CANCELLED, restrictions.onClick(aliceStack, container.action(aliceSlot).screen(screen).context(context).click(gatedAction).pre()));
            assertEquals(1, restrictions.getClicks(ALICE_SLOT));
        }

        @Test
        @DisplayName("never blocks when clicksOverride is zero and reports overridden (0/0)")
        void zeroThresholdReportsOverridden() {
            config.setClicksOverride(0);
            Slot aliceSlot = container.slot(screen, ALICE_SLOT);

            assertEquals(Result.UNMODIFIED, restrictions.onClick(aliceStack, container.preClick(screen, context, aliceSlot)));
            assertFalse(restrictions.appliesTo(aliceStack, aliceSlot, context));

            List<Component> debug = RestrictionFixtures.mutableLore("SELL Mithril");
            assertEquals(Result.HANDLED, appendDebugFor(restrictions, aliceStack, debug, aliceSlot, context));
            RestrictionAssertions.assertDebugTooltip(debug, 1, "Order Coop Restrictions: overridden (0/0)", false, List.of());
        }

        @Test
        @DisplayName("reports disabled when COOP_ORDERS is cleared mid-screen and resets counts on init and reload")
        void respectsMidScreenDisableAndResetsOnInitAndReload() {
            Slot aliceSlot = container.slot(screen, ALICE_SLOT);
            assertEquals(Result.CANCELLED, restrictions.onClick(aliceStack, container.preClick(screen, context, aliceSlot)));
            assertEquals(1, restrictions.getClicks(ALICE_SLOT));

            config.enableFeatures();
            assertFalse(restrictions.isEnabled());

            config.enableFeatures(RestrictionFeature.COOP_ORDERS);
            assertTrue(restrictions.isEnabled());
            eventBus.post(new ScreenInitializedEvent(screen));
            assertEquals(0, restrictions.getClicks(ALICE_SLOT));
            assertTrue(restrictions.getState().isEmpty());

            eventBus.post(container.loadedEvent(screen, BazaarScreenType.ORDERS_PAGE, "Co-op Bazaar Orders"));
            assertEquals(Result.CANCELLED, restrictions.onClick(aliceStack, container.preClick(screen, context, aliceSlot)));
            assertEquals(1, restrictions.getClicks(ALICE_SLOT));

            eventBus.post(container.loadedEvent(screen, BazaarScreenType.ORDERS_PAGE, "Co-op Bazaar Orders"));
            assertEquals(0, restrictions.getClicks(ALICE_SLOT));
        }

        static Stream<ContainerAction> gatedOrderActions() {
            return Stream.of(
                    ContainerAction.LEFT,
                    ContainerAction.RIGHT,
                    ContainerAction.SHIFT_LEFT,
                    ContainerAction.SHIFT_RIGHT,
                    new ContainerAction.Swap(new ContainerAction.SwapTarget.Hotbar(0)),
                    ContainerAction.SWAP_OFFHAND,
                    ContainerAction.DROP_ONE,
                    ContainerAction.DROP_STACK);
        }
    }

    @Nested
    @DisplayName("End-to-end Co-op Bazaar Orders pipeline")
    class EndToEndCoopOrdersPipeline {
        @BeforeEach
        void setUpPipelineEnv() {
            BazaarConversionsTestBridge.seedDefaults(Map.of());
            TaxContext.QUAD_TAXES_OVERRIDE.set(false);
            Inventory playerInventory = StubContainer.stubPlayerInventory();
            LocalPlayer localPlayer = mock(LocalPlayer.class, Mockito.withSettings().stubOnly());
            when(localPlayer.getInventory()).thenReturn(playerInventory);
            profileSession.setLocalPlayer(localPlayer);
        }

        @AfterEach
        void tearDownPipelineEnv() {
            TaxContext.QUAD_TAXES_OVERRIDE.reset();
            eventBus.post(new ProfileChangeEvent("cleanup"));
        }

        @Test
        @DisplayName("reconciles real co-op lore, composes highlights and safety lore, prevents phantom claims/focus, and releases on override")
        void runsFullCoopOrdersPipeline() {
            config.setRestrictionsEnabled(true)
                    .enableFeatures(RestrictionFeature.COOP_ORDERS)
                    .setClicksOverride(2)
                    .setOrderCoopHighlightEnabled(true)
                    .setOrderCoopHighlightStyle(SlotHighlight.HighlightStyle.BORDER)
                    .setOrderCoopHighlightColor(COOP_COLOR)
                    .setOrderStatusHighlightEnabled(true)
                    .setOrderStatusHighlightStyle(SlotHighlight.HighlightStyle.BACKGROUND)
                    .setOrderStatusColors(SETTLED_COLOR, COMPETITIVE_COLOR, 0xFFFFFF55, 0xFFFF5555);

            BookFixtures.product("FIG_LOG").apiAt(1_000L).bid(5.0, 100, 1).seed();

            eventBus.register(new OrdersScreenDataSource());
            OrderCoopRestrictions restrictions = eventBus.register(new OrderCoopRestrictions());
            eventBus.register(new ItemModifiers(List.of()));
            eventBus.register(new OrderClaimCapture());
            eventBus.register(new HandledOrderAPI());

            modifierRegistry.setStaticModifiers(new OrderStatusHighlight(), restrictions);
            modifierRegistry.registerDynamic(new OrderCoopHighlight());

            ItemStack aliceStack = ItemInfoFixtures.itemStack(
                    "SELL Mithril",
                    "Offer amount: 100x",
                    "Filled: 100/100 100%!",
                    "Price per unit: 10.0 coins",
                    "You have 987.5 coins to claim!",
                    "By: [MVP+] Alice");
            ItemStack selfStack = ItemInfoFixtures.itemStack(
                    "SELL Mithril",
                    "Offer amount: 100x",
                    "Filled: 100/100 100%!",
                    "Price per unit: 10.0 coins",
                    "You have 987.5 coins to claim!",
                    "By: TestPlayer");
            ItemStack bobStack = ItemInfoFixtures.itemStack(
                    "BUY Fig Log",
                    "Order amount: 100x",
                    "Price per unit: 5.0 coins",
                    "By: [VIP] Bob",
                    "Expires in 10h!");

            StubContainer container = StubContainer.chest(6)
                    .put(ALICE_SLOT, aliceStack)
                    .put(UNKNOWN_PEER_SLOT, selfStack)
                    .put(BOB_BUY_SLOT, bobStack);
            ContainerScreen screen = container.asContainerScreen(profileSession.minecraftClient().player.getInventory());
            ScreenContext context = screenFixture.setCurrentScreen(screen, BazaarScreenType.ORDERS_PAGE);

            eventBus.post(container.loadedEvent(screen, BazaarScreenType.ORDERS_PAGE, "Co-op Bazaar Orders"));

            // 1. RenderedOrdersAPI resolved co-op attributions from real hypixel lore.
            assertTrue(RenderedOrdersAPI.isOpen());
            Order aliceOrder = RenderedOrdersAPI.get(ALICE_SLOT).orElseThrow();
            Order selfOrder = RenderedOrdersAPI.get(UNKNOWN_PEER_SLOT).orElseThrow();
            Order bobOrder = RenderedOrdersAPI.get(BOB_BUY_SLOT).orElseThrow();
            assertEquals(OrderAttribution.CoopPeer.of("Alice"), aliceOrder.attribution());
            assertEquals(OrderAttribution.SelfInCoop.INSTANCE, selfOrder.attribution());
            assertEquals(OrderAttribution.CoopPeer.of("Bob"), bobOrder.attribution());

            // 2. Visual composition via real ItemModifiers pipeline.
            var aliceVisual = visualItems.replacement(aliceStack).orElseThrow();
            assertEquals(COOP_COLOR, aliceVisual.builder().getBorderColor());
            assertEquals(SETTLED_COLOR, aliceVisual.builder().getBackgroundColor());
            assertEquals(Optional.of("2"), customSizeOf(aliceVisual));

            var selfVisual = visualItems.replacement(selfStack).orElseThrow();
            assertEquals(0, selfVisual.builder().getBorderColor());
            assertEquals(SETTLED_COLOR, selfVisual.builder().getBackgroundColor());
            assertTrue(customSizeOf(selfVisual).isEmpty());

            var bobVisual = visualItems.replacement(bobStack).orElseThrow();
            assertEquals(COOP_COLOR, bobVisual.builder().getBorderColor());
            assertEquals(COMPETITIVE_COLOR, bobVisual.builder().getBackgroundColor());
            assertEquals(Optional.of("2"), customSizeOf(bobVisual));

            // 3. Dual lore stacking on Alice's filled peer order.
            List<Component> tooltip = RestrictionFixtures.mutableLore("SELL Mithril", "Offer amount: 100x");
            eventBus.post(new ItemTooltipEvent(aliceVisual.visual(), tooltip));
            List<String> tooltipText = tooltip.stream().map(Component::getString).toList();
            assertTrue(tooltipText.contains("FILLED"), () -> "Tooltip missing FILLED: " + tooltipText);
            assertTrue(tooltipText.contains("₿ Safety clicks remaining: 2"), () -> "Tooltip missing safety line: " + tooltipText);

            // 4. Two blocked clicks on Alice decrement CUSTOM_SIZE 2 -> 1 -> absent without phantom claims.
            ContainerActionEvent.Pre aliceClick1 = dispatchClick(container, screen, context, ALICE_SLOT);
            assertTrue(aliceClick1.isCancelled());
            assertEquals("Co-op order protected: CO-OP PEER (Alice) (Safety Clicks Left: 1)", playerChat.infoMessages().getFirst().text());
            var aliceAfter1 = visualItems.replacement(aliceStack).orElseThrow();
            assertEquals(Optional.of("1"), customSizeOf(aliceAfter1));
            assertEquals(COOP_COLOR, aliceAfter1.builder().getBorderColor());
            assertEquals(SETTLED_COLOR, aliceAfter1.builder().getBackgroundColor());
            assertTrue(outbox.pending(profileSession.requireActiveProfile()).isEmpty());

            ContainerActionEvent.Pre aliceClick2 = dispatchClick(container, screen, context, ALICE_SLOT);
            assertTrue(aliceClick2.isCancelled());
            assertEquals("Co-op order protected: CO-OP PEER (Alice) (Safety Clicks Left: 0)", playerChat.infoMessages().get(1).text());
            var aliceAfter2 = visualItems.replacement(aliceStack).orElseThrow();
            assertTrue(customSizeOf(aliceAfter2).isEmpty());
            assertEquals(COOP_COLOR, aliceAfter2.builder().getBorderColor());
            assertEquals(SETTLED_COLOR, aliceAfter2.builder().getBackgroundColor());
            assertTrue(outbox.pending(profileSession.requireActiveProfile()).isEmpty());

            // 5. Blocked click on Bob's unfilled BUY order must never focus it in HandledOrderAPI.
            ContainerActionEvent.Pre bobClick = dispatchClick(container, screen, context, BOB_BUY_SLOT);
            assertTrue(bobClick.isCancelled());
            assertTrue(HandledOrderAPI.get().isEmpty());

            // 6. SelfInCoop filled SELL offer passes straight through to OrderClaimCapture.
            ContainerActionEvent.Pre selfClick = dispatchClick(container, screen, context, UNKNOWN_PEER_SLOT);
            assertFalse(selfClick.isCancelled());
            List<OrderRequest<?>> afterSelfClaim = outbox.pending(profileSession.requireActiveProfile());
            assertEquals(1, afterSelfClaim.size());
            OrderAssertions.assertPendingClaim(
                    afterSelfClaim.getFirst(), selfOrder, OptionalInt.of(100), OrderRequest.ClaimDestination.INVENTORY, null);

            // 7. Third click on Alice overrides the gate and submits the claim.
            ContainerActionEvent.Pre aliceClick3 = dispatchClick(container, screen, context, ALICE_SLOT);
            assertFalse(aliceClick3.isCancelled());
            List<OrderRequest<?>> afterAliceClaim = outbox.pending(profileSession.requireActiveProfile());
            assertEquals(2, afterAliceClaim.size());
            OrderAssertions.assertPendingClaim(
                    afterAliceClaim.get(1), aliceOrder, OptionalInt.of(100), OrderRequest.ClaimDestination.INVENTORY, null);
        }

        private ContainerActionEvent.Pre dispatchClick(
                StubContainer container,
                ContainerScreen screen,
                ScreenContext context,
                int slotIndex
        ) {
            Slot slot = container.slot(screen, slotIndex);
            ContainerActionEvent.Pre pre = container.preClick(screen, context, slot);
            eventBus.post(pre);
            if (!pre.isCancelled()) {
                eventBus.post(container.action(slot).context(context).click(pre.getAction()).doubleClickBurst(pre.isDoubleClickBurst()).post());
            }
            return pre;
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private Result modifyLoreFor(
            OrderCoopRestrictions helper,
            ItemStack stack,
            List<Component> lore,
            @Nullable Slot slot,
            ScreenContext context
    ) {
        return helper.modifyLore(stack, lore, null, slot, context);
    }

    private Result appendDebugFor(
            OrderCoopRestrictions helper,
            ItemStack stack,
            List<Component> tooltip,
            @Nullable Slot slot,
            ScreenContext context
    ) {
        return helper.appendDebugTooltip(stack, tooltip, slot, context);
    }

    private boolean appliesToDebugFor(
            OrderCoopRestrictions helper,
            ItemStack stack,
            @Nullable Slot slot,
            ScreenContext context
    ) {
        return helper.appliesToDebug(stack, slot, context);
    }

    private static Optional<?> customSizeOf(VisualItemFixture.RecordedReplacement replacement) {
        return replacement.componentPatch().entrySet().stream()
                .filter(entry -> entry.getKey() == CustomDataComponents.CUSTOM_SIZE)
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(Optional.empty());
    }
}
