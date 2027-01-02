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
    }

    @Test
    @DisplayName("returns 0 and emits no events for out-of-range index")
    void outOfRangeIndexReturnsZeroWithoutEvents() throws CommandSyntaxException {
        ProfileKey profile = profileSession.requireActiveProfile();
        Order liveOrder = OrderFixtures.buy("MITHRIL").price(10.0).amount(64).slot(10).placedAt(1_000L).build();
        orderStore.seed(profile, List.of(liveOrder));

        assertEquals(0, dispatcher.execute("remove 5", source));
        assertTrue(eventBus.emittedEvents(UserOrderEvent.Cancelled.class).isEmpty());
        assertEquals(List.of(liveOrder), UserOrdersStorage.orders(profile));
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
    }
}
