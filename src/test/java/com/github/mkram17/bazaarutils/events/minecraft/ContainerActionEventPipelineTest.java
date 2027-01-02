package com.github.mkram17.bazaarutils.events.minecraft;

import com.github.mkram17.bazaarutils.mixins.accessors.AbstractContainerScreenAccessor;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientReflection;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerInteraction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.InteractionSource;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotAddress;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotSpec;

import kotlin.Unit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import tech.thatgravyboat.skyblockapi.api.events.base.EventBus;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("unit")
@DisplayName("ContainerActionEvent & ContainerActionDispatcher")
class ContainerActionEventPipelineTest {
    @RegisterExtension
    final BazaarScreenFixture screenFixture = BazaarScreenFixture.extension();

    @RegisterExtension
    final MinecraftClientFixture minecraft = MinecraftClientFixture.extension();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Pre and Post event contracts")
    class PreAndPostEventContracts {
        @Test
        @DisplayName("returns false on empty bus and stops downstream listeners when cancelled")
        void cancellationStopsDownstreamListeners() {
            StubContainer container = StubContainer.chest(3).put(2, ItemInfoFixtures.itemStack("Slot 2"));
            ContainerScreen screen = container.asContainerScreen();
            Slot slot = container.slot(screen, 2);

            ContainerActionEvent.Pre pre = container.preClick(screen, null, slot);
            assertFalse(pre.isCancelled());
            assertFalse(pre.isRemapped());
            assertEquals(InteractionSource.USER, pre.getSource());
            assertEquals(SlotZone.TOP_CONTAINER, pre.getZone());
            assertEquals(2, pre.getContainerSlot().orElseThrow());

            EventBus emptyBus = new EventBus();
            assertFalse(pre.post(emptyBus));

            AtomicBoolean secondRan = new AtomicBoolean(false);
            EventBus bus = new EventBus();
            bus.register(ContainerActionEvent.Pre.class, 0, false, event -> {
                event.cancel();
                return Unit.INSTANCE;
            });
            bus.register(ContainerActionEvent.Pre.class, 10, false, event -> {
                secondRan.set(true);
                return Unit.INSTANCE;
            });

            assertTrue(pre.post(bus));
            assertTrue(pre.isCancelled());
            assertFalse(secondRan.get());
        }

        @Test
        @DisplayName("remaps action and slot atomically across top, player main, hotbar, outside, and out-of-bounds")
        void remapsAtomicallyAcrossAllZones() {
            ItemStack topItem = ItemInfoFixtures.itemStack("Top");
            ItemStack mainItem = ItemInfoFixtures.itemStack("Main");
            ItemStack hotbarItem = ItemInfoFixtures.itemStack("Hotbar");
            StubContainer container = StubContainer.chest(3).put(0, topItem);
            Inventory playerInv = StubContainer.stubPlayerInventory();
            playerInv.setItem(9, mainItem);
            playerInv.setItem(0, hotbarItem);
            ContainerScreen screen = container.asContainerScreen(playerInv);
            Slot topSlot = container.slot(screen, 0);
            int mainMenuIndex = container.playerSlot(screen, 9).index;
            int hotbarMenuIndex = container.playerSlot(screen, 0).index;

            ContainerActionEvent.Pre pre = container.preClick(screen, null, topSlot);
            ContainerInteraction original = pre.getOriginal();

            pre.remap(ContainerAction.SHIFT_LEFT);
            assertTrue(pre.isRemapped());
            assertEquals(ContainerAction.LEFT, original.action());
            assertEquals(ContainerAction.SHIFT_LEFT, pre.getAction());

            pre.remapSlot(mainMenuIndex);
            assertEquals(SlotZone.PLAYER_MAIN, pre.getZone());
            assertEquals(mainMenuIndex, pre.getSlotId());
            assertEquals(9, pre.getContainerSlot().orElseThrow());
            assertSame(mainItem, pre.getItem());
            assertEquals(0, original.slotId());

            pre.remap(hotbarMenuIndex, ContainerAction.DROP_ONE);
            assertEquals(SlotZone.PLAYER_HOTBAR, pre.getZone());
            assertEquals(hotbarMenuIndex, pre.getSlotId());
            assertEquals(0, pre.getContainerSlot().orElseThrow());
            assertSame(hotbarItem, pre.getItem());
            assertEquals(ContainerAction.DROP_ONE, pre.getAction());

            pre.remapSlot(AbstractContainerMenu.SLOT_CLICKED_OUTSIDE);
            assertNull(pre.getSlot());
            assertEquals(SlotZone.OUTSIDE, pre.getZone());
            assertTrue(pre.getItem().isEmpty());
            assertTrue(pre.getContainerSlot().isEmpty());
            assertTrue(pre.toItemInfo().isEmpty());

            pre.remapSlot(-1);
            assertNull(pre.getSlot());
            assertEquals(SlotZone.BORDER, pre.getZone());

            pre.remapSlot(999);
            assertNull(pre.getSlot());
            assertEquals(SlotZone.BORDER, pre.getZone());
        }
    }

    @Nested
    @DisplayName("Scope stack and screen-click dispatch")
    class ScopeStackAndScreenClickDispatch {
        @Test
        @DisplayName("isolates nested scopes and cleans up on thrown exception")
        void isolatesNestedScopesOnException() {
            assertEquals(InteractionSource.EXTERNAL, ContainerActionDispatcher.currentSource(InteractionSource.EXTERNAL));
            assertFalse(ContainerActionDispatcher.isInDoubleClickBurst());

            AtomicBoolean innerChecked = new AtomicBoolean(false);
            ContainerActionDispatcher.withScope(InteractionSource.USER, true, () -> {
                assertEquals(InteractionSource.USER, ContainerActionDispatcher.currentSource(InteractionSource.EXTERNAL));
                assertTrue(ContainerActionDispatcher.isInDoubleClickBurst());

                assertThrows(IllegalStateException.class, () ->
                        ContainerActionDispatcher.withScope(InteractionSource.PROGRAMMATIC, false, () -> {
                            assertEquals(InteractionSource.PROGRAMMATIC, ContainerActionDispatcher.currentSource(InteractionSource.EXTERNAL));
                            assertFalse(ContainerActionDispatcher.isInDoubleClickBurst());
                            innerChecked.set(true);

                            throw new IllegalStateException("boom");
                        }));

                assertEquals(InteractionSource.USER, ContainerActionDispatcher.currentSource(InteractionSource.EXTERNAL));
                assertTrue(ContainerActionDispatcher.isInDoubleClickBurst());
            });

            assertTrue(innerChecked.get());
            assertEquals(InteractionSource.EXTERNAL, ContainerActionDispatcher.currentSource(InteractionSource.EXTERNAL));
            assertFalse(ContainerActionDispatcher.isInDoubleClickBurst());
        }

        @Test
        @DisplayName("suppresses proceed and Post when Pre is cancelled")
        void cancellationSuppressesProceedAndPost() {
            StubContainer container = StubContainer.chest(3).put(2, ItemInfoFixtures.itemStack("Slot 2"));
            Inventory playerInv = StubContainer.stubPlayerInventory();
            ContainerScreen screen = container.screen().playerInventory(playerInv).containerId(7).carried(ItemStack.EMPTY).build();
            screenFixture.setCurrentScreen(screen, BazaarScreenType.ORDERS_PAGE);
            LocalPlayer player = mockPlayer(screen.getMenu());
            Slot slot = container.slot(screen, 2);

            EventBus bus = new EventBus();
            AtomicBoolean proceeded = new AtomicBoolean(false);
            List<ContainerActionEvent.Post> posts = new ArrayList<>();
            bus.register(ContainerActionEvent.Pre.class, 0, false, event -> {
                event.cancel();
                return Unit.INSTANCE;
            });
            bus.register(ContainerActionEvent.Post.class, 0, false, event -> {
                posts.add(event);
                return Unit.INSTANCE;
            });

            ContainerActionDispatcher.handleScreenClick(
                    bus, screen, slot, 2, 0, ContainerInput.PICKUP, interaction -> {
                        proceeded.set(true);
                        ContainerActionDispatcher.handleContainerInput(
                                bus, 7, interaction.slotId(), interaction.action().buttonNum(),
                                interaction.action().containerInput(), player);
                    });

            assertFalse(proceeded.get());
            assertTrue(posts.isEmpty());
        }

        @Test
        @DisplayName("propagates remapped target, action, ScreenContext snapshot, and USER source into proceed and Post")
        void remapPropagatesIntoProceedAndPost() {
            StubContainer container = StubContainer.chest(3).put(0, ItemInfoFixtures.itemStack("Top"));
            Inventory playerInv = StubContainer.stubPlayerInventory(1, ItemInfoFixtures.itemStack("Hotbar"));
            ContainerScreen screen = container.screen().playerInventory(playerInv).containerId(9).carried(ItemStack.EMPTY).build();
            ScreenContext context = screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);
            LocalPlayer player = mockPlayer(screen.getMenu());
            Slot topSlot = container.slot(screen, 0);
            int hotbarMenuIndex = container.playerSlot(screen, 1).index;

            EventBus bus = new EventBus();
            AtomicReference<ContainerInteraction> seenProceed = new AtomicReference<>();
            AtomicReference<ContainerActionEvent.Post> seenPost = new AtomicReference<>();
            bus.register(ContainerActionEvent.Pre.class, 0, false, event -> {
                event.remap(hotbarMenuIndex, ContainerAction.SHIFT_LEFT);
                return Unit.INSTANCE;
            });
            bus.register(ContainerActionEvent.Post.class, 0, false, event -> {
                seenPost.set(event);
                return Unit.INSTANCE;
            });

            ContainerActionDispatcher.handleScreenClick(
                    bus, screen, topSlot, 0, 0, ContainerInput.PICKUP, interaction -> {
                        seenProceed.set(interaction);
                        ContainerActionDispatcher.handleContainerInput(
                                bus, 9, interaction.slotId(), interaction.action().buttonNum(),
                                interaction.action().containerInput(), player);
                    });

            assertEquals(hotbarMenuIndex, seenProceed.get().slotId());
            assertEquals(SlotZone.PLAYER_HOTBAR, seenProceed.get().zone());
            assertEquals(ContainerAction.SHIFT_LEFT, seenProceed.get().action());

            assertEquals(hotbarMenuIndex, seenPost.get().getSlotId());
            assertEquals(SlotZone.PLAYER_HOTBAR, seenPost.get().getZone());
            assertEquals(ContainerAction.SHIFT_LEFT, seenPost.get().getAction());
            assertEquals(InteractionSource.USER, seenPost.get().getSource());
            assertSame(context, seenPost.get().getScreenContext());
            assertFalse(seenPost.get().isDoubleClickBurst());
        }

        @Test
        @DisplayName("defaults handleContainerInput to EXTERNAL and propagates doubleClickBurst across nested click")
        void defaultsToExternalAndPropagatesBurst() {
            StubContainer container = StubContainer.chest(3).put(4, ItemInfoFixtures.itemStack("Slot 4"));
            ContainerScreen screen = container.screen().playerInventory(StubContainer.stubPlayerInventory()).containerId(5).carried(ItemStack.EMPTY).build();
            screenFixture.setCurrentScreen(screen, BazaarScreenType.ORDERS_PAGE);
            LocalPlayer player = mockPlayer(screen.getMenu());
            Slot slot = container.slot(screen, 4);

            EventBus bus = new EventBus();
            List<ContainerActionEvent.Pre> pres = new ArrayList<>();
            List<ContainerActionEvent.Post> posts = new ArrayList<>();
            bus.register(ContainerActionEvent.Pre.class, 0, false, event -> {
                pres.add(event);
                return Unit.INSTANCE;
            });
            bus.register(ContainerActionEvent.Post.class, 0, false, event -> {
                posts.add(event);
                return Unit.INSTANCE;
            });

            ContainerActionDispatcher.handleContainerInput(bus, 5, 4, 0, ContainerInput.PICKUP, player);
            ContainerActionDispatcher.inDoubleClickBurst(() ->
                    ContainerActionDispatcher.handleScreenClick(
                            bus, screen, slot, 4, 0, ContainerInput.QUICK_MOVE, interaction ->
                                    ContainerActionDispatcher.handleContainerInput(
                                            bus, 5, interaction.slotId(), interaction.action().buttonNum(),
                                            interaction.action().containerInput(), player)));

            assertEquals(2, posts.size());
            assertEquals(InteractionSource.EXTERNAL, posts.getFirst().getSource());
            assertFalse(posts.getFirst().isDoubleClickBurst());

            assertEquals(1, pres.size());
            assertEquals(InteractionSource.USER, pres.getFirst().getSource());
            assertTrue(pres.getFirst().isDoubleClickBurst());

            assertEquals(InteractionSource.USER, posts.get(1).getSource());
            assertTrue(posts.get(1).isDoubleClickBurst());
        }

        @Test
        @DisplayName("snapshots server-authoritative top-container items across Pre, Post, and remapSlot even after live slot mutation")
        void snapshotsAuthoritativeItemsWhenLiveSlotsMutated() {
            ItemStack cancelStack = ItemInfoFixtures.itemStack("Cancel Order");
            ItemStack confirmStack = ItemInfoFixtures.itemStack("Confirm");
            StubContainer live = StubContainer.chest(3)
                    .put(11, cancelStack.copy())
                    .put(13, confirmStack.copy());
            ContainerScreen screen = live.screen()
                    .playerInventory(StubContainer.stubPlayerInventory())
                    .containerId(14)
                    .carried(ItemStack.EMPTY)
                    .build();
            LocalPlayer player = mockPlayer(screen.getMenu());
            minecraft.withLocalPlayer(player).runTasksImmediately(false);
            screenFixture.setCurrentScreen(screen, BazaarScreenType.SELL_OFFER_OPTIONS);

            ContainerLoadedHandler.onServerSlot(screen.getMenu(), 11, 1, cancelStack);
            ContainerLoadedHandler.onServerSlot(screen.getMenu(), 13, 2, confirmStack);
            minecraft.clearTasks();

            // Simulate local doClick emptying both live top-container slots before a rapid second click.
            live.setItem(11, ItemStack.EMPTY);
            live.setItem(13, ItemStack.EMPTY);

            SlotSpec cancelSpec = SlotSpec.of(
                    "cancel", SlotAddress.fixed(11), query -> query.withCustomName("Cancel Order"), action -> true);
            SlotSpec confirmSpec = SlotSpec.of(
                    "confirm", SlotAddress.fixed(13), query -> query.withCustomName("Confirm"), action -> true);
            Slot slot11 = live.slot(screen, 11);

            EventBus bus = new EventBus();
            AtomicBoolean preMatchedBeforeRemap = new AtomicBoolean(false);
            AtomicBoolean preMatchedAfterRemap = new AtomicBoolean(false);
            AtomicReference<ContainerActionEvent.Post> seenPost = new AtomicReference<>();
            bus.register(ContainerActionEvent.Pre.class, 0, false, event -> {
                preMatchedBeforeRemap.set(cancelSpec.matches(event.getInteraction()));
                event.remapSlot(13);
                preMatchedAfterRemap.set(confirmSpec.matches(event.getInteraction()));

                return Unit.INSTANCE;
            });
            bus.register(ContainerActionEvent.Post.class, 0, false, event -> {
                seenPost.set(event);
                return Unit.INSTANCE;
            });

            ContainerActionDispatcher.handleScreenClick(
                    bus, screen, slot11, 11, 0, ContainerInput.PICKUP, interaction ->
                            ContainerActionDispatcher.handleContainerInput(
                                    bus, 14, interaction.slotId(), interaction.action().buttonNum(),
                                    interaction.action().containerInput(), player));

            assertTrue(preMatchedBeforeRemap.get(), "Pre should match authoritative item despite emptied live slot");
            assertTrue(preMatchedAfterRemap.get(), "remapSlot should re-resolve authoritative item for the new top slot");
            assertNotNull(seenPost.get());
            assertTrue(confirmSpec.matches(seenPost.get().getInteraction()),
                    "Post should snapshot authoritative item despite emptied live slot");
            assertEquals("Confirm", seenPost.get().toItemInfo().orElseThrow().itemStack().getHoverName().getString());
        }

        @Test
        @DisplayName("reads live slot.getItem() for player-inventory slots and preserves zone stack source across withSlot remaps")
        void readsLiveItemForPlayerInventoryAndRemapsAcrossZones() {
            ItemStack authTop = ItemInfoFixtures.itemStack("Auth Top");
            ItemStack playerItem = ItemInfoFixtures.itemStack("Player Live");
            StubContainer live = StubContainer.chest(3).put(11, ItemStack.EMPTY);
            Inventory playerInv = StubContainer.stubPlayerInventory(2, playerItem);
            ContainerScreen screen = live.screen()
                    .playerInventory(playerInv)
                    .containerId(16)
                    .carried(ItemStack.EMPTY)
                    .build();
            LocalPlayer player = mockPlayer(screen.getMenu());
            minecraft.withLocalPlayer(player).runTasksImmediately(false);
            screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);

            ContainerLoadedHandler.onServerSlot(screen.getMenu(), 11, 1, authTop);
            minecraft.clearTasks();

            Slot playerSlot = live.playerSlot(screen, 2);
            Slot topSlot = live.slot(screen, 11);

            ContainerInteraction fromPlayer = ContainerInteraction.of(
                    playerSlot, playerSlot.index, ContainerAction.LEFT, InteractionSource.USER, false);
            assertEquals(SlotZone.PLAYER_HOTBAR, fromPlayer.zone());
            assertSame(playerItem, fromPlayer.item());

            ContainerInteraction remappedToTop = fromPlayer.withSlot(screen.getMenu(), topSlot, topSlot.index);
            assertEquals(SlotZone.TOP_CONTAINER, remappedToTop.zone());
            assertEquals("Auth Top", remappedToTop.item().getHoverName().getString());

            ContainerInteraction remappedBackToPlayer = remappedToTop.withSlot(screen.getMenu(), playerSlot, playerSlot.index);
            assertEquals(SlotZone.PLAYER_HOTBAR, remappedBackToPlayer.zone());
            assertSame(playerItem, remappedBackToPlayer.item());
        }
    }

    @Nested
    @DisplayName("handleContainerInput guards")
    class HandleContainerInputGuards {
        @Test
        @DisplayName("ignores null player and mismatched containerId")
        void ignoresInvalidMenuState() {
            StubContainer container = StubContainer.chest(3);
            ContainerScreen screen = container.screen().playerInventory(StubContainer.stubPlayerInventory()).containerId(12).carried(ItemStack.EMPTY).build();
            LocalPlayer livePlayer = mockPlayer(screen.getMenu());

            EventBus bus = new EventBus();
            List<ContainerActionEvent.Post> posts = new ArrayList<>();
            bus.register(ContainerActionEvent.Post.class, 0, false, event -> {
                posts.add(event);
                return Unit.INSTANCE;
            });

            ContainerActionDispatcher.handleContainerInput(bus, 12, 0, 0, ContainerInput.PICKUP, null);
            ContainerActionDispatcher.handleContainerInput(bus, 99, 0, 0, ContainerInput.PICKUP, livePlayer);

            assertTrue(posts.isEmpty());
        }

        @ParameterizedTest(name = "slotNum={0}")
        @ValueSource(ints = {-999, -1, 999})
        @DisplayName("dispatches null-slot Post event with OUTSIDE or BORDER zone for non-indexed slots")
        void classifiesOutsideAndOutOfBoundsSlots(int slotNum) {
            StubContainer container = StubContainer.chest(3);
            ContainerScreen screen = container.screen().playerInventory(StubContainer.stubPlayerInventory()).containerId(12).carried(ItemStack.EMPTY).build();
            LocalPlayer player = mockPlayer(screen.getMenu());

            EventBus bus = new EventBus();
            AtomicReference<ContainerActionEvent.Post> captured = new AtomicReference<>();
            bus.register(ContainerActionEvent.Post.class, 0, false, event -> {
                captured.set(event);
                return Unit.INSTANCE;
            });

            ContainerActionDispatcher.handleContainerInput(bus, 12, slotNum, 0, ContainerInput.PICKUP, player);

            assertNotNull(captured.get());
            assertNull(captured.get().getSlot());
            assertEquals(slotNum, captured.get().getSlotId());
            assertEquals(
                    slotNum == AbstractContainerMenu.SLOT_CLICKED_OUTSIDE ? SlotZone.OUTSIDE : SlotZone.BORDER,
                    captured.get().getZone());
        }
    }

    @Nested
    @DisplayName("dispatchProgrammatic guards and routing")
    class ProgrammaticDispatch {
        @Test
        @DisplayName("routes through AbstractContainerScreenAccessor inside PROGRAMMATIC scope when expected screen is open")
        void routesThroughOpenScreenInProgrammaticScope() {
            StubContainer container = StubContainer.chest(3).put(5, ItemInfoFixtures.itemStack("Target"));
            ChestMenu menu = container.screen().playerInventory(StubContainer.stubPlayerInventory()).containerId(11).carried(ItemStack.EMPTY).build().getMenu();
            Slot targetSlot = menu.getSlot(5);
            AbstractContainerScreen<?> screen = mock(
                    AbstractContainerScreen.class,
                    Mockito.withSettings().extraInterfaces(AbstractContainerScreenAccessor.class));
            when(screen.getMenu()).thenReturn(menu);

            MultiPlayerGameMode gameMode = mock(MultiPlayerGameMode.class);
            LocalPlayer player = mockPlayer(menu);
            Gui gui = mock(Gui.class);
            when(gui.screen()).thenReturn(screen);
            Minecraft client = minecraft.client();
            client.gameMode = gameMode;
            client.player = player;
            MinecraftClientReflection.setClientGui(client, gui);

            AtomicReference<InteractionSource> observedSource = new AtomicReference<>();
            doAnswer(invocation -> {
                observedSource.set(ContainerActionDispatcher.currentSource(InteractionSource.EXTERNAL));
                return null;
            }).when((AbstractContainerScreenAccessor) screen)
                    .bazaarutils$invokeSlotClicked(eq(targetSlot), eq(5), eq(0), eq(ContainerInput.PICKUP));

            ContainerActionDispatcher.dispatchProgrammatic(11, 5, ContainerAction.LEFT);

            assertEquals(InteractionSource.PROGRAMMATIC, observedSource.get());
            verify(gameMode, never()).handleContainerInput(anyInt(), anyInt(), anyInt(), any(), any());
        }

        @Test
        @DisplayName("falls back to MultiPlayerGameMode#handleContainerInput when screen is missing or differs")
        void fallsBackToGameModeWhenScreenMissingOrDifferent() {
            StubContainer container = StubContainer.chest(3);
            ChestMenu menu = container.screen().playerInventory(StubContainer.stubPlayerInventory()).containerId(11).carried(ItemStack.EMPTY).build().getMenu();
            MultiPlayerGameMode gameMode = mock(MultiPlayerGameMode.class);
            LocalPlayer player = mockPlayer(menu);
            Gui gui = mock(Gui.class);
            when(gui.screen()).thenReturn(null);
            Minecraft client = minecraft.client();
            client.gameMode = gameMode;
            client.player = player;
            MinecraftClientReflection.setClientGui(client, gui);

            AtomicReference<InteractionSource> observedSource = new AtomicReference<>();
            doAnswer(invocation -> {
                observedSource.set(ContainerActionDispatcher.currentSource(InteractionSource.EXTERNAL));
                return null;
            }).when(gameMode).handleContainerInput(11, 4, 1, ContainerInput.PICKUP, player);

            ContainerActionDispatcher.dispatchProgrammatic(11, 4, ContainerAction.RIGHT);

            AbstractContainerScreen<?> otherScreen = mock(AbstractContainerScreen.class);
            ChestMenu otherMenu = StubContainer.chest(3).screen().playerInventory(StubContainer.stubPlayerInventory()).containerId(99).carried(ItemStack.EMPTY).build().getMenu();
            when(otherScreen.getMenu()).thenReturn(otherMenu);
            when(gui.screen()).thenReturn(otherScreen);
            ContainerActionDispatcher.dispatchProgrammatic(11, 4, ContainerAction.RIGHT);

            assertEquals(InteractionSource.PROGRAMMATIC, observedSource.get());
            verify(gameMode, times(2)).handleContainerInput(11, 4, 1, ContainerInput.PICKUP, player);
        }

        @Test
        @DisplayName("ignores missing gameMode/player, mismatched containerId, and out-of-bounds slots")
        void ignoresInvalidClientOrSlotBounds() {
            StubContainer container = StubContainer.chest(3);
            ChestMenu menu = container.screen().playerInventory(StubContainer.stubPlayerInventory()).containerId(11).carried(ItemStack.EMPTY).build().getMenu();
            MultiPlayerGameMode gameMode = mock(MultiPlayerGameMode.class);
            LocalPlayer player = mockPlayer(menu);
            Minecraft client = minecraft.client();
            client.gameMode = gameMode;
            client.player = player;
            MinecraftClientReflection.setClientGui(client, mock(Gui.class));

            ContainerActionDispatcher.dispatchProgrammatic(99, 0, ContainerAction.LEFT);
            ContainerActionDispatcher.dispatchProgrammatic(11, -1, ContainerAction.LEFT);
            ContainerActionDispatcher.dispatchProgrammatic(11, menu.slots.size(), ContainerAction.LEFT);

            client.gameMode = null;
            ContainerActionDispatcher.dispatchProgrammatic(11, 0, ContainerAction.LEFT);

            client.gameMode = gameMode;
            client.player = null;
            ContainerActionDispatcher.dispatchProgrammatic(11, 0, ContainerAction.LEFT);

            verifyNoInteractions(gameMode);
        }

        @ParameterizedTest(name = "rejects outside {0}")
        @MethodSource("unsafeOutsideActions")
        @DisplayName("rejects SLOT_CLICKED_OUTSIDE with Swap, QuickCraft, or Raw equivalents")
        void rejectsUnsafeOutsideActions(ContainerAction unsafe) {
            StubContainer container = StubContainer.chest(3);
            ChestMenu menu = container.screen().playerInventory(StubContainer.stubPlayerInventory()).containerId(11).carried(ItemStack.EMPTY).build().getMenu();
            MultiPlayerGameMode gameMode = mock(MultiPlayerGameMode.class);
            Minecraft client = minecraft.client();
            client.gameMode = gameMode;
            client.player = mockPlayer(menu);
            MinecraftClientReflection.setClientGui(client, mock(Gui.class));

            ContainerActionDispatcher.dispatchProgrammatic(11, AbstractContainerMenu.SLOT_CLICKED_OUTSIDE, unsafe);

            verifyNoInteractions(gameMode);
        }

        @Test
        @DisplayName("allows SLOT_CLICKED_OUTSIDE with LEFT or DROP_ONE passing null target slot")
        void allowsSafeOutsideActions() {
            StubContainer container = StubContainer.chest(3);
            ChestMenu menu = container.screen().playerInventory(StubContainer.stubPlayerInventory()).containerId(11).carried(ItemStack.EMPTY).build().getMenu();
            AbstractContainerScreen<?> screen = mock(
                    AbstractContainerScreen.class,
                    Mockito.withSettings().extraInterfaces(AbstractContainerScreenAccessor.class));
            when(screen.getMenu()).thenReturn(menu);

            Gui gui = mock(Gui.class);
            when(gui.screen()).thenReturn(screen);
            Minecraft client = minecraft.client();
            client.gameMode = mock(MultiPlayerGameMode.class);
            client.player = mockPlayer(menu);
            MinecraftClientReflection.setClientGui(client, gui);

            ContainerActionDispatcher.dispatchProgrammatic(
                    11, AbstractContainerMenu.SLOT_CLICKED_OUTSIDE, ContainerAction.LEFT);
            ContainerActionDispatcher.dispatchProgrammatic(
                    11, AbstractContainerMenu.SLOT_CLICKED_OUTSIDE, ContainerAction.DROP_ONE);

            verify((AbstractContainerScreenAccessor) screen).bazaarutils$invokeSlotClicked(
                    isNull(), eq(AbstractContainerMenu.SLOT_CLICKED_OUTSIDE), eq(0), eq(ContainerInput.PICKUP));
            verify((AbstractContainerScreenAccessor) screen).bazaarutils$invokeSlotClicked(
                    isNull(), eq(AbstractContainerMenu.SLOT_CLICKED_OUTSIDE), eq(0), eq(ContainerInput.THROW));
        }

        static Stream<ContainerAction> unsafeOutsideActions() {
            return Stream.of(
                    ContainerAction.SWAP_OFFHAND,
                    new ContainerAction.Swap(new ContainerAction.SwapTarget.Hotbar(0)),
                    new ContainerAction.QuickCraft(ContainerAction.DragPhase.CONTINUE, ContainerAction.DragMode.SPLIT_EVEN),
                    new ContainerAction.Raw(ContainerInput.SWAP, 9),
                    new ContainerAction.Raw(ContainerInput.QUICK_CRAFT, 16));
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static LocalPlayer mockPlayer(AbstractContainerMenu menu) {
        LocalPlayer player = mock(LocalPlayer.class, Mockito.withSettings().stubOnly());
        player.containerMenu = menu;

        return player;
    }
}
