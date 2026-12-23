package com.github.mkram17.bazaarutils.events.minecraft;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenScoped;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerInteraction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.InteractionSource;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import tech.thatgravyboat.skyblockapi.api.events.base.EventBus;
import tech.thatgravyboat.skyblockapi.api.events.base.SkyBlockEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ContainerActionEventPipelineTest {
    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Test
    void preCancelSetsCancelledAndPostReturnsTrue() {
        var screen = mockScreenWithSlots(mock(Container.class), 10);
        Slot slot = screen.getMenu().getSlot(3);
        var pre = new ContainerActionEvent.Pre(
                screen, null, ContainerInteraction.of(slot, 3, ContainerAction.LEFT, InteractionSource.USER, false));

        assertFalse(pre.isCancelled());
        assertFalse(pre.isRemapped());
        assertEquals(InteractionSource.USER, pre.getSource());
        assertTrue(pre.getZone().isTopContainer());
        assertFalse(pre.getZone().isPlayerInventory());
        assertEquals(3, pre.getContainerSlot().getAsInt());

        pre.cancel();
        assertTrue(pre.isCancelled());

        var bus = new EventBus();
        assertFalse(pre.post(bus), "Empty EventBus fast-path returns false");
    }

    @Test
    void preCancelViaBusListenerCancelsEvent() {
        var screen = mockScreenWithSlots(mock(Container.class), 10);
        Slot slot = screen.getMenu().getSlot(2);
        var pre = new ContainerActionEvent.Pre(
                screen, null, ContainerInteraction.of(slot, 2, ContainerAction.LEFT, InteractionSource.USER, false));

        var secondRan = new AtomicBoolean(false);
        var bus = new EventBus();
        bus.register(ContainerActionEvent.Pre.class, 0, false, event -> {
            event.cancel();
            return kotlin.Unit.INSTANCE;
        });
        bus.register(ContainerActionEvent.Pre.class, 10, false, event -> {
            secondRan.set(true);
            return kotlin.Unit.INSTANCE;
        });
        assertTrue(pre.post(bus));
        assertTrue(pre.isCancelled());
        assertFalse(secondRan.get());
    }

    @Test
    void preRemapActionAndTargetAtomicallyUpdatesZoneAndOriginal() {
        Container top = mock(Container.class);
        Inventory inventory = mock(Inventory.class);
        var screen = mockScreenWithTopAndHotbar(top, inventory);
        Slot topSlot = screen.getMenu().getSlot(0);

        var pre = new ContainerActionEvent.Pre(
                screen, null, ContainerInteraction.of(topSlot, 0, ContainerAction.LEFT, InteractionSource.USER, false));

        pre.remap(ContainerAction.SHIFT_LEFT);
        assertTrue(pre.isRemapped());
        assertEquals(ContainerAction.LEFT, pre.getOriginal().action());
        assertEquals(ContainerAction.SHIFT_LEFT, pre.getAction());

        pre.remapSlot(1);
        assertEquals(0, pre.toItemInfo().orElseThrow().slotIndex());
        assertEquals(1, pre.getSlotId());
        assertEquals(0, pre.getOriginal().slotId());
        assertSame(screen.getMenu().getSlot(1), pre.getSlot());
        assertEquals(SlotZone.PLAYER_HOTBAR, pre.getZone());
        assertTrue(pre.getZone().isPlayerInventory());

        pre.remap(AbstractContainerMenu.SLOT_CLICKED_OUTSIDE, ContainerAction.DROP_ONE);
        assertNull(pre.getSlot());
        assertEquals(AbstractContainerMenu.SLOT_CLICKED_OUTSIDE, pre.getSlotId());
        assertEquals(SlotZone.OUTSIDE, pre.getZone());
        assertEquals(ContainerAction.DROP_ONE, pre.getAction());
        assertTrue(pre.getContainerSlot().isEmpty());
        assertTrue(pre.getItem().isEmpty());
        assertTrue(pre.toItemInfo().isEmpty());
    }

    @Test
    void postIsNotCancellableAndBothEventsImplementScreenScoped() {
        assertFalse(SkyBlockEvent.Cancellable.class.isAssignableFrom(ContainerActionEvent.Post.class));
        assertTrue(SkyBlockEvent.Cancellable.class.isAssignableFrom(ContainerActionEvent.Pre.class));
        assertTrue(ScreenScoped.class.isAssignableFrom(ContainerActionEvent.class));
        assertTrue(ScreenScoped.class.isAssignableFrom(ContainerLoadedEvent.class));
    }

    @Test
    void dispatcherIsolatesNestedScopesAndCleansUpOnException() {
        assertEquals(InteractionSource.EXTERNAL, ContainerActionDispatcher.currentSource(InteractionSource.EXTERNAL));
        assertFalse(ContainerActionDispatcher.isInDoubleClickBurst());

        AtomicBoolean innerChecked = new AtomicBoolean(false);
        ContainerActionDispatcher.withScope(InteractionSource.USER, true, () -> {
            assertEquals(InteractionSource.USER, ContainerActionDispatcher.currentSource(InteractionSource.EXTERNAL));
            assertTrue(ContainerActionDispatcher.isInDoubleClickBurst());

            assertThrows(IllegalStateException.class, () ->
                    ContainerActionDispatcher.withScope(InteractionSource.PROGRAMMATIC, true, () -> {
                        assertEquals(InteractionSource.PROGRAMMATIC, ContainerActionDispatcher.currentSource(InteractionSource.EXTERNAL));
                        assertTrue(ContainerActionDispatcher.isInDoubleClickBurst());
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
    void handleScreenClickCancellationSuppressesProceedAndPost() {
        var screen = mockScreenWithSlots(mock(Container.class), 10);
        Slot slot = screen.getMenu().getSlot(2);
        Player player = mock(Player.class);
        player.containerMenu = screen.getMenu();

        EventBus testBus = new EventBus();
        AtomicBoolean proceeded = new AtomicBoolean(false);
        List<ContainerActionEvent.Post> posts = new ArrayList<>();
        testBus.register(ContainerActionEvent.Pre.class, 0, false, event -> {
            event.cancel();
            return kotlin.Unit.INSTANCE;
        });
        testBus.register(ContainerActionEvent.Post.class, 0, false, event -> {
            posts.add(event);
            return kotlin.Unit.INSTANCE;
        });

        try (MockedStatic<ScreenManager> screens = Mockito.mockStatic(ScreenManager.class)) {
            screens.when(ScreenManager::getInstance).thenReturn(mock(ScreenManager.class));

            ContainerActionDispatcher.handleScreenClick(
                    testBus, screen, slot, 2, 0, ContainerInput.PICKUP, interaction -> {
                        proceeded.set(true);
                        ContainerActionDispatcher.handleContainerInput(
                                testBus,
                                screen.getMenu().containerId,
                                interaction.slotId(),
                                interaction.action().buttonNum(),
                                interaction.action().containerInput(),
                                player);
                    });
        }

        assertFalse(proceeded.get());
        assertTrue(posts.isEmpty());
    }

    @Test
    void handleScreenClickRemapPropagatesToProceedAndPostAndPreservesUserSource() {
        Container top = mock(Container.class);
        Inventory inventory = mock(Inventory.class);
        var screen = mockScreenWithTopAndHotbar(top, inventory);
        Slot topSlot = screen.getMenu().getSlot(0);
        Player player = mock(Player.class);
        player.containerMenu = screen.getMenu();

        EventBus testBus = new EventBus();
        AtomicReference<ContainerInteraction> seenProceed = new AtomicReference<>();
        AtomicReference<ContainerActionEvent.Post> seenPost = new AtomicReference<>();
        testBus.register(ContainerActionEvent.Pre.class, 0, false, event -> {
            event.remap(1, ContainerAction.SHIFT_LEFT);
            return kotlin.Unit.INSTANCE;
        });
        testBus.register(ContainerActionEvent.Post.class, 0, false, event -> {
            seenPost.set(event);
            return kotlin.Unit.INSTANCE;
        });

        try (MockedStatic<ScreenManager> screens = Mockito.mockStatic(ScreenManager.class)) {
            screens.when(ScreenManager::getInstance).thenReturn(mock(ScreenManager.class));

            ContainerActionDispatcher.handleScreenClick(
                    testBus, screen, topSlot, 0, 0, ContainerInput.PICKUP, interaction -> {
                        seenProceed.set(interaction);
                        ContainerActionDispatcher.handleContainerInput(
                                testBus,
                                screen.getMenu().containerId,
                                interaction.slotId(),
                                interaction.action().buttonNum(),
                                interaction.action().containerInput(),
                                player);
                    });
        }

        assertNotNull(seenProceed.get());
        assertEquals(1, seenProceed.get().slotId());
        assertEquals(SlotZone.PLAYER_HOTBAR, seenProceed.get().zone());
        assertEquals(ContainerAction.SHIFT_LEFT, seenProceed.get().action());

        assertNotNull(seenPost.get());
        assertEquals(1, seenPost.get().getSlotId());
        assertEquals(SlotZone.PLAYER_HOTBAR, seenPost.get().getZone());
        assertEquals(ContainerAction.SHIFT_LEFT, seenPost.get().getAction());
        assertEquals(InteractionSource.USER, seenPost.get().getSource());
        assertFalse(seenPost.get().isDoubleClickBurst());
    }

    @Test
    void handleContainerInputDefaultsToExternalAndDoubleClickBurstPropagates() {
        var screen = mockScreenWithSlots(mock(Container.class), 10);
        Slot slot = screen.getMenu().getSlot(4);
        Player player = mock(Player.class);
        player.containerMenu = screen.getMenu();

        EventBus testBus = new EventBus();
        List<ContainerActionEvent.Pre> pres = new ArrayList<>();
        List<ContainerActionEvent.Post> posts = new ArrayList<>();
        testBus.register(ContainerActionEvent.Pre.class, 0, false, event -> {
            pres.add(event);
            return kotlin.Unit.INSTANCE;
        });
        testBus.register(ContainerActionEvent.Post.class, 0, false, event -> {
            posts.add(event);
            return kotlin.Unit.INSTANCE;
        });

        try (MockedStatic<ScreenManager> screens = Mockito.mockStatic(ScreenManager.class)) {
            screens.when(ScreenManager::getInstance).thenReturn(mock(ScreenManager.class));

            ContainerActionDispatcher.handleContainerInput(
                    testBus, screen.getMenu().containerId, 4, 0, ContainerInput.PICKUP, player);

            ContainerActionDispatcher.inDoubleClickBurst(() ->
                    ContainerActionDispatcher.handleScreenClick(
                            testBus, screen, slot, 4, 0, ContainerInput.QUICK_MOVE, interaction ->
                                    ContainerActionDispatcher.handleContainerInput(
                                            testBus,
                                            screen.getMenu().containerId,
                                            interaction.slotId(),
                                            interaction.action().buttonNum(),
                                            interaction.action().containerInput(),
                                            player)));
        }

        assertEquals(2, posts.size());
        assertEquals(InteractionSource.EXTERNAL, posts.get(0).getSource());
        assertFalse(posts.get(0).isDoubleClickBurst());

        assertEquals(1, pres.size());
        assertEquals(InteractionSource.USER, pres.get(0).getSource());
        assertTrue(pres.get(0).isDoubleClickBurst());

        assertEquals(InteractionSource.USER, posts.get(1).getSource());
        assertTrue(posts.get(1).isDoubleClickBurst());
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    private static AbstractContainerScreen<?> mockScreenWithSlots(Container container, int count) {
        FakeMenu menu = new FakeMenu();
        for (int i = 0; i < count; i++) {
            menu.add(new Slot(container, i, 0, 0));
        }

        AbstractContainerScreen<AbstractContainerMenu> screen = mock(AbstractContainerScreen.class);
        when(screen.getMenu()).thenReturn(menu);
        return screen;
    }

    @SuppressWarnings("unchecked")
    private static AbstractContainerScreen<?> mockScreenWithTopAndHotbar(Container top, Inventory inv) {
        FakeMenu menu = new FakeMenu();
        menu.add(new Slot(top, 0, 0, 0));
        menu.add(new Slot(inv, 0, 0, 0));

        AbstractContainerScreen<AbstractContainerMenu> screen = mock(AbstractContainerScreen.class);
        when(screen.getMenu()).thenReturn(menu);
        return screen;
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private static final class FakeMenu extends AbstractContainerMenu {
        FakeMenu() {
            super(null, 1);
        }

        void add(Slot slot) {
            addSlot(slot);
        }

        @Override
        public ItemStack quickMoveStack(Player player, int index) {
            return ItemStack.EMPTY;
        }

        @Override
        public boolean stillValid(Player player) {
            return true;
        }
    }
}
