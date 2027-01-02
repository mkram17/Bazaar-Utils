package com.github.mkram17.bazaarutils.commands.orders;

import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.InMemoryOrderStore;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderSlotPosition;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.google.common.collect.ImmutableListMultimap;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.Mockito;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("RemoveOrderCommand")
class RemoveOrderCommandTest {
    @org.junit.jupiter.api.Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @org.junit.jupiter.api.Order(2)
    @RegisterExtension
    final ProfileSessionFixture profileSession = ProfileSessionFixture.extension();

    @org.junit.jupiter.api.Order(3)
    @RegisterExtension
    final InMemoryOrderStore orderStore = InMemoryOrderStore.extension();

    @org.junit.jupiter.api.Order(4)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    @org.junit.jupiter.api.Order(5)
    @RegisterExtension
    final PlayerChatFixture playerChat = PlayerChatFixture.extension();

    private CommandDispatcher<FabricClientCommandSource> dispatcher;
    private FabricClientCommandSource source;

    @BeforeEach
    void setUp() {
        RemoveOrderCommand command = new RemoveOrderCommand();
        dispatcher = new CommandDispatcher<>();
        command.getCommandBuilders(ImmutableListMultimap.of()).forEach(dispatcher::register);
        source = Mockito.mock(FabricClientCommandSource.class);
    }

    @Test
    @DisplayName("cancels the order in storage and emits UserOrderEvent.Cancelled")
    void removeOrderCommandEmitsUserOrderEventCancelled() throws CommandSyntaxException {
        ProfileKey profile = profileSession.requireActiveProfile();
        Order liveOrder = OrderFixtures.buy("MITHRIL").price(10.0).amount(64).slot(10).placedAt(1_000L).build();
        orderStore.seed(profile, List.of(liveOrder));

        int result = dispatcher.execute("remove 0", source);
        assertEquals(1, result);

        List<UserOrderEvent.Cancelled> events = eventBus.emittedEvents(UserOrderEvent.Cancelled.class);
        assertEquals(1, events.size());
        assertEquals(liveOrder.id(), events.getFirst().getOrder().id());
        assertInstanceOf(OrderStatus.Cancelled.class, events.getFirst().getOrder().status());
        assertEquals(profile, events.getFirst().getProfileKey());
        assertTrue(UserOrdersStorage.orders(profile).isEmpty());
        assertEquals(List.of("Removed " + liveOrder.describe()),
                playerChat.infoMessages().stream().map(PlayerChatFixture.InfoCall::text).toList());
    }

    @Test
    @DisplayName("removes non-actionable order from storage and prints confirmation without emitting UserOrderEvent.Cancelled")
    void nonActionableOrderSkipsCancelledEvent() throws CommandSyntaxException {
        ProfileKey profile = profileSession.requireActiveProfile();
        Order claimedOrder = OrderFixtures.buy("MITHRIL")
                .price(10.0)
                .amount(64)
                .fill(64)
                .claimed(64)
                .slot(OrderSlotPosition.Terminal.INSTANCE)
                .status(new OrderStatus.Claimed(2_000L))
                .placedAt(1_000L)
                .lastUpdatedAt(2_000L)
                .build();
        orderStore.seed(profile, List.of(claimedOrder));

        assertEquals(1, dispatcher.execute("remove 0", source));
        assertTrue(eventBus.emittedEvents(UserOrderEvent.Cancelled.class).isEmpty());
        assertTrue(UserOrdersStorage.orders(profile).isEmpty());
        assertEquals(List.of("Removed " + claimedOrder.describe()),
                playerChat.infoMessages().stream().map(PlayerChatFixture.InfoCall::text).toList());
    }

    @Test
    @DisplayName("reindexes remaining sibling order slots after removing an order")
    void reindexesSiblingSlotsAfterRemoval() throws CommandSyntaxException {
        ProfileKey profile = profileSession.requireActiveProfile();
        Order first = OrderFixtures.buy("MITHRIL").price(20.0).amount(64).slot(19).placedAt(1_000L).build();
        Order second = OrderFixtures.buy("COAL").price(10.0).amount(32).slot(20).placedAt(1_100L).build();
        orderStore.seed(profile, List.of(first, second));

        assertEquals(1, dispatcher.execute("remove 0", source));

        List<Order> remaining = UserOrdersStorage.orders(profile);
        assertEquals(1, remaining.size());
        assertEquals(second.id(), remaining.getFirst().id());
        assertEquals(first.slotPosition(), remaining.getFirst().slotPosition());
    }

    @Test
    @DisplayName("returns 0, warns player, and emits no events for out-of-range index")
    void outOfRangeIndexReturnsZeroWithoutEvents() throws CommandSyntaxException {
        ProfileKey profile = profileSession.requireActiveProfile();
        Order liveOrder = OrderFixtures.buy("MITHRIL").price(10.0).amount(64).slot(10).placedAt(1_000L).build();
        orderStore.seed(profile, List.of(liveOrder));

        assertEquals(0, dispatcher.execute("remove 5", source));
        assertTrue(eventBus.emittedEvents(UserOrderEvent.Cancelled.class).isEmpty());
        assertEquals(List.of(liveOrder), UserOrdersStorage.orders(profile));
        playerChat.assertNoInfo();
        assertEquals(1, playerChat.warnMessages().size());
        assertTrue(playerChat.warnMessages().getFirst().text().contains("Invalid order index 5"));
    }

    @Test
    @DisplayName("returns 0 and leaves storage untouched when no active profile is loaded")
    void missingActiveProfileReturnsZeroWithoutMutation() throws CommandSyntaxException {
        ProfileKey profile = profileSession.requireActiveProfile();
        Order liveOrder = OrderFixtures.buy("MITHRIL").price(10.0).amount(64).slot(10).placedAt(1_000L).build();
        orderStore.seed(profile, List.of(liveOrder));
        profileSession.setActiveProfile(null);

        assertEquals(0, dispatcher.execute("remove 0", source));
        assertTrue(eventBus.emittedEvents(UserOrderEvent.Cancelled.class).isEmpty());
        assertEquals(List.of(liveOrder), orderStore.orders(profile));
        playerChat.assertNoInfo();
    }
}
