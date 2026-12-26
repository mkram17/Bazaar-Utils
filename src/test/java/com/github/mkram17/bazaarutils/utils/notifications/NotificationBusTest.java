package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.features.notification.order.OrderNotificationTopic;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerControllerFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.notifications.NotificationFixtures;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastCue;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastHolder;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundCue;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundHolder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("NotificationBus built-in implementations")
class NotificationBusTest {
    private static final NotificationSubject SUBJECT = NotificationFixtures.subject(OrderNotificationTopic.OUTBID)
            .batchKey("subject-key")
            .label("test-subject")
            .build();

    @RegisterExtension
    final PlayerChatFixture playerChat = PlayerChatFixture.extension();

    @RegisterExtension
    final PlayerControllerFixture playerController = PlayerControllerFixture.extension();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Test
    @DisplayName("built-in NotificationBus implementations cover all five canonical buses in enum order")
    void builtInReturnsAllFiveBuses() {
        List<NotificationBus<?>> builtIn = List.of(
                new NotificationBus.ToastBus(),
                new NotificationBus.ChatBus(),
                new NotificationBus.SoundBus(),
                new NotificationBus.OsBus(),
                new NotificationBus.AutoCommandBus()
        );
        assertEquals(
                List.of(
                        NotificationBusType.TOAST,
                        NotificationBusType.CHAT,
                        NotificationBusType.SOUND,
                        NotificationBusType.OS,
                        NotificationBusType.COMMAND
                ),
                builtIn.stream().map(NotificationBus::type).toList()
        );
    }

    @Nested
    @DisplayName("Toast, Chat, Sound, and AutoCommand buses")
    class MinecraftBuses {
        @Test
        @DisplayName("ToastBus declares GuiReady condition and forwards to PlayerController.showToast")
        void toastBusDelegatesToPlayerController() {
            NotificationBus.ToastBus bus = new NotificationBus.ToastBus();
            assertEquals(BusPayload.Key.TOAST, bus.payloadKey());
            assertEquals("GuiReady", bus.condition().describe());

            ToastHolder toast = ToastCue.of(Component.literal("Filled"), null);
            bus.deliver(SUBJECT, new BusPayload.Toast(toast));

            assertEquals(List.of(toast), playerController.shownToasts());
        }

        @Test
        @DisplayName("ChatBus delivers via PlayerChat.info")
        void chatBusDelegatesToPlayerChat() {
            NotificationBus.ChatBus bus = new NotificationBus.ChatBus();
            assertEquals(BusPayload.Key.CHAT, bus.payloadKey());
            assertEquals("Always", bus.condition().describe());

            Component message = Component.literal("Order filled!");
            bus.deliver(SUBJECT, new BusPayload.Chat(message));

            assertEquals(1, playerChat.infoMessages().size());
            assertSame(message, playerChat.infoMessages().getFirst().component());
        }

        @Test
        @DisplayName("SoundBus declares SOUND_PLAYABLE and forwards to PlayerController.playSound")
        void soundBusDelegatesToPlayerController() {
            NotificationBus.SoundBus bus = new NotificationBus.SoundBus();
            assertEquals(BusPayload.Key.SOUND, bus.payloadKey());
            assertSame(NotificationCondition.SOUND_PLAYABLE, bus.condition());

            SoundHolder cue = SoundCue.ui(Identifier.withDefaultNamespace("ui.button.click"), 0.8f, 1.0f);
            bus.deliver(SUBJECT, new BusPayload.Sound(cue));

            assertEquals(List.of(cue), playerController.playedSoundHolders());
        }

        @Test
        @DisplayName("AutoCommandBus guards against empty commands and off-profile subjects and runs normalized command")
        void autoCommandBusGuardsAndDelegates() {
            NotificationBus.AutoCommandBus bus = new NotificationBus.AutoCommandBus();
            assertEquals(BusPayload.Key.COMMAND, bus.payloadKey());
            assertEquals(
                    "(((CommandNonEmpty && PlayerPresent) && OnSkyBlock) && CurrentProfileOnly)",
                    bus.condition().describe()
            );

            assertFalse(bus.condition().test(SUBJECT, null));
            assertFalse(bus.condition().test(SUBJECT, new BusPayload.Command("   /")));
            NotificationSubject offProfile = NotificationFixtures.subject(OrderNotificationTopic.OUTBID)
                    .currentProfile(false)
                    .build();
            assertFalse(bus.condition().test(offProfile, new BusPayload.Command("/bz")));

            bus.deliver(SUBJECT, new BusPayload.Command("  /managebazaarorders  "));
            assertEquals(List.of("managebazaarorders"), playerController.commands());
        }

        @Test
        @DisplayName("OsBus exposes OS payload key and Always default condition")
        void osBusMetadata() {
            NotificationBus.OsBus bus = new NotificationBus.OsBus();
            assertEquals(BusPayload.Key.OS, bus.payloadKey());
            assertEquals(NotificationBusType.OS, bus.type());
            assertEquals("Always", bus.condition().describe());
        }
    }
}
