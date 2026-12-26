package com.github.mkram17.bazaarutils.testsupport.utils.minecraft;

import com.github.mkram17.bazaarutils.events.minecraft.ContainerActionEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerInteraction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.InteractionSource;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotSpec;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.NonNullList;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;

/**
 * Real in-memory {@link SimpleContainer}-backed container fixture for GUI and capture tests.
 *
 * <p>Resolves {@link SlotSpec} positions directly from their {@code SlotAddress} against this
 * container's size.
 */
public final class StubContainer extends SimpleContainer {
    public static final int PLAYER_INVENTORY_SIZE = 36;

    private static final int CHEST_COLUMNS = 9;

    public StubContainer(int size) {
        super(size);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public static @NotNull StubContainer chest(int rows) {
        return new StubContainer(rows * CHEST_COLUMNS);
    }

    public static @NotNull StubContainer ofSize(int size) {
        return new StubContainer(size);
    }

    public @NotNull StubContainer put(int slotIndex, @NotNull ItemStack stack) {
        setItem(slotIndex, stack);
        return this;
    }

    public int put(@NotNull SlotSpec spec, @NotNull ItemStack stack) {
        int slotIndex = resolveSlotIndex(spec);
        setItem(slotIndex, stack);
        return slotIndex;
    }

    public @NotNull StubContainer withSlot(@NotNull SlotSpec spec, @NotNull ItemStack stack) {
        put(spec, stack);
        return this;
    }

    public int resolveSlotIndex(@NotNull SlotSpec spec) {
        int size = getContainerSize();
        for (int i = 0; i < size; i++) {
            if (spec.address().contains(i, size)) {
                return i;
            }
        }
        throw new IllegalStateException(
                "SlotSpec " + spec.name() + " did not match any slot in container of size " + size);
    }

    public @NotNull ScreenBuilder screen() {
        return new ScreenBuilder(this);
    }

    public @NotNull ContainerScreen asContainerScreen() {
        return screen().build();
    }

    public @NotNull ContainerScreen asContainerScreen(@NotNull Inventory playerInventory) {
        return screen().playerInventory(playerInventory).build();
    }

    public static @NotNull InventoryScreen asInventoryScreen(@NotNull Inventory playerInventory) {
        InventoryMenu menu = Mockito.mock(InventoryMenu.class, Mockito.withSettings().stubOnly());
        NonNullList<Slot> slots = NonNullList.create();
        for (int i = 0; i < PLAYER_INVENTORY_SIZE; i++) {
            Slot slot = new Slot(playerInventory, i, 0, 0);
            slot.index = i;
            slots.add(slot);
        }
        MinecraftClientReflection.setMenuSlots(menu, slots);

        InventoryScreen screen = Mockito.mock(InventoryScreen.class, Mockito.withSettings().stubOnly());
        Mockito.when(screen.getMenu()).thenReturn(menu);
        return screen;
    }

    public static @NotNull Slot inventorySlot(@NotNull InventoryScreen screen, int playerSlotIndex) {
        return screen.getMenu().slots.stream()
                .filter(slot -> slot.container instanceof Inventory && slot.getContainerSlot() == playerSlotIndex)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No inventory slot at index " + playerSlotIndex));
    }

    public static @NotNull Inventory stubPlayerInventory() {
        SimpleContainer backing = new SimpleContainer(PLAYER_INVENTORY_SIZE);
        Inventory inventory = Mockito.mock(Inventory.class, Mockito.withSettings().stubOnly());
        Mockito.when(inventory.getContainerSize()).thenAnswer(invocation -> backing.getContainerSize());
        Mockito.when(inventory.getItem(Mockito.anyInt()))
                .thenAnswer(invocation -> backing.getItem(invocation.getArgument(0, Integer.class)));
        Mockito.doAnswer(invocation -> {
            backing.setItem(invocation.getArgument(0, Integer.class), invocation.getArgument(1, ItemStack.class));
            return null;
        }).when(inventory).setItem(Mockito.anyInt(), Mockito.any(ItemStack.class));
        Mockito.when(inventory.getNonEquipmentItems()).thenAnswer(invocation -> backing.getItems());
        return inventory;
    }

    public static @NotNull Inventory stubPlayerInventory(int slotIndex, @NotNull ItemStack stack) {
        Inventory inventory = stubPlayerInventory();
        inventory.setItem(slotIndex, stack);
        return inventory;
    }

    public @NotNull Slot slot(@NotNull ContainerScreen screen, int containerSlotIndex) {
        return screen.getMenu().slots.stream()
                .filter(slot -> !(slot.container instanceof Inventory) && slot.getContainerSlot() == containerSlotIndex)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No container slot at index " + containerSlotIndex));
    }

    public @NotNull Slot playerSlot(@NotNull ContainerScreen screen, int playerSlotIndex) {
        return screen.getMenu().slots.stream()
                .filter(slot -> slot.container instanceof Inventory && slot.getContainerSlot() == playerSlotIndex)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No player inventory slot at index " + playerSlotIndex));
    }

    public @NotNull ContainerLoadedEvent loadedEvent(
            @NotNull ContainerScreen screen,
            @Nullable ScreenType type,
            @NotNull String title
    ) {
        List<Slot> containerSlots = new ArrayList<>();
        List<Slot> playerSlots = new ArrayList<>();
        for (Slot slot : screen.getMenu().slots) {
            if (slot.container instanceof Inventory) {
                playerSlots.add(slot);
            } else {
                containerSlots.add(slot);
            }
        }
        return new ContainerLoadedEvent(screen, type, this, Component.literal(title), containerSlots, playerSlots);
    }

    public @NotNull ActionBuilder action(@NotNull Slot slot) {
        return new ActionBuilder(slot, slot.index, SlotZone.of(slot, slot.index));
    }

    public @NotNull ActionBuilder action(int slotIndex) {
        return actionOn(this, slotIndex);
    }

    public static @NotNull ActionBuilder actionOn(@NotNull Container backingContainer, int slotIndex) {
        Slot slot = new Slot(backingContainer, slotIndex, 0, 0);
        slot.index = slotIndex;
        return new ActionBuilder(slot, slot.index, SlotZone.of(slot, slot.index));
    }

    public static @NotNull ActionBuilder outsideAction() {
        return new ActionBuilder(null, AbstractContainerMenu.SLOT_CLICKED_OUTSIDE, SlotZone.OUTSIDE);
    }

    public @NotNull ContainerActionEvent.Pre preClick(
            @NotNull AbstractContainerScreen<?> screen,
            @Nullable ScreenContext context,
            @NotNull Slot slot
    ) {
        return action(slot).screen(screen).context(context).pre();
    }

    public @NotNull ContainerActionEvent.Post postClick(
            @Nullable ScreenContext context,
            @NotNull Slot slot
    ) {
        return action(slot).context(context).post();
    }

    public @NotNull ContainerActionEvent.Post postClick(
            @Nullable ScreenContext context,
            int slotIndex
    ) {
        return action(slotIndex).context(context).post();
    }

    public @NotNull ContainerActionEvent.Post postClick(
            @Nullable ScreenContext context,
            int slotIndex,
            @NotNull ContainerAction action,
            boolean doubleClickBurst
    ) {
        return action(slotIndex).context(context).click(action).doubleClickBurst(doubleClickBurst).post();
    }

    public @NotNull ContainerActionEvent.Post postAction(
            @Nullable ScreenContext context,
            @NotNull Slot slot,
            @NotNull ContainerAction action,
            boolean doubleClickBurst
    ) {
        return action(slot).context(context).click(action).doubleClickBurst(doubleClickBurst).post();
    }

    public static @NotNull ContainerActionEvent.Pre preOutside(
            @NotNull AbstractContainerScreen<?> screen,
            @Nullable ScreenContext context,
            @NotNull ContainerAction action,
            boolean doubleClickBurst
    ) {
        return outsideAction().screen(screen).context(context).click(action).doubleClickBurst(doubleClickBurst).pre();
    }

    public static @NotNull ContainerActionEvent.Post postOutside(
            @Nullable ScreenContext context,
            @NotNull ContainerAction action,
            boolean doubleClickBurst
    ) {
        return outsideAction().context(context).click(action).doubleClickBurst(doubleClickBurst).post();
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private @NotNull ContainerScreen createContainerScreen(
            @Nullable Inventory playerInventory,
            int containerId,
            @NotNull ItemStack carried
    ) {
        ChestMenu menu = Mockito.mock(ChestMenu.class, Mockito.withSettings().stubOnly());
        Mockito.when(menu.getContainer()).thenReturn(this);
        Mockito.when(menu.getCarried()).thenReturn(carried);

        NonNullList<Slot> slots = NonNullList.create();
        int containerSize = getContainerSize();
        for (int i = 0; i < containerSize; i++) {
            Slot slot = new Slot(this, i, 0, 0);
            slot.index = i;
            slots.add(slot);
        }
        if (playerInventory != null) {
            // Match vanilla ChestMenu ordering: main inventory (9..35) first, then hotbar (0..8).
            for (int row = 0; row < 27; row++) {
                Slot slot = new Slot(playerInventory, 9 + row, 0, 0);
                slot.index = containerSize + row;
                slots.add(slot);
            }
            for (int hotbar = 0; hotbar < 9; hotbar++) {
                Slot slot = new Slot(playerInventory, hotbar, 0, 0);
                slot.index = containerSize + 27 + hotbar;
                slots.add(slot);
            }
        }
        MinecraftClientReflection.setMenuSlots(menu, slots);
        MinecraftClientReflection.setMenuContainerId(menu, containerId);
        Mockito.when(menu.getSlot(Mockito.anyInt()))
                .thenAnswer(invocation -> slots.get(invocation.getArgument(0, Integer.class)));

        ContainerScreen screen = Mockito.mock(ContainerScreen.class, Mockito.withSettings().stubOnly());
        Mockito.when(screen.getMenu()).thenReturn(menu);
        return screen;
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    /** Fluent builder for mocked {@link ContainerScreen} instances backed by this container. */
    public static final class ScreenBuilder {
        private final StubContainer container;

        private @Nullable Inventory playerInventory;
        private int containerId = 1;
        private @NotNull ItemStack carried = ItemStack.EMPTY;

        private ScreenBuilder(@NotNull StubContainer container) {
            this.container = container;
        }

        public @NotNull ScreenBuilder playerInventory(@Nullable Inventory playerInventory) {
            this.playerInventory = playerInventory;
            return this;
        }

        public @NotNull ScreenBuilder containerId(int containerId) {
            this.containerId = containerId;
            return this;
        }

        public @NotNull ScreenBuilder carried(@NotNull ItemStack carried) {
            this.carried = carried;
            return this;
        }

        public @NotNull ContainerScreen build() {
            return container.createContainerScreen(playerInventory, containerId, carried);
        }
    }

    /** Fluent builder for {@link ContainerActionEvent.Pre} and {@link ContainerActionEvent.Post}. */
    public static final class ActionBuilder {
        private final @Nullable Slot slot;
        private final int slotIndex;
        private final @NotNull SlotZone zone;

        private @Nullable AbstractContainerScreen<?> screen;
        private @Nullable ScreenContext context;
        private @NotNull ContainerAction action = ContainerAction.LEFT;
        private @NotNull InteractionSource source = InteractionSource.USER;
        private boolean doubleClickBurst;

        private ActionBuilder(@Nullable Slot slot, int slotIndex, @NotNull SlotZone zone) {
            this.slot = slot;
            this.slotIndex = slotIndex;
            this.zone = zone;
        }

        public @NotNull ActionBuilder screen(@NotNull AbstractContainerScreen<?> screen) {
            this.screen = screen;
            return this;
        }

        public @NotNull ActionBuilder context(@Nullable ScreenContext context) {
            this.context = context;
            return this;
        }

        public @NotNull ActionBuilder click(@NotNull ContainerAction action) {
            this.action = action;
            return this;
        }

        public @NotNull ActionBuilder leftClick() {
            return click(ContainerAction.LEFT);
        }

        public @NotNull ActionBuilder rightClick() {
            return click(ContainerAction.RIGHT);
        }

        public @NotNull ActionBuilder shiftClick() {
            return click(ContainerAction.SHIFT_LEFT);
        }

        public @NotNull ActionBuilder source(@NotNull InteractionSource source) {
            this.source = source;
            return this;
        }

        public @NotNull ActionBuilder doubleClickBurst() {
            this.doubleClickBurst = true;
            return this;
        }

        public @NotNull ActionBuilder doubleClickBurst(boolean doubleClickBurst) {
            this.doubleClickBurst = doubleClickBurst;
            return this;
        }

        public @NotNull ContainerActionEvent.Pre pre() {
            if (screen == null) {
                throw new IllegalStateException("screen(...) is required for ContainerActionEvent.Pre");
            }
            return new ContainerActionEvent.Pre(screen, context, interaction());
        }

        public @NotNull ContainerActionEvent.Post post() {
            return new ContainerActionEvent.Post(context, interaction());
        }

        private @NotNull ContainerInteraction interaction() {
            return new ContainerInteraction(slot, slotIndex, zone, action, source, doubleClickBurst);
        }
    }
}
