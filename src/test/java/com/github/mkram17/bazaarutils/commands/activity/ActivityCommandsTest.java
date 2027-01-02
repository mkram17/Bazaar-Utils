package com.github.mkram17.bazaarutils.commands.activity;

import com.github.mkram17.bazaarutils.data.bazaar.activity.BazaarActivityRecord;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.RequestFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.activity.ActivityFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.stored.InMemoryActivityStore;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.MutableClock;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRate;

import com.mojang.brigadier.CommandDispatcher;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.Mockito;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("ActivityCommands — list and clear commands")
class ActivityCommandsTest {
    private static final Instant START = Instant.parse("2026-06-15T12:00:00Z");

    private final MutableClock clock = MutableClock.at(START);

    @Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @Order(2)
    @RegisterExtension
    final ProfileSessionFixture profileSession = ProfileSessionFixture.extension();

    @Order(3)
    @RegisterExtension
    final InMemoryActivityStore activityStore = InMemoryActivityStore.extension(clock, Duration.ofDays(14));

    @Order(4)
    @RegisterExtension
    final PlayerChatFixture playerChat = PlayerChatFixture.extension();

    @Test
    @DisplayName("ListActivityCommand handles missing profile, empty store, unfiltered list, and type filters")
    void listActivityCommandHandlesAllBranches() throws Exception {
        CommandDispatcher<FabricClientCommandSource> dispatcher = new CommandDispatcher<>();
        ListActivityCommand list = new ListActivityCommand();
        dispatcher.register(list.getCommandBuilder(ClientCommands.literal("list")));
        FabricClientCommandSource source = Mockito.mock(FabricClientCommandSource.class);

        // No active profile
        profileSession.setActiveProfile(null);
        assertEquals(0, dispatcher.execute("list", source));
        assertTrue(playerChat.warnMessages().getFirst().text().contains("No active SkyBlock profile"));

        // Empty store
        ProfileKey profile = RequestFixtures.profile("Kiwi");
        profileSession.setActiveProfile(profile);
        playerChat.clear();
        assertEquals(0, dispatcher.execute("list", source));
        assertTrue(playerChat.infoMessages().getFirst().text().contains("No activity records stored for Kiwi"));

        // Seed instant_buy + instant_sell
        activityStore.seed(
                profile,
                ActivityFixtures.instantBuy("DIAMOND", 100.0, 10, clock.millis()),
                ActivityFixtures.instantSell("COAL", 50.0, TaxRate.ofPercent(1.25), 5, clock.millis() + 10L));

        playerChat.clear();
        assertEquals(1, dispatcher.execute("list", source));
        assertEquals(3, playerChat.infoMessages().size());
        assertTrue(playerChat.infoMessages().getFirst().text().contains("2 total, 2 shown"));

        // Filtered hit
        playerChat.clear();
        assertEquals(1, dispatcher.execute("list " + BazaarActivityRecord.Kind.INSTANT_BUY.key(), source));
        assertEquals(2, playerChat.infoMessages().size());
        assertTrue(playerChat.infoMessages().getFirst().text().contains("2 total, 1 shown"));

        // Filtered miss
        playerChat.clear();
        assertEquals(0, dispatcher.execute("list " + BazaarActivityRecord.Kind.FLIP.key(), source));
        assertTrue(playerChat.infoMessages().getFirst().text().contains("No activity records of type 'flip'"));
    }

    @Test
    @DisplayName("ClearActivityCommand warns when profile missing and clears stored records when present")
    void clearActivityCommandHandlesMissingProfileAndClears() throws Exception {
        CommandDispatcher<FabricClientCommandSource> dispatcher = new CommandDispatcher<>();
        ClearActivityCommand clear = new ClearActivityCommand();
        dispatcher.register(clear.getCommandBuilder(ClientCommands.literal("clear")));
        FabricClientCommandSource source = Mockito.mock(FabricClientCommandSource.class);

        profileSession.setActiveProfile(null);
        assertEquals(0, dispatcher.execute("clear", source));
        assertTrue(playerChat.warnMessages().getFirst().text().contains("No active SkyBlock profile"));

        ProfileKey profile = RequestFixtures.profile("Lime");
        profileSession.setActiveProfile(profile);
        activityStore.seed(profile, ActivityFixtures.instantBuy("DIAMOND", 100.0, 10, clock.millis()));

        playerChat.clear();
        assertEquals(1, dispatcher.execute("clear", source));
        assertTrue(activityStore.records(profile).isEmpty());
        assertTrue(playerChat.infoMessages().getFirst().text().contains("Cleared 1 activity record(s) for Lime"));
    }
}
