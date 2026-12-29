package com.github.mkram17.bazaarutils.utils.minecraft.player;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientReflection;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.TickSchedulerFixture;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastBanner;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastCue;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.AudioSource;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundCue;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundHolder;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.gui.components.toasts.ToastManager;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.resources.sounds.TickableSoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@Tag("unit")
@DisplayName("PlayerController")
class PlayerControllerTest {
    @Order(1)
    @RegisterExtension
    final MinecraftClientFixture minecraft = MinecraftClientFixture.extension();

    @Order(2)
    @RegisterExtension
    final TickSchedulerFixture tickScheduler = TickSchedulerFixture.extension();

    private SoundManager soundManager;
    private LocalPlayer player;
    private ClientLevel level;
    private ClientPacketListener connection;
    private Gui gui;
    private ToastManager toastManager;

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @BeforeEach
    void setUp() {
        soundManager = mock(SoundManager.class);
        player = mock(LocalPlayer.class);
        level = mock(ClientLevel.class);
        connection = mock(ClientPacketListener.class);
        gui = mock(Gui.class);
        toastManager = mock(ToastManager.class);

        when(soundManager.play(any(SoundInstance.class))).thenReturn(SoundEngine.PlayResult.STARTED);
        when(gui.toastManager()).thenReturn(toastManager);

        minecraft.runTasksImmediately(false).withSoundManager(soundManager);
    }

    @Nested
    @DisplayName("Command dispatch")
    class CommandDispatch {
        @Test
        @DisplayName("strips a leading slash and dispatches on the client executor")
        void stripsLeadingSlashAndSendsCommand() {
            MinecraftClientReflection.setPlayerConnection(player, connection);
            minecraft.withLocalPlayer(player);

            PlayerController.runCommand("/bz wheat");
            verify(connection, never()).sendCommand(any());

            minecraft.drainTasks();
            verify(connection).sendCommand("bz wheat");
        }

        @Test
        @DisplayName("sends commands without a leading slash unchanged")
        void sendsUnslashedCommandUnchanged() {
            MinecraftClientReflection.setPlayerConnection(player, connection);
            minecraft.withLocalPlayer(player);

            PlayerController.runCommand("bz enchanted_diamond");
            minecraft.drainTasks();

            verify(connection).sendCommand("bz enchanted_diamond");
        }

        @Test
        @DisplayName("ignores commands when client, player, or connection is unavailable")
        void ignoresWhenUnavailable() {
            minecraft.withLocalPlayer(null);
            PlayerController.runCommand("/bz");
            minecraft.drainTasks();

            MinecraftClientReflection.setPlayerConnection(player, null);
            minecraft.withLocalPlayer(player);
            PlayerController.runCommand("/bz");
            minecraft.drainTasks();

            minecraft.detachClient();
            PlayerController.runCommand("/bz");

            verify(connection, never()).sendCommand(any());
        }
    }

    @Nested
    @DisplayName("Sound playback and retries")
    class SoundPlaybackAndRetries {
        @Test
        @DisplayName("resolves the sound holder only on the client queue")
        void defersSoundResolutionToClient() {
            SoundHolder holder = mock(SoundHolder.class);
            PlayerController.playSound(holder);

            verifyNoInteractions(holder);
            minecraft.drainTasks();
            verify(holder).resolveSound();
        }

        @Test
        @DisplayName("does nothing for a silent SoundHolder")
        void ignoresSilentHolder() {
            PlayerController.playSound(SoundCue.silent());
            minecraft.drainTasks();

            verify(soundManager, never()).play(any());
            assertEquals(0, tickScheduler.pendingCount());
        }

        @Test
        @DisplayName("plays UI sounds immediately without requiring a loaded level or player")
        void playsUiSoundWithoutWorld() {
            minecraft.withLevel(null).withLocalPlayer(null);

            Identifier clickId = SoundEvents.UI_BUTTON_CLICK.value().location();
            PlayerController.playSound(SoundCue.ui(clickId, 0.5f, 1.25f));
            minecraft.drainTasks();

            ArgumentCaptor<SoundInstance> soundCaptor = ArgumentCaptor.forClass(SoundInstance.class);
            verify(soundManager).play(soundCaptor.capture());
            SoundInstance played = soundCaptor.getValue();
            assertEquals(clickId, played.getIdentifier());
            assertEquals(SoundSource.UI, played.getSource());
            assertEquals(SoundInstance.Attenuation.NONE, played.getAttenuation());
            assertTrue(played.isRelative());
            assertEquals(0, tickScheduler.pendingCount());
        }

        @Test
        @DisplayName("retries non-UI sounds at 20-tick intervals and plays once world becomes ready")
        void retriesNonUiSoundUntilWorldReady() {
            minecraft.withLevel(null).withLocalPlayer(null);

            PlayerController.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP, 0.4f);
            minecraft.drainTasks();

            verify(soundManager, never()).play(any());
            assertEquals(1, tickScheduler.pendingCount());
            assertEquals(20, tickScheduler.pending().getFirst().remainingTicks());

            minecraft.withLevel(level).withLocalPlayer(player);
            tickScheduler.runNext();
            minecraft.drainTasks();

            ArgumentCaptor<SoundInstance> soundCaptor = ArgumentCaptor.forClass(SoundInstance.class);
            verify(soundManager).play(soundCaptor.capture());
            assertEquals(SoundEvents.EXPERIENCE_ORB_PICKUP.location(), soundCaptor.getValue().getIdentifier());
            assertEquals(SoundSource.AMBIENT, soundCaptor.getValue().getSource());
            assertEquals(0, tickScheduler.pendingCount());
        }

        @Test
        @DisplayName("drops sound after five total attempts when world never becomes ready")
        void dropsAfterMaxRetryAttempts() {
            minecraft.withLevel(null).withLocalPlayer(null);

            PlayerController.playSound(SoundEvents.UI_BUTTON_CLICK, 0.25f);
            minecraft.drainTasks();

            List<Integer> delays = new ArrayList<>();
            while (tickScheduler.pendingCount() > 0) {
                delays.add(tickScheduler.pending().getFirst().remainingTicks());
                tickScheduler.runNext();
                minecraft.drainTasks();
            }

            assertEquals(List.of(20, 20, 20, 20), delays);
            verify(soundManager, never()).play(any());
        }
    }

    @Nested
    @DisplayName("Cancellable preview playback")
    class PreviewPlayback {
        @Test
        @DisplayName("returns null when client or sound manager is unavailable or playback does not start")
        void returnsNullWhenPreviewCannotStart() {
            Identifier id = Identifier.withDefaultNamespace("ui.button.click");

            when(soundManager.play(any(SoundInstance.class))).thenReturn(SoundEngine.PlayResult.NOT_STARTED);
            assertNull(PlayerController.playSoundPreview(id, 1.0f, 1.0f, AudioSource.UI));

            minecraft.withSoundManager(null);
            assertNull(PlayerController.playSoundPreview(id, 1.0f, 1.0f, AudioSource.UI));

            minecraft.detachClient();
            assertNull(PlayerController.playSoundPreview(id, 1.0f, 1.0f, AudioSource.UI));
        }

        @Test
        @DisplayName("returns a tickable preview handle that cancels cleanly and short-circuits isSoundActive")
        void managesPreviewLifecycleAndCancellation() {
            Identifier id = Identifier.withDefaultNamespace("block.note_block.pling");
            SoundInstance handle = PlayerController.playSoundPreview(id, 0.9f, 1.2f, AudioSource.UI);

            TickableSoundInstance tickable = assertInstanceOf(TickableSoundInstance.class, handle);
            assertEquals(id, tickable.getIdentifier());
            assertEquals(SoundSource.UI, tickable.getSource());
            assertEquals(SoundInstance.Attenuation.NONE, tickable.getAttenuation());
            assertTrue(tickable.isRelative());
            assertTrue(tickable.canPlaySound());
            assertFalse(tickable.isStopped());

            when(soundManager.isActive(handle)).thenReturn(true);
            assertTrue(PlayerController.isSoundActive(handle));

            PlayerController.stopSound(handle);
            assertTrue(tickable.isStopped());
            assertFalse(tickable.canPlaySound());
            verify(soundManager).stop(handle);

            assertFalse(PlayerController.isSoundActive(handle));
        }

        @Test
        @DisplayName("handles null instances safely in stopSound and isSoundActive")
        void handlesNullSafely() {
            assertFalse(PlayerController.isSoundActive(null));
            assertDoesNotThrow(() -> PlayerController.stopSound(null));
            verify(soundManager, never()).stop(any());
        }
    }

    @Nested
    @DisplayName("Toast delivery and lifecycle")
    class ToastDelivery {
        @Test
        @DisplayName("runs synchronously on the client thread and queues via client.execute off-thread")
        void dispatchesOnClientThreadOrExecutor() {
            attachGui(true);
            ToastCue first = ToastCue.of(Component.literal("Immediate"), null);

            PlayerController.showToast(first);
            ArgumentCaptor<Toast> toastCaptor = ArgumentCaptor.forClass(Toast.class);
            verify(toastManager).addToast(toastCaptor.capture());
            ToastBanner added = assertInstanceOf(ToastBanner.class, toastCaptor.getValue());
            assertEquals("Immediate", added.holder().getTitle().getString());
            assertTrue(minecraft.queuedTasks().isEmpty());

            attachGui(false);
            ToastCue second = ToastCue.of(Component.literal("Queued"), null);
            PlayerController.showToast(second);
            verify(toastManager, times(1)).addToast(any());
            assertEquals(1, minecraft.queuedTasks().size());

            minecraft.drainTasks();
            verify(toastManager, times(2)).addToast(any());
        }

        @Test
        @DisplayName("skips undeliverable toasts and missing client, gui, or toast manager")
        void skipsUndeliverableAndUnavailable() {
            attachGui(true);
            PlayerController.showToast(ToastCue.of(Component.literal("   "), null));

            when(gui.toastManager()).thenReturn(null);
            PlayerController.showToast(ToastCue.of(Component.literal("No manager"), null));

            minecraft.withGui(null);
            PlayerController.showToast(ToastCue.of(Component.literal("No gui"), null));

            minecraft.detachClient();
            PlayerController.showToast(ToastCue.of(Component.literal("No client"), null));

            verify(toastManager, never()).addToast(any());
        }

        @Test
        @DisplayName("treats Toast.NO_TOKEN as untokened and stacks fresh banners without lookup")
        void treatsNoTokenAsUntokened() {
            attachGui(true);
            ToastCue cue = ToastCue.builder(Component.literal("Stacked"))
                    .token(Toast.NO_TOKEN)
                    .build();

            PlayerController.showToast(cue);

            verify(toastManager, never()).getToast(any(), any());
            verify(toastManager).addToast(any(ToastBanner.class));
        }

        @Test
        @DisplayName("replaces or merges active tokened banners in place and dismisses when merge becomes undeliverable")
        void updatesOrDismissesActiveTokenedBanner() {
            attachGui(true);
            ToastCue initial = ToastCue.builder(Component.literal("Outbid 1"))
                    .coalesce("order-key", (previous, incoming) -> ToastCue.builder(
                                    Component.literal(previous.getTitle().getString() + " + " + incoming.getTitle().getString()))
                            .token("order-key")
                            .build())
                    .build();
            ToastBanner existing = new ToastBanner(initial);
            when(toastManager.getToast(ToastBanner.class, "order-key")).thenReturn(existing);

            PlayerController.showToast(ToastCue.builder(Component.literal("Outbid 2")).token("order-key").build());
            verify(toastManager, never()).addToast(any());
            assertEquals("Outbid 1 + Outbid 2", existing.holder().getTitle().getString());
            assertTrue(existing.isActive());

            ToastCue dismissOnMerge = ToastCue.builder(Component.literal("Active"))
                    .coalesce("dismiss-key", (previous, incoming) -> ToastCue.of(Component.literal("   "), null))
                    .build();
            ToastBanner dismissible = new ToastBanner(dismissOnMerge);
            when(toastManager.getToast(ToastBanner.class, "dismiss-key")).thenReturn(dismissible);

            PlayerController.showToast(ToastCue.builder(Component.literal("Incoming")).token("dismiss-key").build());
            assertFalse(dismissible.isActive());
            verify(toastManager, never()).addToast(any());
        }

        @Test
        @DisplayName("adds a fresh banner when an existing tokened banner is already closing")
        void addsFreshBannerWhenExistingIsInactive() {
            attachGui(true);
            ToastBanner closing = new ToastBanner(ToastCue.builder(Component.literal("Old")).token("tok").build());
            closing.dismiss();
            when(toastManager.getToast(ToastBanner.class, "tok")).thenReturn(closing);

            PlayerController.showToast(ToastCue.builder(Component.literal("Fresh")).token("tok").build());

            ArgumentCaptor<Toast> toastCaptor = ArgumentCaptor.forClass(Toast.class);
            verify(toastManager).addToast(toastCaptor.capture());
            ToastBanner added = assertInstanceOf(ToastBanner.class, toastCaptor.getValue());
            assertEquals("Fresh", added.holder().getTitle().getString());
        }

        @Test
        @DisplayName("forwards resetTimerOnUpdate=false during in-place tokened updates")
        void respectsResetTimerOnUpdateFalse() {
            attachGui(true);
            when(toastManager.getNotificationDisplayTimeMultiplier()).thenReturn(1.0);

            ToastBanner existing = new ToastBanner(ToastCue.builder(Component.literal("Initial"))
                    .duration(Duration.ofSeconds(2))
                    .token("keep-clock")
                    .build());
            when(toastManager.getToast(ToastBanner.class, "keep-clock")).thenReturn(existing);

            existing.update(toastManager, 0L);
            existing.update(toastManager, 1_500L);
            assertTrue(existing.isActive());

            PlayerController.showToast(ToastCue.builder(Component.literal("Updated"))
                    .duration(Duration.ofSeconds(2))
                    .token("keep-clock")
                    .resetTimerOnUpdate(false)
                    .build());

            assertEquals("Updated", existing.holder().getTitle().getString());
            existing.update(toastManager, 2_100L);
            assertFalse(existing.isActive(), "Expected banner to expire at original 2000ms deadline");
        }

        @Test
        @DisplayName("dismissToast and isToastActive enforce thread, token, and lifecycle guards")
        void dismissAndActiveQueryRespectGuards() {
            attachGui(true);
            ToastBanner banner = new ToastBanner(ToastCue.builder(Component.literal("Live")).token("live-tok").build());
            when(toastManager.getToast(ToastBanner.class, "live-tok")).thenReturn(banner);

            assertFalse(PlayerController.isToastActive(Toast.NO_TOKEN));
            assertTrue(PlayerController.isToastActive("live-tok"));

            attachGui(false);
            assertFalse(PlayerController.isToastActive("live-tok"));
            PlayerController.dismissToast(Toast.NO_TOKEN);
            assertTrue(minecraft.queuedTasks().isEmpty());

            PlayerController.dismissToast("live-tok");
            assertTrue(banner.isActive());
            minecraft.drainTasks();
            assertFalse(banner.isActive());

            attachGui(true);
            assertFalse(PlayerController.isToastActive("live-tok"));
        }

        private void attachGui(boolean sameThread) {
            minecraft.withGui(gui).setSameThread(sameThread);
        }
    }
}
