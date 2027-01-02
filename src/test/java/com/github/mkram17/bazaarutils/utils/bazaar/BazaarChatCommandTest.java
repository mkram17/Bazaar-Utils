package com.github.mkram17.bazaarutils.utils.bazaar;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.utils.notifications.BusPayload;

import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("BazaarChatCommand")
class BazaarChatCommandTest {
    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @Nested
    @DisplayName("Command formatting, payloads, and click events")
    class CommandFormatting {
        @ParameterizedTest(name = "{0}({1}) -> \"{3}\"")
        @CsvSource(delimiter = '|', nullValues = {"<none>"}, value = {
                "OPEN_BAZAAR | ignored             | bazaar                 | bazaar               | /bazaar",
                "OPEN_ORDERS | ignored             | managebazaarorders     | managebazaarorders   | /managebazaarorders",
                "SEARCH_ITEM | <none>              | bz                     | bz                   | /bz",
                "SEARCH_ITEM | Enchanted Diamond   | bz Enchanted Diamond   | bz Enchanted Diamond | /bz Enchanted Diamond",
                "SEARCH_ITEM | Enchanted,Diamond   | bz Enchanted Diamond   | bz Enchanted Diamond | /bz Enchanted Diamond",
                "SEARCH_ITEM | §aEnchanted Diamond | bz §aEnchanted Diamond | bz Enchanted Diamond | /bz Enchanted Diamond"
        })
        @DisplayName("normalizes command strings, payloads, and RunCommand click events")
        void formatsCommandsPayloadsAndClickEvents(
                BazaarChatCommand command,
                String rawArgs,
                String expectedRawCommand,
                String expectedCommand,
                String expectedClick
        ) {
            String[] args = rawArgs == null ? new String[0] : rawArgs.split(",");
            assertEquals(expectedRawCommand, command.commandFor(args));
            BusPayload.Command payload = command.toPayload(args);
            assertEquals(expectedCommand, payload.normalizedCommand());
            assertTrue(payload.isDeliverable());

            ClickEvent.RunCommand clickEvent = assertInstanceOf(
                    ClickEvent.RunCommand.class,
                    command.toClickEvent(args)
            );
            assertEquals(expectedClick, clickEvent.command());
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
}
