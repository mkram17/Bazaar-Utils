package com.github.mkram17.bazaarutils.events.minecraft;

import com.github.mkram17.bazaarutils.mixin.AccessorAbstractContainerScreen;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientReflection;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenScoped;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerInteraction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.InteractionSource;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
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
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import tech.thatgravyboat.skyblockapi.api.events.base.EventBus;
import tech.thatgravyboat.skyblockapi.api.events.base.SkyBlockEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

@Tag("unit")
@DisplayName("ContainerActionEvent & ContainerActionDispatcher")
class ContainerActionEventPipelineTest {
    @RegisterExtension
    final BazaarScreenFixture screenFixture = BazaarScreenFixture.extension();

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
        @DisplayName("enforces cancellability and ScreenScoped hierarchy invariants")
        void enforcesTypeContracts() {
            assertTrue(SkyBlockEvent.Cancellable.class.isAssignableFrom(ContainerActionEvent.Pre.class));
            assertFalse(SkyBlockEvent.Cancellable.class.isAssignableFrom(ContainerActionEvent.Post.class));
            assertTrue(ScreenScoped.class.isAssignableFrom(ContainerActionEvent.class));
            assertTrue(ScreenScoped.class.isAssignableFrom(ContainerLoadedEvent.class));
        }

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
    }

    @Nested
    @DisplayName("handleContainerInput guards")
    class HandleContainerInputGuards {
        @Test
        @DisplayName("ignores null player, null containerMenu, and mismatched containerId")
        void ignoresInvalidMenuState() {
            StubContainer container = StubContainer.chest(3);
            ContainerScreen screen = container.screen().playerInventory(StubContainer.stubPlayerInventory()).containerId(12).carried(ItemStack.EMPTY).build();
            LocalPlayer nullMenuPlayer = mockPlayer(null);
            LocalPlayer livePlayer = mockPlayer(screen.getMenu());

            EventBus bus = new EventBus();
            List<ContainerActionEvent.Post> posts = new ArrayList<>();
            bus.register(ContainerActionEvent.Post.class, 0, false, event -> {
                posts.add(event);
                return Unit.INSTANCE;
            });

            ContainerActionDispatcher.handleContainerInput(bus, 12, 0, 0, ContainerInput.PICKUP, null);
            ContainerActionDispatcher.handleContainerInput(bus, 12, 0, 0, ContainerInput.PICKUP, nullMenuPlayer);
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
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("dispatchProgrammatic guards and routing")
    class ProgrammaticDispatch {
        @Test
        @DisplayName("routes through AccessorAbstractContainerScreen inside PROGRAMMATIC scope when expected screen is open")
        void routesThroughOpenScreenInProgrammaticScope() {
            StubContainer container = StubContainer.chest(3).put(5, ItemInfoFixtures.itemStack("Target"));
            ChestMenu menu = container.screen().playerInventory(StubContainer.stubPlayerInventory()).containerId(11).carried(ItemStack.EMPTY).build().getMenu();
            Slot targetSlot = menu.getSlot(5);
            AbstractContainerScreen<?> screen = mock(
                    AbstractContainerScreen.class,
                    Mockito.withSettings().extraInterfaces(AccessorAbstractContainerScreen.class));
            when(screen.getMenu()).thenReturn(menu);

            MultiPlayerGameMode gameMode = mock(MultiPlayerGameMode.class);
            LocalPlayer player = mockPlayer(menu);
            Gui gui = mock(Gui.class);
            when(gui.screen()).thenReturn(screen);
            Minecraft client = mock(Minecraft.class);
            client.gameMode = gameMode;
            client.player = player;
            MinecraftClientReflection.setClientGui(client, gui);

            AtomicReference<InteractionSource> observedSource = new AtomicReference<>();
            doAnswer(invocation -> {
                observedSource.set(ContainerActionDispatcher.currentSource(InteractionSource.EXTERNAL));
                return null;
            }).when((AccessorAbstractContainerScreen) screen)
                    .bazaarutils$invokeSlotClicked(eq(targetSlot), eq(5), eq(0), eq(ContainerInput.PICKUP));

            try (MockedStatic<Minecraft> minecraft = Mockito.mockStatic(Minecraft.class)) {
                minecraft.when(Minecraft::getInstance).thenReturn(client);
                ContainerActionDispatcher.dispatchProgrammatic(11, 5, ContainerAction.LEFT);
            }

            assertEquals(InteractionSource.PROGRAMMATIC, observedSource.get());
            verify(gameMode, never()).handleContainerInput(anyInt(), anyInt(), anyInt(), any(), any());
        }

        @Test
        @DisplayName("falls back to MultiPlayerGameMode#handleContainerInput when screen differs or gui is null")
        void fallsBackToGameModeWhenScreenMissingOrDifferent() {
            StubContainer container = StubContainer.chest(3);
            ChestMenu menu = container.screen().playerInventory(StubContainer.stubPlayerInventory()).containerId(11).carried(ItemStack.EMPTY).build().getMenu();
            MultiPlayerGameMode gameMode = mock(MultiPlayerGameMode.class);
            LocalPlayer player = mockPlayer(menu);
            Gui gui = mock(Gui.class);
            when(gui.screen()).thenReturn(null);
            Minecraft client = mock(Minecraft.class);
            client.gameMode = gameMode;
            client.player = player;
            MinecraftClientReflection.setClientGui(client, gui);

            AtomicReference<InteractionSource> observedSource = new AtomicReference<>();
            doAnswer(invocation -> {
                observedSource.set(ContainerActionDispatcher.currentSource(InteractionSource.EXTERNAL));
                return null;
            }).when(gameMode).handleContainerInput(11, 4, 1, ContainerInput.PICKUP, player);

            try (MockedStatic<Minecraft> minecraft = Mockito.mockStatic(Minecraft.class)) {
                minecraft.when(Minecraft::getInstance).thenReturn(client);
                ContainerActionDispatcher.dispatchProgrammatic(11, 4, ContainerAction.RIGHT);

                MinecraftClientReflection.setClientGui(client, null);
                ContainerActionDispatcher.dispatchProgrammatic(11, 4, ContainerAction.RIGHT);
            }

            assertEquals(InteractionSource.PROGRAMMATIC, observedSource.get());
            verify(gameMode, times(2)).handleContainerInput(11, 4, 1, ContainerInput.PICKUP, player);
        }

        @Test
        @DisplayName("ignores null client, missing gameMode/player/menu, mismatched containerId, and out-of-bounds slots")
        void ignoresInvalidClientOrSlotBounds() {
            StubContainer container = StubContainer.chest(3);
            ChestMenu menu = container.screen().playerInventory(StubContainer.stubPlayerInventory()).containerId(11).carried(ItemStack.EMPTY).build().getMenu();
            MultiPlayerGameMode gameMode = mock(MultiPlayerGameMode.class);
            LocalPlayer player = mockPlayer(menu);
            Minecraft client = mock(Minecraft.class);
            client.gameMode = gameMode;
            client.player = player;
            MinecraftClientReflection.setClientGui(client, mock(Gui.class));

            try (MockedStatic<Minecraft> minecraft = Mockito.mockStatic(Minecraft.class)) {
                minecraft.when(Minecraft::getInstance).thenReturn(null);
                ContainerActionDispatcher.dispatchProgrammatic(11, 0, ContainerAction.LEFT);

                minecraft.when(Minecraft::getInstance).thenReturn(client);
                ContainerActionDispatcher.dispatchProgrammatic(99, 0, ContainerAction.LEFT);
                ContainerActionDispatcher.dispatchProgrammatic(11, -1, ContainerAction.LEFT);
                ContainerActionDispatcher.dispatchProgrammatic(11, menu.slots.size(), ContainerAction.LEFT);

                client.gameMode = null;
                ContainerActionDispatcher.dispatchProgrammatic(11, 0, ContainerAction.LEFT);

                client.gameMode = gameMode;
                client.player = null;
                ContainerActionDispatcher.dispatchProgrammatic(11, 0, ContainerAction.LEFT);
            }

            verifyNoInteractions(gameMode);
        }

        @ParameterizedTest(name = "rejects outside {0}")
        @MethodSource("unsafeOutsideActions")
        @DisplayName("rejects SLOT_CLICKED_OUTSIDE with Swap, QuickCraft, or Raw equivalents")
        void rejectsUnsafeOutsideActions(ContainerAction unsafe) {
            StubContainer container = StubContainer.chest(3);
            ChestMenu menu = container.screen().playerInventory(StubContainer.stubPlayerInventory()).containerId(11).carried(ItemStack.EMPTY).build().getMenu();
            MultiPlayerGameMode gameMode = mock(MultiPlayerGameMode.class);
            Minecraft client = mock(Minecraft.class);
            client.gameMode = gameMode;
            client.player = mockPlayer(menu);
            MinecraftClientReflection.setClientGui(client, mock(Gui.class));

            try (MockedStatic<Minecraft> minecraft = Mockito.mockStatic(Minecraft.class)) {
                minecraft.when(Minecraft::getInstance).thenReturn(client);
                ContainerActionDispatcher.dispatchProgrammatic(11, AbstractContainerMenu.SLOT_CLICKED_OUTSIDE, unsafe);
            }

            verifyNoInteractions(gameMode);
        }

        @Test
        @DisplayName("allows SLOT_CLICKED_OUTSIDE with LEFT or DROP_ONE passing null target slot")
        void allowsSafeOutsideActions() {
            StubContainer container = StubContainer.chest(3);
            ChestMenu menu = container.screen().playerInventory(StubContainer.stubPlayerInventory()).containerId(11).carried(ItemStack.EMPTY).build().getMenu();
            AbstractContainerScreen<?> screen = mock(
                    AbstractContainerScreen.class,
                    Mockito.withSettings().extraInterfaces(AccessorAbstractContainerScreen.class));
            when(screen.getMenu()).thenReturn(menu);

            Gui gui = mock(Gui.class);
            when(gui.screen()).thenReturn(screen);
            Minecraft client = mock(Minecraft.class);
            client.gameMode = mock(MultiPlayerGameMode.class);
            client.player = mockPlayer(menu);
            MinecraftClientReflection.setClientGui(client, gui);

            try (MockedStatic<Minecraft> minecraft = Mockito.mockStatic(Minecraft.class)) {
                minecraft.when(Minecraft::getInstance).thenReturn(client);
                ContainerActionDispatcher.dispatchProgrammatic(
                        11, AbstractContainerMenu.SLOT_CLICKED_OUTSIDE, ContainerAction.LEFT);
                ContainerActionDispatcher.dispatchProgrammatic(
                        11, AbstractContainerMenu.SLOT_CLICKED_OUTSIDE, ContainerAction.DROP_ONE);
            }

            verify((AccessorAbstractContainerScreen) screen).bazaarutils$invokeSlotClicked(
                    isNull(), eq(AbstractContainerMenu.SLOT_CLICKED_OUTSIDE), eq(0), eq(ContainerInput.PICKUP));
            verify((AccessorAbstractContainerScreen) screen).bazaarutils$invokeSlotClicked(
                    isNull(), eq(AbstractContainerMenu.SLOT_CLICKED_OUTSIDE), eq(0), eq(ContainerInput.THROW));
        }

        Stream<ContainerAction> unsafeOutsideActions() {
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
