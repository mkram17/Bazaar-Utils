package com.github.mkram17.bazaarutils.utils.minecraft.player;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientReflection;
import com.github.mkram17.bazaarutils.utils.Result;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.TickScheduler;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastBanner;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastCue;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastHolder;
import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemButton;
import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemRef;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.AudioSource;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundCue;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundHolder;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundRef;
import net.minecraft.client.Minecraft;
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
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.quality.Strictness;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

@Tag("unit")
@DisplayName("PlayerController")
@ExtendWith(MockitoExtension.class)
class PlayerControllerTest {
    private final ArrayDeque<Runnable> clientTasks = new ArrayDeque<>();
    private final ArrayDeque<Runnable> scheduledRetries = new ArrayDeque<>();
    private final List<Integer> scheduledDelays = new ArrayList<>();

    @Mock
    private Minecraft client;

    @Mock
    private SoundManager soundManager;

    @Mock
    private LocalPlayer player;

    @Mock
    private ClientLevel level;

    @Mock
    private ClientPacketListener connection;

    @Mock
    private Gui gui;

    @Mock
    private ToastManager toastManager;

    @Captor
    private ArgumentCaptor<SoundInstance> soundCaptor;

    @Captor
    private ArgumentCaptor<Toast> toastCaptor;

    private MockedStatic<Minecraft> minecraft;
    private MockedStatic<TickScheduler> tickScheduler;

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @BeforeEach
    void setUp() {
        lenient().doAnswer(invocation -> {
            clientTasks.add(invocation.getArgument(0));
            return null;
        }).when(client).execute(any(Runnable.class));
        lenient().when(client.getSoundManager()).thenReturn(soundManager);
        lenient().when(soundManager.play(any(SoundInstance.class))).thenReturn(SoundEngine.PlayResult.STARTED);
        lenient().when(gui.toastManager()).thenReturn(toastManager);

        try {
            minecraft = mockStatic(Minecraft.class, Mockito.withSettings().strictness(Strictness.LENIENT));
            minecraft.when(Minecraft::getInstance).thenReturn(client);

            tickScheduler = mockStatic(TickScheduler.class, Mockito.withSettings().strictness(Strictness.LENIENT));
            tickScheduler.when(() -> TickScheduler.schedule(anyInt(), any(Runnable.class)))
                    .thenAnswer(invocation -> {
                        scheduledDelays.add(invocation.getArgument(0));
                        scheduledRetries.add(invocation.getArgument(1));
                        return null;
                    });
        } catch (Throwable failure) {
            closeStatics();
            throw failure;
        }
    }

    @AfterEach
    void tearDown() {
        clientTasks.clear();
        scheduledRetries.clear();
        scheduledDelays.clear();
        closeStatics();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Command dispatch")
    class CommandDispatch {
        @Test
        @DisplayName("strips a leading slash and dispatches on the client executor")
        void stripsLeadingSlashAndSendsCommand() {
            MinecraftClientReflection.setPlayerConnection(player, connection);
            client.player = player;

            PlayerController.runCommand("/bz wheat");
            verify(connection, never()).sendCommand(any());

            drainClientTasks();
            verify(connection).sendCommand("bz wheat");
        }

        @Test
        @DisplayName("sends commands without a leading slash unchanged")
        void sendsUnslashedCommandUnchanged() {
            MinecraftClientReflection.setPlayerConnection(player, connection);
            client.player = player;

            PlayerController.runCommand("bz enchanted_diamond");
            drainClientTasks();

            verify(connection).sendCommand("bz enchanted_diamond");
        }

        @Test
        @DisplayName("ignores commands when client, player, or connection is unavailable")
        void ignoresWhenUnavailable() {
            client.player = null;
            PlayerController.runCommand("/bz");
            drainClientTasks();

            MinecraftClientReflection.setPlayerConnection(player, null);
            client.player = player;
            PlayerController.runCommand("/bz");
            drainClientTasks();

            minecraft.when(Minecraft::getInstance).thenReturn(null);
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
            drainClientTasks();
            verify(holder).resolveSound();
        }

        @Test
        @DisplayName("does nothing for a silent SoundHolder")
        void ignoresSilentHolder() {
            PlayerController.playSound(SoundCue.silent());
            drainClientTasks();

            verify(soundManager, never()).play(any());
            assertTrue(scheduledRetries.isEmpty());
        }

        @Test
        @DisplayName("plays UI sounds immediately without requiring a loaded level or player")
        void playsUiSoundWithoutWorld() {
            client.level = null;
            client.player = null;

            Identifier clickId = SoundEvents.UI_BUTTON_CLICK.value().location();
            PlayerController.playSound(SoundCue.ui(clickId, 0.5f, 1.25f));
            drainClientTasks();

            verify(soundManager).play(soundCaptor.capture());
            SoundInstance played = soundCaptor.getValue();
            assertEquals(clickId, played.getIdentifier());
            assertEquals(SoundSource.UI, played.getSource());
            assertEquals(SoundInstance.Attenuation.NONE, played.getAttenuation());
            assertTrue(played.isRelative());
            assertTrue(scheduledRetries.isEmpty());
        }

        @Test
        @DisplayName("retries non-UI sounds at 20-tick intervals and plays once world becomes ready")
        void retriesNonUiSoundUntilWorldReady() {
            client.level = null;
            client.player = null;

            PlayerController.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP, 0.4f);
            drainClientTasks();

            verify(soundManager, never()).play(any());
            assertEquals(List.of(20), scheduledDelays);

            client.level = level;
            client.player = player;
            scheduledRetries.removeFirst().run();
            drainClientTasks();

            verify(soundManager).play(soundCaptor.capture());
            assertEquals(SoundEvents.EXPERIENCE_ORB_PICKUP.location(), soundCaptor.getValue().getIdentifier());
            assertEquals(SoundSource.AMBIENT, soundCaptor.getValue().getSource());
            assertTrue(scheduledRetries.isEmpty());
        }

        @Test
        @DisplayName("drops sound after five total attempts when world never becomes ready")
        void dropsAfterMaxRetryAttempts() {
            client.level = null;
            client.player = null;

            PlayerController.playSound(SoundEvents.UI_BUTTON_CLICK, 0.25f);
            drainClientTasks();

            while (!scheduledRetries.isEmpty()) {
                scheduledRetries.removeFirst().run();
                drainClientTasks();
            }

            // Attempts 1..4 schedule 20-tick retries; attempt 5 drops without rescheduling.
            assertEquals(List.of(20, 20, 20, 20), scheduledDelays);
            verify(soundManager, never()).play(any());
        }

        @Test
        @DisplayName("plays ItemButton default UI click sound without a world")
        void itemButtonDefaultSoundHolderPlaysUiClick() {
            client.level = null;
            client.player = null;

            ItemButton button = new ItemButton() {
                @Override
                public int getSlotIndex() {
                    return 0;
                }

                @Override
                public ItemRef getItemRef() {
                    return ItemRef.of(ItemButton.DEFAULT_TEMPLATE);
                }

                @Override
                public Result onButtonClicked(@NotNull ContainerAction action) {
                    return Result.CANCELLED;
                }

                @Override
                public ScreenMatcher<BazaarScreenType> screenConstraints() {
                    return ScreenMatcher.any(BazaarScreenType.class);
                }
            };

            assertEquals(AudioSource.UI, button.getAudioSource());
            assertEquals(SoundHolder.DEFAULT_VOLUME, button.getSoundVolume());
            assertEquals(SoundHolder.DEFAULT_PITCH, button.getSoundPitch());
            assertEquals(SoundRef.of(ItemButton.BUTTON_SOUND), button.getSoundRef());
            assertEquals(AudioSource.UI, ItemButton.DEFAULT_CLICK_SOUND.getAudioSource());

            PlayerController.playSound(button);
            drainClientTasks();

            verify(soundManager).play(soundCaptor.capture());
            assertEquals(SoundEvents.UI_BUTTON_CLICK.value().location(), soundCaptor.getValue().getIdentifier());
            assertEquals(SoundSource.UI, soundCaptor.getValue().getSource());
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

            when(client.getSoundManager()).thenReturn(null);
            assertNull(PlayerController.playSoundPreview(id, 1.0f, 1.0f, AudioSource.UI));

            minecraft.when(Minecraft::getInstance).thenReturn(null);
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

            // Preview reports inactive immediately even if SoundManager still reports active until next audio tick.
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
            verify(toastManager).addToast(toastCaptor.capture());
            ToastBanner added = assertInstanceOf(ToastBanner.class, toastCaptor.getValue());
            assertEquals("Immediate", added.holder().getTitle().getString());
            assertTrue(clientTasks.isEmpty());

            attachGui(false);
            ToastCue second = ToastCue.of(Component.literal("Queued"), null);
            PlayerController.showToast(second);
            verify(toastManager, times(1)).addToast(any());
            assertEquals(1, clientTasks.size());

            drainClientTasks();
            verify(toastManager, times(2)).addToast(any());
        }

        @Test
        @DisplayName("skips undeliverable toasts and missing client, gui, or toast manager")
        void skipsUndeliverableAndUnavailable() {
            attachGui(true);
            PlayerController.showToast(ToastCue.of(Component.literal("   "), null));

            when(gui.toastManager()).thenReturn(null);
            PlayerController.showToast(ToastCue.of(Component.literal("No manager"), null));

            MinecraftClientReflection.setClientGui(client, null);
            PlayerController.showToast(ToastCue.of(Component.literal("No gui"), null));

            minecraft.when(Minecraft::getInstance).thenReturn(null);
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

            // A merge that produces an undeliverable toast dismisses the active banner instead of replacing it.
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
                    .duration(java.time.Duration.ofSeconds(2))
                    .token("keep-clock")
                    .build());
            when(toastManager.getToast(ToastBanner.class, "keep-clock")).thenReturn(existing);

            existing.update(toastManager, 0L);
            existing.update(toastManager, 1_500L);
            assertTrue(existing.isActive());

            PlayerController.showToast(ToastCue.builder(Component.literal("Updated"))
                    .duration(java.time.Duration.ofSeconds(2))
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

            // Off-thread isToastActive always returns false; dismissToast queues on client.execute.
            attachGui(false);
            assertFalse(PlayerController.isToastActive("live-tok"));
            PlayerController.dismissToast(Toast.NO_TOKEN);
            assertTrue(clientTasks.isEmpty());

            PlayerController.dismissToast("live-tok");
            assertTrue(banner.isActive());
            drainClientTasks();
            assertFalse(banner.isActive());

            attachGui(true);
            assertFalse(PlayerController.isToastActive("live-tok"));
        }

        private void attachGui(boolean sameThread) {
            MinecraftClientReflection.setClientGui(client, gui);
            lenient().when(client.isSameThread()).thenReturn(sameThread);
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private void closeStatics() {
        closeSafely(tickScheduler);
        tickScheduler = null;
        closeSafely(minecraft);
        minecraft = null;
    }

    private void drainClientTasks() {
        while (!clientTasks.isEmpty()) {
            clientTasks.removeFirst().run();
        }
    }

    private static void closeSafely(MockedStatic<?> mock) {
        if (mock != null && !mock.isClosed()) {
            mock.close();
        }
    }
}
