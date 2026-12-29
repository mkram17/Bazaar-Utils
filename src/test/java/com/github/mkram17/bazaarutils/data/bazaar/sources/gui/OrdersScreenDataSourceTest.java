package com.github.mkram17.bazaarutils.data.bazaar.sources.gui;

import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataRegistry;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.bazaar.sources.OrderDataSourceTestBase;
import com.github.mkram17.bazaarutils.data.bazaar.sources.chat.OrderClaimedDataSource;
import com.github.mkram17.bazaarutils.data.bazaar.sources.chat.OrderFilledDataSource;
import com.github.mkram17.bazaarutils.data.stored.ProfileFlagsStorage;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderChatEvent;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.testsupport.assertions.AuditAssertions;
import com.github.mkram17.bazaarutils.testsupport.assertions.BookAssertions;
import com.github.mkram17.bazaarutils.testsupport.assertions.OrderAssertions;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.RequestFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.components.OrdersScreenParserFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.components.order.ParsedPageOrderFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser;
import com.github.mkram17.bazaarutils.utils.bazaar.components.order.ParsedPageOrder;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderProgress;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderSlotPosition;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.UnitCount;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;

import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("OrdersScreenDataSource — Orders screen reconciliation")
class OrdersScreenDataSourceTest extends OrderDataSourceTestBase {
    private static final int[] ORDER_SLOTS = {
            10, 11, 12, 13, 14, 15, 16,
            19, 20, 21, 22, 23, 24, 25,
            28, 29, 30, 31, 32, 33, 34,
            37, 38, 39, 40, 41, 42, 43
    };

    @BeforeEach
    void registerSource() {
        conversions.seedDefaults();
        eventBus.register(new OrdersScreenDataSource(clock::millis));
    }

    @Nested
    @DisplayName("Parsed screen reconciliation")
    class ParsedScreenReconciliation {
        @RegisterExtension
        final OrdersScreenParserFixture parser = OrdersScreenParserFixture.extension();

        @Nested
        @DisplayName("Cross-session synthesis and healing")
        class CrossSessionSynthesis {
            @Test
            @DisplayName("Synthesizes untracked screen order, floors book, and records synthesis audit")
            void untrackedOrderSynthesizedAndBookFloored() {
                long now = clock.millis();
                registerProduct("MITHRIL", "Mithril");

                long expectedExpiry = now + 3_600_000L;
                ParsedPageOrder entry = ParsedPageOrderFixtures.buy("MITHRIL")
                        .slot(19)
                        .name("Mithril")
                        .price(10.0)
                        .volume(100)
                        .filled(UnitCount.exact(40))
                        .claimable(UnitCount.exact(10))
                        .status(new OrderStatus.Partial(now, now))
                        .expiry(Optional.of(new ParsedPageOrder.ExpiryObservation(
                                expectedExpiry, ParsedPageOrder.ExpiryPrecision.HOURS)))
                        .build();

                parser.stubEntries(entry);
                eventBus.post(ordersEvent("Bazaar Orders", List.of(entry.item())));

                assertEquals(1, orders().size());
                Order synthesized = orders().getFirst();
                assertEquals("MITHRIL", synthesized.productId());
                assertEquals(40, synthesized.filledAmount());
                assertEquals(30, synthesized.claimedAmount());
                assertEquals(new OrderSlotPosition.OnScreen(19), synthesized.slotPosition());
                assertEquals(expectedExpiry - Order.ORDER_EXPIRY_MS, synthesized.placedAt());

                PriceLevel<?> bidLevel = BazaarDataRegistry.get("MITHRIL").tradableLevels(PriceType.INSTASELL).get(10.0);
                assertNotNull(bidLevel);
                assertEquals(60L, bidLevel.totalVolume());
                assertEquals(1, bidLevel.orderCount());

                assertTrue(screen.renderedOrders().isOpen());
                assertEquals(synthesized, screen.renderedOrders().get(19));
                assertEquals(1, screen.renderedOrders().orders().size());

                assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Placed.class).size());
                assertEquals(1, eventBus.emittedEvents(BazaarDataUpdateEvent.class).size());

                String expectedPath = "screen-synthesis(" + screen.currentScreenId() + ")";
                AuditAssertions.assertSingleEntry(
                        audit.entries(), "OrdersScreenDataSource", expectedPath, "Synthesized 100x", synthesized.id());
                AuditAssertions.assertDumpContains(
                        audit.plainBody(), "OrdersScreenDataSource -> Synthesized 100x", "path: " + expectedPath);
            }

            @Test
            @DisplayName("Heals unknown-price self and co-op peer orders without crossing attribution")
            void unknownPriceAndCoopPeerHealedFromScreen() {
                long now = clock.millis();
                profile.setCoop(true);

                registerProduct("MITHRIL", "Mithril");
                registerProduct("ENCHANTED_SUGAR", "Enchanted Sugar");
                registerProduct("ENCHANTED_DIAMOND", "Enchanted Diamond");

                Order unknownSelfFilled = OrderFixtures.buy("MITHRIL")
                        .unknownPrice().unknownSlot().amount(100)
                        .placedAt(now - 5_000L).filledAt(now - 5_000L)
                        .attribution(OrderAttribution.SelfInCoop.INSTANCE)
                        .build();
                Order unknownPeerFilled = OrderFixtures.buy("ENCHANTED_SUGAR")
                        .unknownPrice().unknownSlot().amount(200)
                        .placedAt(now - 5_000L).filledAt(now - 5_000L)
                        .attribution(OrderAttribution.CoopPeer.UNKNOWN)
                        .build();
                Order unknownSelfOpen = OrderFixtures.buy("ENCHANTED_DIAMOND")
                        .unknownPrice()
                        .amount(100)
                        .slot(OrderSlotPosition.Unknown.INSTANCE)
                        .placedAt(now - 5_000L)
                        .attribution(OrderAttribution.SelfInCoop.INSTANCE)
                        .build();

                BookFixtures.product("ENCHANTED_DIAMOND").apiAt(now - 10_000L).bid(15.0, 200L, 2).seed();
                seedOrders(unknownSelfFilled, unknownPeerFilled, unknownSelfOpen);

                ParsedPageOrder selfEntry = ParsedPageOrderFixtures.buy("MITHRIL")
                        .slot(19).name("Mithril").price(10.0).volume(100)
                        .filled(UnitCount.exact(100)).claimable(UnitCount.exact(100))
                        .attribution(OrderAttribution.SelfInCoop.INSTANCE)
                        .status(new OrderStatus.Filled(now))
                        .build();
                ParsedPageOrder peerEntry = ParsedPageOrderFixtures.buy("ENCHANTED_SUGAR")
                        .slot(20).name("Enchanted Sugar").price(12.0).volume(200)
                        .filled(UnitCount.exact(200)).claimable(UnitCount.exact(200))
                        .attribution(OrderAttribution.CoopPeer.of("Mate"))
                        .status(new OrderStatus.Filled(now))
                        .build();
                ParsedPageOrder openEntry = ParsedPageOrderFixtures.buy("ENCHANTED_DIAMOND")
                        .slot(21).name("Enchanted Diamond").price(15.0).volume(100)
                        .filled(UnitCount.exact(40)).claimable(UnitCount.exact(40))
                        .attribution(OrderAttribution.SelfInCoop.INSTANCE)
                        .status(new OrderStatus.Partial(now, now))
                        .build();

                parser.stubEntries(selfEntry, peerEntry, openEntry);
                eventBus.post(ordersEvent(
                        "Co-op Bazaar Orders", List.of(selfEntry.item(), peerEntry.item(), openEntry.item())));

                Order healedSelf = Order.findById(orders(), unknownSelfFilled.id()).orElseThrow();
                assertEquals(PriceInfo.exact(10.0), healedSelf.price());
                assertEquals(OrderAttribution.SelfInCoop.INSTANCE, healedSelf.attribution());
                assertEquals(new OrderSlotPosition.OnScreen(19), healedSelf.slotPosition());

                Order healedPeer = Order.findById(orders(), unknownPeerFilled.id()).orElseThrow();
                assertEquals(PriceInfo.exact(12.0), healedPeer.price());
                assertEquals(OrderAttribution.CoopPeer.of("Mate"), healedPeer.attribution());
                assertEquals(new OrderSlotPosition.OnScreen(20), healedPeer.slotPosition());

                Order healedOpen = Order.findById(orders(), unknownSelfOpen.id()).orElseThrow();
                assertEquals(PriceInfo.exact(15.0), healedOpen.price());
                assertEquals(40, healedOpen.filledAmount());
                assertEquals(new OrderSlotPosition.OnScreen(21), healedOpen.slotPosition());

                PriceLevel<?> openLevel = BazaarDataRegistry.get("ENCHANTED_DIAMOND")
                        .tradableLevels(PriceType.INSTASELL).get(15.0);
                assertNotNull(openLevel);
                assertEquals(200L, openLevel.totalVolume());
                assertEquals(2, openLevel.orderCount());
            }
        }

        @Nested
        @DisplayName("Co-op isolation and slot ordering")
        class CoopIsolation {
            @Test
            @DisplayName("Normalizes monotonic placedAt across slots and blocks CoopPeer from claiming local place")
            void monotonicPlacedAtAndCoopIsolation() {
                long now = clock.millis();
                profile.setCoop(false);

                registerProduct("MITHRIL", "Mithril");
                registerProduct("ENCHANTED_SUGAR", "Coop Place Guard");

                Order buySlot19 = OrderFixtures.withSlot(
                        OrderFixtures.buyOrder("MITHRIL", 10.0, 100, now - 1_000L),
                        new OrderSlotPosition.OnScreen(19));
                Order buySlot20 = OrderFixtures.withSlot(
                        OrderFixtures.buyOrder("MITHRIL", 10.0, 100, now - 5_000L),
                        new OrderSlotPosition.OnScreen(20));

                Order sellSlot10 = OrderFixtures.withSlot(
                        OrderFixtures.sellOrder("MITHRIL", 12.0, 100, now - 1_000L),
                        new OrderSlotPosition.OnScreen(10));
                Order sellSlot11 = OrderFixtures.withSlot(
                        OrderFixtures.sellOrder("MITHRIL", 15.0, 100, now - 5_000L),
                        new OrderSlotPosition.OnScreen(11));

                seedOrders(buySlot19, buySlot20, sellSlot10, sellSlot11);
                submitRequest(RequestFixtures.place("ENCHANTED_SUGAR").name("Coop Place Guard").buy().price(10.0).volume(100).at(now).build());

                List<ParsedPageOrder> parsed = List.of(
                        ParsedPageOrderFixtures.sell("MITHRIL").slot(10).name("Mithril").price(12.0).volume(100).attribution(OrderAttribution.SelfInCoop.INSTANCE).status(OrderStatus.Set.INSTANCE).build(),
                        ParsedPageOrderFixtures.sell("MITHRIL").slot(11).name("Mithril").price(15.0).volume(100).attribution(OrderAttribution.SelfInCoop.INSTANCE).status(OrderStatus.Set.INSTANCE).build(),
                        ParsedPageOrderFixtures.buy("MITHRIL").slot(19).name("Mithril").price(10.0).volume(100).attribution(OrderAttribution.SelfInCoop.INSTANCE).status(OrderStatus.Set.INSTANCE).build(),
                        ParsedPageOrderFixtures.buy("MITHRIL").slot(20).name("Mithril").price(10.0).volume(100).attribution(OrderAttribution.SelfInCoop.INSTANCE).status(OrderStatus.Set.INSTANCE).build(),
                        ParsedPageOrderFixtures.buy("ENCHANTED_SUGAR").slot(21).name("Coop Place Guard").price(10.0).volume(100).attribution(OrderAttribution.CoopPeer.of("Mate")).status(OrderStatus.Set.INSTANCE).build()
                );

                parser.stubEntries(parsed);
                eventBus.post(ordersEvent(
                        "Co-op Bazaar Orders", parsed.stream().map(ParsedPageOrder::item).toList()));

                assertTrue(ProfileFlagsStorage.isKnownCoop(activeProfile()));

                Order b19 = Order.findById(orders(), buySlot19.id()).orElseThrow();
                Order b20 = Order.findById(orders(), buySlot20.id()).orElseThrow();
                assertTrue(b19.placedAt() < b20.placedAt(), "Expected BUY slot 19 placedAt < slot 20 placedAt");
                assertEquals(now - 5_000L, b20.placedAt());

                Order s10 = Order.findById(orders(), sellSlot10.id()).orElseThrow();
                Order s11 = Order.findById(orders(), sellSlot11.id()).orElseThrow();
                assertTrue(s10.placedAt() < s11.placedAt(), "Expected SELL slot 10 placedAt < slot 11 placedAt");
                assertEquals(now - 5_000L, s11.placedAt());

                assertEquals(1, OrderRequestAPI.pending(activeProfile()).size());
                Order peerOrder = orders().stream()
                        .filter(order -> order.productId().equals("ENCHANTED_SUGAR"))
                        .findFirst()
                        .orElseThrow();
                assertEquals(OrderAttribution.CoopPeer.of("Mate"), peerOrder.attribution());
            }
        }

        @Nested
        @DisplayName("Phase 0 pending requests")
        class Phase0PendingRequests {
            @Test
            @DisplayName("Settles pending cancel and terminal claim in Phase 0 bypassing grace")
            void pendingCancelAndTerminalClaimSettleInPhase0() {
                long now = clock.millis();

                registerProduct("MITHRIL", "Mithril");
                registerProduct("ENCHANTED_SUGAR", "Enchanted Sugar");

                Order cancelTarget = OrderFixtures.buyOrder("MITHRIL", 10.0, 100, now);
                Order claimTarget = OrderFixtures.buy("ENCHANTED_SUGAR").price(20.0).amount(50).placedAt(now - 5_000L).filledAt(now).build();
                BookFixtures.product("MITHRIL").apiAt(now - 5_000L).bid(10.0, 100L, 1).seed();
                seedOrders(cancelTarget, claimTarget);

                submitRequest(RequestFixtures.cancelReq(cancelTarget, now));
                submitRequest(RequestFixtures.claim(claimTarget).projected(50).at(now).build());

                parser.stubEmpty();
                eventBus.post(ordersEvent("Bazaar Orders", List.of()));

                assertTrue(orders().isEmpty());
                assertTrue(OrderRequestAPI.pending(activeProfile()).isEmpty());
                assertTrue(BazaarDataRegistry.get("MITHRIL").tradableLevels(PriceType.INSTASELL).isEmpty());
                assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Cancelled.class).size());
                assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Claimed.class).size());

                String expectedPath = "screen-request(" + screen.currentScreenId() + ")";
                assertEquals(2, audit.entries().size());
                AuditAssertions.assertContainsEntry(
                        audit.entries(), "OrdersScreenDataSource", expectedPath, "Cancelled", cancelTarget.id());
                AuditAssertions.assertContainsEntry(
                        audit.entries(), "OrdersScreenDataSource", expectedPath, "Claimed", claimTarget.id());
            }

            @Test
            @DisplayName("Skips all expected-rejection request variants with zero projection or book mutation")
            void expectedRejectionsSkippedWithoutProjectionOrMutation() {
                long now = clock.millis();

                registerProduct("MITHRIL", "Mithril");

                Order filledBuy = OrderFixtures.withSlot(
                        OrderFixtures.buy("MITHRIL").price(10.0).amount(50).placedAt(now - 5_000L).filledAt(now).build(),
                        new OrderSlotPosition.OnScreen(19));
                Order setBuy = OrderFixtures.withSlot(
                        OrderFixtures.buyOrder("MITHRIL", 12.0, 100, now),
                        new OrderSlotPosition.OnScreen(20));
                BookFixtures.product("MITHRIL").apiAt(now - 5_000L).bid(12.0, 100L, 1).seed();
                seedOrders(filledBuy, setBuy);

                var rejectedPlace = new TransactionConfirmationParser.ParsedConfirmation.Rejected(
                        new TransactionConfirmationParser.RawOrderDraft(
                                "Mithril", "MITHRIL", TransactionType.Side.BUY, 15.0, 64),
                        TransactionConfirmationParser.PlacementRejection.MAX_ORDERS_REACHED);
                assertTrue(outbox.submit(activeProfile(), RequestFixtures.placeReq(rejectedPlace, now)));
                assertTrue(outbox.submit(activeProfile(), RequestFixtures.claim(filledBuy).projected(50).destination(OrderRequest.ClaimDestination.INVENTORY).hint(OrderRequest.ClaimHint.NO_INVENTORY_SPACE).at(now).build()));
                assertTrue(outbox.submit(activeProfile(), RequestFixtures.cancel(setBuy).hint(OrderRequest.CancelHint.UNCLAIMED_GOODS).at(now).build()));
                assertTrue(outbox.submit(activeProfile(), RequestFixtures.flip(filledBuy).price(new TransactionConfirmationParser.ParsedFlipPrice.Malformed("bad")).at(now).build()));

                parser.stubEmpty();
                eventBus.post(ordersEvent("Bazaar Orders", List.of()));

                assertEquals(2, orders().size());
                assertEquals(new OrderSlotPosition.OnScreen(19),
                        Order.findById(orders(), filledBuy.id()).orElseThrow().slotPosition());
                assertEquals(new OrderSlotPosition.OnScreen(20),
                        Order.findById(orders(), setBuy.id()).orElseThrow().slotPosition());
                assertEquals(4, OrderRequestAPI.pending(activeProfile()).size());
                assertEquals(100L, BazaarDataRegistry.get("MITHRIL").tradableLevels(PriceType.INSTASELL).get(12.0).totalVolume());
                assertTrue(eventBus.emittedEvents(UserOrderEvent.class).isEmpty());
                assertTrue(eventBus.emittedEvents(BazaarDataUpdateEvent.class).isEmpty());
                AuditAssertions.assertNoEntries(audit.entries());
            }

            @Test
            @DisplayName("Freezes claimed amount when pending partial claim sees abbreviated lore")
            void pendingPartialClaimWithAbbreviatedLoreFreezesClaimed() {
                long now = clock.millis();

                registerProduct("MITHRIL", "Abbreviated Mithril");

                Order stored = OrderFixtures.buy("MITHRIL")
                        .price(10.0)
                        .amount(15_000)
                        .fill(UnitCount.fromItemWire(12_000, "12k"))
                        .claimed(2_000)
                        .slot(19)
                        .status(new OrderStatus.Partial(now - 20_000L, now - 10_000L))
                        .placedAt(now - 20_000L)
                        .lastUpdatedAt(now - 10_000L)
                        .build();
                BookFixtures.product("MITHRIL").apiAt(now - 20_000L).bid(10.0, 3_000L, 1).seed();
                seedOrders(stored);
                submitRequest(RequestFixtures.claim(stored).projected(10_000).at(now).build());

                ParsedPageOrder entry = ParsedPageOrderFixtures.buy("MITHRIL")
                        .slot(19).name("Abbreviated Mithril").price(10.0).volume(15_000)
                        .filled(UnitCount.fromItemWire(12_000, "12k"))
                        .claimable(UnitCount.fromItemWire(12_000, "12k"))
                        .status(new OrderStatus.Partial(now, now))
                        .build();

                parser.stubEntries(entry);
                eventBus.post(ordersEvent("Bazaar Orders", List.of(entry.item())));

                Order after = Order.findById(orders(), stored.id()).orElseThrow();
                assertEquals(2_000, after.claimedAmount());
                assertEquals(1, OrderRequestAPI.pending(activeProfile()).size());
                assertTrue(eventBus.emittedEvents(UserOrderEvent.Claimed.class).isEmpty());
            }

            @Test
            @DisplayName("Settles on-screen pending flip as OrderDelta.Swap and records flip audit")
            void pendingFlipOnScreenSettlesSwap() {
                long now = clock.millis();

                registerProduct("MITHRIL", "Mithril");

                Order liveBuy = OrderFixtures.buy("MITHRIL").price(10.0).amount(100).placedAt(now - 5_000L).filledAt(now - 2_000L).build();
                seedOrders(liveBuy);
                submitRequest(RequestFixtures.flip(liveBuy).price(15.0).at(now).build());

                ParsedPageOrder newSellEntry = ParsedPageOrderFixtures.sell("MITHRIL").slot(10).name("Mithril").price(15.0).volume(100).build();
                parser.stubEntries(newSellEntry);
                eventBus.post(ordersEvent("Bazaar Orders", List.of(newSellEntry.item())));

                assertEquals(1, orders().size());
                Order newSell = orders().getFirst();
                assertTrue(newSell.isSellOffer());
                assertEquals(15.0, newSell.pricePerItem());
                assertEquals(new OrderSlotPosition.OnScreen(10), newSell.slotPosition());
                assertTrue(OrderRequestAPI.pending(activeProfile()).isEmpty());
                assertEquals(100L, BazaarDataRegistry.get("MITHRIL").tradableLevels(PriceType.INSTABUY).get(15.0).totalVolume());
                assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Flipped.class).size());

                var auditEntry = AuditAssertions.assertSingleEntry(
                        audit.entries(), "OrdersScreenDataSource", "screen-request(" + screen.currentScreenId() + ")", "Flip swap", null);
                assertNotNull(auditEntry.secondaryOrder());
                assertEquals(newSell.id(), auditEntry.secondaryOrder().id());
                AuditAssertions.assertDumpContains(audit.plainBody(), "newSell:");
            }

            @Test
            @DisplayName("Simulates crossing and composes off-screen sell when flip exceeds capacity")
            void pendingFlipOffScreenBeyondCapacitySimulatesCrossed() {
                long now = clock.millis();

                registerProduct("AAA_FILLER", "AAA Filler");
                registerProduct("ZZZ_FLIP_OFF", "ZZZ Flip Off");

                List<Order> seeded = new ArrayList<>();
                List<ParsedPageOrder> parsed = new ArrayList<>();
                List<ItemInfo> items = new ArrayList<>();
                for (int index = 0; index < 21; index++) {
                    int slot = ORDER_SLOTS[index];
                    Order sell = OrderFixtures.withSlot(
                            OrderFixtures.sellOrder("AAA_FILLER", 50.0, 10, now - 30_000L + index),
                            new OrderSlotPosition.OnScreen(slot));
                    seeded.add(sell);
                    ParsedPageOrder entry = ParsedPageOrderFixtures.sell("AAA_FILLER").slot(slot).name("AAA Filler").price(50.0).volume(10).build();
                    parsed.add(entry);
                    items.add(entry.item());
                }

                Order liveBuy = OrderFixtures.withSlot(
                        OrderFixtures.buy("ZZZ_FLIP_OFF").price(10.0).amount(100).placedAt(now - 5_000L).filledAt(now - 2_000L).build(),
                        new OrderSlotPosition.OnScreen(37));
                seeded.add(liveBuy);

                BookFixtures.product("ZZZ_FLIP_OFF").apiAt(now - 5_000L).bid(16.0, 20L, 1).seed();
                seedOrders(seeded.toArray(Order[]::new));
                submitRequest(RequestFixtures.flip(liveBuy).price(15.0).at(now).build());

                parser.stubEntries(parsed);
                eventBus.post(ordersEvent("Bazaar Orders", items));

                Order offScreenSell = orders().stream()
                        .filter(order -> order.productId().equals("ZZZ_FLIP_OFF") && order.isSellOffer())
                        .findFirst()
                        .orElseThrow();
                assertInstanceOf(OrderSlotPosition.OffScreen.class, offScreenSell.slotPosition());
                assertEquals(20, offScreenSell.filledAmount());
                assertEquals(80, offScreenSell.unfilledAmount());
                assertTrue(Order.findById(orders(), liveBuy.id()).isEmpty());
                assertTrue(OrderRequestAPI.pending(activeProfile()).isEmpty());

                assertEquals(80L, BazaarDataRegistry.get("ZZZ_FLIP_OFF").tradableLevels(PriceType.INSTABUY).get(15.0).totalVolume());
                assertTrue(BazaarDataRegistry.get("ZZZ_FLIP_OFF").tradableLevels(PriceType.INSTASELL).isEmpty());
                assertEquals(1, eventBus.emittedEvents(UserOrderEvent.Flipped.class).size());
                assertEquals(1, eventBus.emittedEvents(UserOrderEvent.PartiallyFilled.class).size());

                String expectedPath = "screen-request(" + screen.currentScreenId() + ")";
                assertTrue(audit.entries().stream().anyMatch(entry ->
                        entry.summary().equals("Off-screen flip swap")
                                && entry.path().equals(expectedPath)
                                && entry.secondaryOrder() != null
                                && entry.secondaryOrder().id().equals(offScreenSell.id())));
                AuditAssertions.assertDumpContains(audit.plainBody(), "newSell:");
            }

            @Test
            @DisplayName("Claims fresh surplus entry for pending place without disturbing partial sibling")
            void pendingPlaceClaimsFreshSurplusEntry() {
                long now = clock.millis();

                registerProduct("MITHRIL", "Mithril");

                Order partialSibling = OrderFixtures.withExpiresAt(
                        OrderFixtures.buy("MITHRIL").price(10.0).amount(100).partiallyFilled(40, now - 10_000L).placedAt(now - 20_000L).build(),
                        now + Order.ORDER_EXPIRY_MS - 20_000L);
                BookFixtures.product("MITHRIL").apiAt(now - 10_000L).bid(10.0, 60L, 1).seed();
                seedOrders(partialSibling);
                submitRequest(RequestFixtures.place("MITHRIL").name("Mithril").buy().price(10.0).volume(100).at(now).build());

                ParsedPageOrder siblingEntry = ParsedPageOrderFixtures.buy("MITHRIL")
                        .slot(19).name("Mithril").price(10.0).volume(100)
                        .filled(UnitCount.exact(40)).claimable(UnitCount.exact(40))
                        .status(new OrderStatus.Partial(now, now))
                        .expiry(Optional.of(new ParsedPageOrder.ExpiryObservation(
                                now + Order.ORDER_EXPIRY_MS - 20_000L, ParsedPageOrder.ExpiryPrecision.HOURS)))
                        .build();
                ParsedPageOrder freshEntry = ParsedPageOrderFixtures.buy("MITHRIL").slot(20).name("Mithril").price(10.0).volume(100).build();

                parser.stubEntries(siblingEntry, freshEntry);
                eventBus.post(ordersEvent("Bazaar Orders", List.of(siblingEntry.item(), freshEntry.item())));

                assertEquals(2, orders().size());
                Order keptSibling = Order.findById(orders(), partialSibling.id()).orElseThrow();
                assertEquals(40, keptSibling.filledAmount());
                assertEquals(new OrderSlotPosition.OnScreen(19), keptSibling.slotPosition());

                Order placed = orders().stream()
                        .filter(order -> !order.id().equals(partialSibling.id()))
                        .findFirst()
                        .orElseThrow();
                assertEquals(0, placed.filledAmount());
                assertEquals(now, placed.placedAt());
                assertEquals(new OrderSlotPosition.OnScreen(20), placed.slotPosition());
                assertTrue(OrderRequestAPI.pending(activeProfile()).isEmpty());
                assertEquals(160L, BazaarDataRegistry.get("MITHRIL").tradableLevels(PriceType.INSTASELL).get(10.0).totalVolume());
                assertEquals(2, BazaarDataRegistry.get("MITHRIL").tradableLevels(PriceType.INSTASELL).get(10.0).orderCount());

                AuditAssertions.assertSingleEntry(
                        audit.entries(), "OrdersScreenDataSource", "screen-request(" + screen.currentScreenId() + ")", "Placed 100x", placed.id());
            }
        }

        @Nested
        @DisplayName("Eviction grace window and render scope")
        class EvictionGraceAndScope {
            @Test
            @DisplayName("Preserves unoccupied absent orders and demotes slot-occupied ones inside grace")
            void insideGracePreservesOrDemotes() {
                long now = clock.millis();

                registerProduct("MITHRIL", "Mithril");
                registerProduct("ENCHANTED_SUGAR", "Enchanted Sugar");
                registerProduct("ENCHANTED_DIAMOND", "Enchanted Diamond");

                Order absentUnoccupied = OrderFixtures.buy("MITHRIL")
                        .price(10.0)
                        .amount(100)
                        .slot(19)
                        .placedAt(now - 5_000L)
                        .lastUpdatedAt(now)
                        .build();

                Order absentOccupied = OrderFixtures.buy("ENCHANTED_SUGAR")
                        .price(12.0)
                        .amount(100)
                        .slot(20)
                        .placedAt(now - 4_000L)
                        .lastUpdatedAt(now)
                        .build();

                seedOrders(absentUnoccupied, absentOccupied);

                ParsedPageOrder occupantEntry = ParsedPageOrderFixtures.buy("ENCHANTED_DIAMOND").slot(20).name("Enchanted Diamond").price(14.0).volume(50).build();
                parser.stubEntries(occupantEntry);
                eventBus.post(ordersEvent("Bazaar Orders", List.of(occupantEntry.item())));

                Order kept = Order.findById(orders(), absentUnoccupied.id()).orElseThrow();
                assertEquals(new OrderSlotPosition.OnScreen(19), kept.slotPosition());
                assertEquals(OrderStatus.Set.INSTANCE, kept.status());

                Order demoted = Order.findById(orders(), absentOccupied.id()).orElseThrow();
                assertInstanceOf(OrderSlotPosition.OffScreen.class, demoted.slotPosition());
                assertEquals(OrderStatus.Set.INSTANCE, demoted.status());

                assertTrue(eventBus.emittedEvents(UserOrderEvent.Cancelled.class).isEmpty());
                assertTrue(audit.entries().stream().noneMatch(entry ->
                        entry.order() != null
                                && (entry.order().id().equals(absentUnoccupied.id())
                                        || entry.order().id().equals(absentOccupied.id()))));
            }

            @Test
            @DisplayName("Never evicts BUY orders beyond RenderScope.UpTo horizon")
            void outOfScopeBuyNeverEvicted() {
                long now = clock.millis();

                registerProduct("BUY_HORIZON", "Buy Horizon");
                registerProduct("ZZZ_BUY_BEYOND", "ZZZ Buy Beyond");

                List<Order> seeded = new ArrayList<>();
                List<ParsedPageOrder> parsed = new ArrayList<>();
                List<ItemInfo> items = new ArrayList<>();
                for (int index = 0; index < 21; index++) {
                    int slot = ORDER_SLOTS[index];
                    Order buy = OrderFixtures.buy("BUY_HORIZON")
                            .price(20.0)
                            .amount(10)
                            .slot(slot)
                            .placedAt(now - 20_000L + index)
                            .lastUpdatedAt(now - 10_000L)
                            .build();
                    seeded.add(buy);
                    ParsedPageOrder entry = ParsedPageOrderFixtures.buy("BUY_HORIZON").slot(slot).name("Buy Horizon").price(20.0).volume(10).build();
                    parsed.add(entry);
                    items.add(entry.item());
                }

                Order beyondBuy = OrderFixtures.buy("ZZZ_BUY_BEYOND")
                        .price(10.0)
                        .amount(50)
                        .slot(new OrderSlotPosition.OffScreen(21))
                        .placedAt(now - 20_000L)
                        .lastUpdatedAt(now - 10_000L)
                        .build();
                seeded.add(beyondBuy);

                seedOrders(seeded.toArray(Order[]::new));
                parser.stubEntries(parsed);
                eventBus.post(ordersEvent("Bazaar Orders", items));

                assertTrue(Order.findById(orders(), beyondBuy.id()).isPresent());
                assertTrue(eventBus.emittedEvents(UserOrderEvent.Cancelled.class).isEmpty());
            }

            @Test
            @DisplayName("Never evicts off-screen SELL order when RenderScope.UpTo ties ignoring price")
            void outOfScopeSellNeverEvicted() {
                long now = clock.millis();

                registerProduct("SELL_HORIZON", "Sell Horizon");

                List<Order> seeded = new ArrayList<>();
                List<ParsedPageOrder> parsed = new ArrayList<>();
                List<ItemInfo> items = new ArrayList<>();
                for (int index = 0; index < 21; index++) {
                    int slot = ORDER_SLOTS[index];
                    Order sell = OrderFixtures.sell("SELL_HORIZON")
                            .price(20.0)
                            .amount(10)
                            .slot(slot)
                            .placedAt(now - 20_000L + index)
                            .lastUpdatedAt(now - 10_000L)
                            .build();
                    seeded.add(sell);
                    ParsedPageOrder entry = ParsedPageOrderFixtures.sell("SELL_HORIZON").slot(slot).name("Sell Horizon").price(20.0).volume(10).build();
                    parsed.add(entry);
                    items.add(entry.item());
                }

                Order lowerPriceSameProductSell = OrderFixtures.sell("SELL_HORIZON")
                        .price(10.0)
                        .amount(50)
                        .slot(new OrderSlotPosition.OffScreen(21))
                        .placedAt(now - 15_000L)
                        .lastUpdatedAt(now - 10_000L)
                        .build();
                seeded.add(lowerPriceSameProductSell);

                seedOrders(seeded.toArray(Order[]::new));
                parser.stubEntries(parsed);
                eventBus.post(ordersEvent("Bazaar Orders", items));

                assertTrue(Order.findById(orders(), lowerPriceSameProductSell.id()).isPresent());
                assertTrue(eventBus.emittedEvents(UserOrderEvent.Cancelled.class).isEmpty());
            }

            @Test
            @DisplayName("Degrades RenderScope to None when unparsed slot items occupy screen")
            void extraOccupiedSlotsPreventEviction() {
                long now = clock.millis();

                registerProduct("MITHRIL", "Mithril");

                Order oldOrder = OrderFixtures.buy("MITHRIL")
                        .price(10.0)
                        .amount(100)
                        .placedAt(now - 20_000L)
                        .lastUpdatedAt(now - 10_000L)
                        .build();
                seedOrders(oldOrder);

                ItemInfo unparsedSlotItem = ItemInfoFixtures.itemInfo(19, "Mystery Item");
                parser.stubEmpty();
                eventBus.post(ordersEvent("Bazaar Orders", List.of(unparsedSlotItem)));

                assertTrue(Order.findById(orders(), oldOrder.id()).isPresent());
                assertTrue(eventBus.emittedEvents(UserOrderEvent.Cancelled.class).isEmpty());
            }

            @Test
            @DisplayName("Auto-claims filled orders and cancels unfilled orders on in-scope absence past grace")
            void inScopeAbsencePastGraceSettles() {
                long now = clock.millis();

                registerProduct("MITHRIL", "Mithril");
                registerProduct("ENCHANTED_SUGAR", "Enchanted Sugar");
                registerProduct("ENCHANTED_DIAMOND", "Enchanted Diamond");

                Order filled = OrderFixtures.withLastUpdatedAt(
                        OrderFixtures.buy("MITHRIL").price(10.0).amount(100).claimed(20).placedAt(now - 20_000L).filledAt(now - 10_000L).build(),
                        now - 10_000L);
                Order setBuy = OrderFixtures.withLastUpdatedAt(
                        OrderFixtures.buyOrder("ENCHANTED_SUGAR", 12.0, 50, now - 20_000L),
                        now - 10_000L);
                Order partialSell = OrderFixtures.withLastUpdatedAt(
                        OrderFixtures.sell("ENCHANTED_DIAMOND").price(15.0).amount(80).partiallyFilled(30, now - 10_000L).claimed(10).placedAt(now - 20_000L).build(),
                        now - 10_000L);

                BookFixtures.product("ENCHANTED_SUGAR").apiAt(now - 20_000L).bid(12.0, 50L, 1).seed();
                BookFixtures.product("ENCHANTED_DIAMOND").apiAt(now - 20_000L).ask(15.0, 50L, 1).seed();
                seedOrders(filled, setBuy, partialSell);

                parser.stubEmpty();
                eventBus.post(ordersEvent("Bazaar Orders", List.of()));

                assertTrue(orders().isEmpty());
                assertTrue(BazaarDataRegistry.get("ENCHANTED_SUGAR").tradableLevels(PriceType.INSTASELL).isEmpty());
                assertTrue(BazaarDataRegistry.get("ENCHANTED_DIAMOND").tradableLevels(PriceType.INSTABUY).isEmpty());

                var claimed = eventBus.emittedEvents(UserOrderEvent.Claimed.class);
                assertEquals(2, claimed.size());
                assertTrue(claimed.stream().anyMatch(event ->
                        event.getOrder().id().equals(filled.id()) && event.getClaimedDelta() == 80));
                assertTrue(claimed.stream().anyMatch(event ->
                        event.getOrder().id().equals(partialSell.id()) && event.getClaimedDelta() == 20));

                var cancelled = eventBus.emittedEvents(UserOrderEvent.Cancelled.class);
                assertEquals(2, cancelled.size());
                assertTrue(cancelled.stream().anyMatch(event -> event.getOrder().id().equals(setBuy.id())));
                assertTrue(cancelled.stream().anyMatch(event -> event.getOrder().id().equals(partialSell.id())));

                String expectedPath = "screen-absence(" + screen.currentScreenId() + ")";
                AuditAssertions.assertContainsEntry(
                        audit.entries(), "OrdersScreenDataSource", expectedPath, "Auto-claimed 80x", filled.id());
                AuditAssertions.assertContainsEntry(
                        audit.entries(), "OrdersScreenDataSource", expectedPath, "Cancelled", partialSell.id());
                AuditAssertions.assertContainsEntry(
                        audit.entries(), "OrdersScreenDataSource", expectedPath, "Cancelled", setBuy.id());
            }
        }

        @Nested
        @DisplayName("Fill and claim correction, siblings, and reanchoring")
        class FillAndClaimCorrection {
            @Test
            @DisplayName("Corrects over-estimated fill and over-claimed amount downward with audit")
            void correctsOverEstimatedFillAndOverClaimedDownwardWithAudit() {
                long now = clock.millis();
                long past = now - 10_000L;
                long placed = now - 20_000L;

                registerProduct("OVER_EST", "Over Est");
                registerProduct("CLAIM_CORR", "Claim Corr");

                Order overEstimated = OrderFixtures.buy("OVER_EST")
                        .price(10.0)
                        .amount(100)
                        .predictedFill(60)
                        .slot(19)
                        .status(new OrderStatus.Partial(placed, past))
                        .placedAt(placed)
                        .lastUpdatedAt(past)
                        .build();
                Order claimToCorrect = OrderFixtures.buy("CLAIM_CORR")
                        .price(12.0)
                        .amount(100)
                        .fill(50)
                        .claimed(40)
                        .slot(20)
                        .status(new OrderStatus.Partial(placed, past))
                        .placedAt(placed)
                        .lastUpdatedAt(past)
                        .build();

                seedOrders(overEstimated, claimToCorrect);

                ParsedPageOrder overEstEntry = ParsedPageOrderFixtures.buy("OVER_EST").slot(19).name("Over Est").price(10.0).volume(100).filled(25).claimable(25).build();
                ParsedPageOrder claimCorrEntry = ParsedPageOrderFixtures.buy("CLAIM_CORR").slot(20).name("Claim Corr").price(12.0).volume(100).filled(50).claimable(30).build();

                List<ParsedPageOrder> parsed = List.of(overEstEntry, claimCorrEntry);
                parser.stubEntries(parsed);
                eventBus.post(ordersEvent("Bazaar Orders", parsed.stream().map(ParsedPageOrder::item).toList()));

                Order afterOverEst = Order.findById(orders(), overEstimated.id()).orElseThrow();
                assertEquals(OrderProgress.exact(25, 0), afterOverEst.progress());

                Order afterClaimCorr = Order.findById(orders(), claimToCorrect.id()).orElseThrow();
                assertEquals(20, afterClaimCorr.claimedAmount());

                String expectedPath = "screen-diff(" + screen.currentScreenId() + ")";
                AuditAssertions.assertContainsEntry(
                        audit.entries(), "OrdersScreenDataSource", expectedPath, "Fill corrected -35x", overEstimated.id());
                AuditAssertions.assertContainsEntry(
                        audit.entries(), "OrdersScreenDataSource", expectedPath, "Claim corrected -20x", claimToCorrect.id());
            }

            @Test
            @DisplayName("Reconciles truncated siblings and swaps flip in the same batch")
            void reconcilesTruncatedSiblingsAndSwapsFlipInSameBatch() {
                long now = clock.millis();
                long past = now - 10_000L;
                long placed = now - 20_000L;

                registerProduct("TRUNC_SIB", "Trunc Sib");
                registerProduct("BATCH_FLIP", "Batch Flip");

                Order truncSibA = OrderFixtures.buy("TRUNC_SIB")
                        .price(14.0)
                        .amount(2_000)
                        .fill(UnitCount.fromItemWire(1_400, "1.4k"))
                        .slot(21)
                        .status(new OrderStatus.Partial(placed, past))
                        .placedAt(placed)
                        .lastUpdatedAt(past)
                        .build();
                Order truncSibB = OrderFixtures.buy("TRUNC_SIB")
                        .price(14.0)
                        .amount(2_000)
                        .fill(UnitCount.fromItemWire(1_200, "1.2k"))
                        .slot(22)
                        .status(new OrderStatus.Partial(placed, past))
                        .placedAt(placed)
                        .lastUpdatedAt(past)
                        .build();
                BookFixtures.product("TRUNC_SIB").apiAt(placed).bid(14.0, 1_350L, 2).seed();

                Order flipTarget = OrderFixtures.withSlot(
                        OrderFixtures.buy("BATCH_FLIP").price(8.0).amount(100).placedAt(placed).filledAt(past).build(),
                        new OrderSlotPosition.OnScreen(23));

                seedOrders(truncSibA, truncSibB, flipTarget);
                submitRequest(RequestFixtures.flip(flipTarget).price(16.0).at(now).build());

                ParsedPageOrder truncEntryA = ParsedPageOrderFixtures.buy("TRUNC_SIB").slot(21).name("Trunc Sib").price(14.0).volume(2_000).filled(2_000).claimable(2_000).build();
                ParsedPageOrder truncEntryB = ParsedPageOrderFixtures.buy("TRUNC_SIB").slot(22).name("Trunc Sib").price(14.0).volume(2_000).filled(1_500).claimable(1_500).build();
                ParsedPageOrder flipSellEntry = ParsedPageOrderFixtures.sell("BATCH_FLIP").slot(10).name("Batch Flip").price(16.0).volume(100).build();

                List<ParsedPageOrder> parsed = List.of(truncEntryA, truncEntryB, flipSellEntry);
                parser.stubEntries(parsed);
                eventBus.post(ordersEvent("Bazaar Orders", parsed.stream().map(ParsedPageOrder::item).toList()));

                PriceLevel<?> truncLevel = BazaarDataRegistry.get("TRUNC_SIB").tradableLevels(PriceType.INSTASELL).get(14.0);
                assertNotNull(truncLevel);
                assertEquals(500L, truncLevel.totalVolume());
                assertEquals(1, truncLevel.orderCount());

                assertTrue(Order.findById(orders(), flipTarget.id()).isEmpty());
                assertTrue(orders().stream().anyMatch(order ->
                        order.productId().equals("BATCH_FLIP") && order.isSellOffer()));
            }

            @Test
            @DisplayName("Pure reanchor preserves lastUpdatedAt and leaves zero-delta sibling untouched")
            void pureReanchorPreservesLastUpdatedAtAndLeavesZeroDeltaSiblingUntouched() {
                long now = clock.millis();
                long past = now - 10_000L;
                long placed = now - 20_000L;

                registerProduct("REANCHOR", "Reanchor");
                registerProduct("ZERO_DELTA", "Zero Delta");

                Order reanchorOrder = OrderFixtures.buy("REANCHOR")
                        .price(7.0)
                        .amount(100)
                        .slot(24)
                        .placedAt(placed)
                        .lastUpdatedAt(past)
                        .expiresAt(placed + Order.ORDER_EXPIRY_MS)
                        .build();
                Order zeroDeltaOrder = OrderFixtures.buy("ZERO_DELTA")
                        .price(9.0)
                        .amount(50)
                        .slot(28)
                        .placedAt(placed)
                        .lastUpdatedAt(past)
                        .build();
                BookFixtures.product("ZERO_DELTA").apiAt(placed).bid(9.0, 50L, 1).seed();

                seedOrders(reanchorOrder, zeroDeltaOrder);

                ParsedPageOrder reanchorEntry = ParsedPageOrderFixtures.buy("REANCHOR")
                        .slot(25).name("Reanchor").price(7.0).volume(100)
                        .status(OrderStatus.Set.INSTANCE)
                        .expiry(Optional.of(new ParsedPageOrder.ExpiryObservation(
                                placed + Order.ORDER_EXPIRY_MS, ParsedPageOrder.ExpiryPrecision.HOURS)))
                        .build();
                ParsedPageOrder zeroDeltaEntry = ParsedPageOrderFixtures.buy("ZERO_DELTA").slot(28).name("Zero Delta").price(9.0).volume(50).build();

                List<ParsedPageOrder> parsed = List.of(reanchorEntry, zeroDeltaEntry);
                parser.stubEntries(parsed);
                eventBus.post(ordersEvent("Bazaar Orders", parsed.stream().map(ParsedPageOrder::item).toList()));

                Order afterReanchor = Order.findById(orders(), reanchorOrder.id()).orElseThrow();
                assertEquals(new OrderSlotPosition.OnScreen(25), afterReanchor.slotPosition());
                assertEquals(past, afterReanchor.lastUpdatedAt());

                Order afterZeroDelta = Order.findById(orders(), zeroDeltaOrder.id()).orElseThrow();
                assertEquals(50, afterZeroDelta.unfilledAmount());
            }
        }

        @Nested
        @DisplayName("Chat and screen arrival convergence")
        class ChatAndScreenConvergence {
            @Test
            @DisplayName("Converges to identical fill, claim, slot, and book state regardless of chat-fill vs screen order")
            void chatFillAndScreenFillConverge() {
                UUID sharedId = UUID.randomUUID();
                long now = clock.millis();

                registerProduct("MITHRIL", "Mithril");
                Order chatBase = OrderFixtures.withLastUpdatedAt(
                        OrderFixtures.buyOrder("MITHRIL", 10.0, 100, now - 10_000L).withId(sharedId),
                        now - 10_000L);
                BookFixtures.product("MITHRIL").apiAt(now - 20_000L).bid(10.0, 100L, 1).seed();
                seedOrders(chatBase);

                eventBus.register(new OrderFilledDataSource());
                eventBus.post(new OrderChatEvent.BuyOrderFilled(now, "Mithril", 100, false));
                ParsedPageOrder chatEntry = ParsedPageOrderFixtures.buy("MITHRIL").slot(19).name("Mithril").price(10.0).volume(100).filled(100).claimable(100).build();
                parser.stubEntries(chatEntry);
                eventBus.post(ordersEvent("Bazaar Orders", List.of(chatEntry.item())));

                Order chatFirstOrder = orders().getFirst();
                boolean chatFirstEmptyBook = BazaarDataRegistry.get("MITHRIL").tradableLevels(PriceType.INSTASELL).isEmpty();

                resetState(parser);
                eventBus.register(new OrderFilledDataSource());
                registerProduct("MITHRIL", "Mithril");
                Order screenBase = OrderFixtures.withLastUpdatedAt(
                        OrderFixtures.buyOrder("MITHRIL", 10.0, 100, now - 10_000L).withId(sharedId),
                        now - 10_000L);
                BookFixtures.product("MITHRIL").apiAt(now - 20_000L).bid(10.0, 100L, 1).seed();
                seedOrders(screenBase);

                ParsedPageOrder screenEntry = ParsedPageOrderFixtures.buy("MITHRIL").slot(19).name("Mithril").price(10.0).volume(100).filled(100).claimable(100).build();
                parser.stubEntries(screenEntry);
                eventBus.post(ordersEvent("Bazaar Orders", List.of(screenEntry.item())));
                eventBus.post(new OrderChatEvent.BuyOrderFilled(now, "Mithril", 100, false));

                Order screenFirstOrder = orders().getFirst();
                boolean screenFirstEmptyBook = BazaarDataRegistry.get("MITHRIL").tradableLevels(PriceType.INSTASELL).isEmpty();

                assertEquals(chatFirstOrder.progress(), screenFirstOrder.progress());
                assertEquals(chatFirstOrder.isFilled(), screenFirstOrder.isFilled());
                assertEquals(chatFirstOrder.slotPosition(), screenFirstOrder.slotPosition());
                assertEquals(chatFirstEmptyBook, screenFirstEmptyBook);
                assertTrue(chatFirstEmptyBook);
            }

            @Test
            @DisplayName("Converges to identical empty storage and single claim event for chat-claim vs Phase-0 claim")
            void chatClaimAndScreenPhase0ClaimConverge() {
                long now = clock.millis();

                eventBus.register(new OrderClaimedDataSource());
                registerProduct("MITHRIL", "Mithril");
                Order chatTarget = OrderFixtures.buy("MITHRIL").price(10.0).amount(100).placedAt(now - 10_000L).filledAt(now).build();
                seedOrders(chatTarget);
                submitRequest(RequestFixtures.claim(chatTarget).projected(100).at(now).build());

                eventBus.post(new OrderChatEvent.BuyOrderClaimed(now, "Mithril", 100, 1_000.0, 10.0));
                parser.stubEmpty();
                eventBus.post(ordersEvent("Bazaar Orders", List.of()));

                List<Order> chatFirstOrders = orders();
                int chatFirstClaims = eventBus.emittedEvents(UserOrderEvent.Claimed.class).size();
                assertTrue(OrderRequestAPI.pending(activeProfile()).isEmpty());

                resetState(parser);
                eventBus.register(new OrderClaimedDataSource());
                registerProduct("MITHRIL", "Mithril");
                Order screenTarget = OrderFixtures.buy("MITHRIL").price(10.0).amount(100).placedAt(now - 10_000L).filledAt(now).build();
                seedOrders(screenTarget);
                submitRequest(RequestFixtures.claim(screenTarget).projected(100).at(now).build());

                parser.stubEmpty();
                eventBus.post(ordersEvent("Bazaar Orders", List.of()));
                eventBus.post(new OrderChatEvent.BuyOrderClaimed(now, "Mithril", 100, 1_000.0, 10.0));

                List<Order> screenFirstOrders = orders();
                int screenFirstClaims = eventBus.emittedEvents(UserOrderEvent.Claimed.class).size();
                assertTrue(OrderRequestAPI.pending(activeProfile()).isEmpty());

                assertEquals(chatFirstOrders, screenFirstOrders);
                assertTrue(chatFirstOrders.isEmpty());
                assertEquals(1, chatFirstClaims);
                assertEquals(1, screenFirstClaims);
            }
        }
    }

    @Nested
    @DisplayName("Real lore parsing end-to-end")
    class RealLoreParsing {
        @Test
        @DisplayName("Parses real ItemInfo lore through PageOrderParser and reconciles book and rendered state")
        void realLoreItemInfoParsesAndReconcilesBookAndRenderedState() {
            String displayName = "Test Lore Mithril";
            registerProduct("MITHRIL", displayName);

            ItemInfo orderItem = ItemInfoFixtures.itemInfo(
                    19,
                    "BUY " + displayName,
                    "Order amount: 1,000x",
                    "Filled: 400/1,000 (40%)",
                    "Price per unit: 12.5 coins",
                    "You have 150 items to claim!",
                    "Expires in 10h!",
                    "Vendors:",
                    "- 400x [MVP+] ZavenLoth 1h ago");

            eventBus.post(ordersEvent("Bazaar Orders", List.of(orderItem)));

            assertEquals(1, orders().size());
            Order order = orders().getFirst();
            OrderAssertions.assertBuyOrder(order, "MITHRIL", 12.5, 1_000);
            OrderAssertions.assertOrderProgress(order, 400, 250, OrderStatus.Partial.class);
            assertEquals(new OrderSlotPosition.OnScreen(19), order.slotPosition());

            PriceLevel<?> level = BookAssertions.assertBestBid(BazaarDataRegistry.get("MITHRIL"), 12.5, 600L);
            BookAssertions.assertLevel(level, 12.5, 600L, 1);

            assertTrue(screen.renderedOrders().isOpen());
            assertEquals(order, screen.renderedOrders().get(19));
            assertEquals(1, screen.renderedOrders().orders().size());
        }

        @Test
        @DisplayName("Reads event authoritative container even when live container slots are emptied by local clicks")
        void readsSnapshotWhenLiveSlotsAreEmptied() {
            String displayName = "Snapshot Test Mithril";
            registerProduct("MITHRIL", displayName);

            ItemInfo orderItem = ItemInfoFixtures.itemInfo(
                    19,
                    "BUY " + displayName,
                    "Order amount: 1,000x",
                    "Filled: 400/1,000 (40%)",
                    "Price per unit: 12.5 coins",
                    "You have 150 items to claim!",
                    "Expires in 10h!",
                    "Vendors:",
                    "- 400x [MVP+] ZavenLoth 1h ago");

            StubContainer authoritative = StubContainer.chest(6).put(19, orderItem.itemStack());
            StubContainer live = StubContainer.chest(6).put(19, orderItem.itemStack().copy());
            ContainerScreen containerScreen = live.asContainerScreen();

            live.setItem(19, ItemStack.EMPTY);

            screen.setCurrentScreen(containerScreen, BazaarScreenType.ORDERS_PAGE);
            eventBus.post(live.loadedEvent(containerScreen, BazaarScreenType.ORDERS_PAGE, authoritative, "Bazaar Orders"));

            assertEquals(1, orders().size());
            assertEquals(19, ((OrderSlotPosition.OnScreen) orders().getFirst().slotPosition()).slot());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private void resetState(OrdersScreenParserFixture parser) {
        parser.close();
        conversions.close();
        eventBus.close();
        screen.close();
        outbox.close();
        profile.close();
        orderStore.close();
        audit.close();
        registry.close();
        runtime.close();

        runtime.start();
        registry.start();
        audit.start();
        orderStore.start();
        profile.start();
        outbox.start();
        screen.start();
        eventBus.start();
        conversions.start();
        conversions.seedDefaults();
        parser.start();
        eventBus.register(new OrdersScreenDataSource(clock::millis));
    }

    private ContainerLoadedEvent ordersEvent(String title, List<ItemInfo> items) {
        StubContainer container = StubContainer.chest(6);
        for (ItemInfo item : items) {
            container.put(item.slotIndex(), item.itemStack());
        }

        ContainerScreen containerScreen = container.asContainerScreen();
        screen.setCurrentScreen(containerScreen, BazaarScreenType.ORDERS_PAGE);

        return container.loadedEvent(containerScreen, BazaarScreenType.ORDERS_PAGE, title);
    }
}
