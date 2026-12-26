package com.github.mkram17.bazaarutils.utils.bazaar;

import com.github.mkram17.bazaarutils.features.notification.order.OrderNotificationTopic;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.assertions.LangAssertions;
import com.github.mkram17.bazaarutils.utils.notifications.BusPayload;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationBusType;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("BazaarChatCommand & notification translations")
class BazaarChatCommandTest {
    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Command formatting, payloads, and click events")
    class CommandFormatting {
        @ParameterizedTest(name = "{0}({1}) -> \"{2}\"")
        @CsvSource(delimiter = '|', nullValues = {"<none>"}, value = {
                "OPEN_BAZAAR | ignored              | bazaar               | /bazaar",
                "OPEN_ORDERS | ignored              | managebazaarorders   | /managebazaarorders",
                "SEARCH_ITEM | <none>               | bz                   | /bz",
                "SEARCH_ITEM | Enchanted Diamond    | bz Enchanted Diamond | /bz Enchanted Diamond",
                "SEARCH_ITEM | §aEnchanted Diamond  | bz Enchanted Diamond | /bz Enchanted Diamond"
        })
        @DisplayName("normalizes command strings, payloads, and RunCommand click events")
        void formatsCommandsPayloadsAndClickEvents(
                BazaarChatCommand command,
                String arg,
                String expectedCommand,
                String expectedClick
        ) {
            String[] args = arg == null ? new String[0] : new String[]{ arg };
            BusPayload.Command payload = command.toPayload(args);
            assertEquals(expectedCommand, payload.normalizedCommand());
            assertTrue(payload.isDeliverable());

            ClickEvent.RunCommand clickEvent = assertInstanceOf(
                    ClickEvent.RunCommand.class,
                    command.toClickEvent(args)
            );
            assertEquals(expectedClick, clickEvent.command());
        }

        @Test
        @DisplayName("joins multiple SEARCH_ITEM arguments and preserves bare commandFor")
        void joinsMultipleSearchArgs() {
            assertEquals("bz Enchanted Diamond", BazaarChatCommand.SEARCH_ITEM.commandFor("Enchanted", "Diamond"));
            assertEquals("bazaar", BazaarChatCommand.OPEN_BAZAAR.commandFor("ignored"));
            assertEquals("managebazaarorders", BazaarChatCommand.OPEN_ORDERS.commandFor("ignored"));
            assertEquals("bz", BazaarChatCommand.SEARCH_ITEM.commandFor());
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(BazaarChatCommand.class)
        @DisplayName("exposes consistent translation keys, tooltips, and click hints")
        void exposesConsistentMetadata(BazaarChatCommand command) {
            String prefix = "bazaarutils.hypixel.commands.bazaar." + command.name().toLowerCase(Locale.ROOT);
            assertEquals(prefix + ".label", command.getTranslationKey());
            assertEquals(Component.translatable(prefix + ".hint"), command.getTooltip());
            assertEquals("[" + prefix + ".label]", command.clickHint().getString());
        }
    }

    @Nested
    @DisplayName("Notification en_us.json5 translations")
    class NotificationTranslations {
        @Test
        @DisplayName("defines BazaarChatCommand, channel, topic, and core config blocks")
        void definesAllNotificationTranslationBlocks() {
            LangAssertions.assertContainsBlock("commands.bazaar");
            LangAssertions.assertContainsEnumBlocks(
                    BazaarChatCommand.class, cmd -> cmd.name().toLowerCase(Locale.ROOT));

            LangAssertions.assertContainsBlock("notifications");
            LangAssertions.assertContainsBlock("channel");
            LangAssertions.assertContainsEnumBlocks(NotificationBusType.class, NotificationBusType::id);

            LangAssertions.assertContainsBlock("topic");
            LangAssertions.assertContainsEnumBlocks(
                    OrderNotificationTopic.class, topic -> topic.name().toLowerCase(Locale.ROOT));

            LangAssertions.assertContainsAll(
                    "\"muted_channels.{}\"",
                    "\"master_sound_volume.{}\"",
                    "\"toast_duration_ms.{}\"",
                    "\"os_only_when_unfocused.{}\"",
                    "\"order_notifications.{}\"",
                    "\"self_outbid.{}\"",
                    "\"ignore_coop_peers.{}\"",
                    "\"only_current_profile.{}\""
            );
        }
    }
}
