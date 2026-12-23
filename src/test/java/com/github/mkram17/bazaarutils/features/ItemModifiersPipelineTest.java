package com.github.mkram17.bazaarutils.features;

import com.github.mkram17.bazaarutils.events.RegistrationScope;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerActionEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.DoubleRestrictionControl;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.NumericRestrictBy;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.RestrictionControl;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.Result;
import com.github.mkram17.bazaarutils.utils.bazaar.MultiRestrictionHelper;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OrdersPageLayout;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerInteraction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.InteractionSource;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotAddress;
import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemButton;
import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemRef;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ItemModifiersPipelineTest {
    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Test
    void handledRemapPropagatesWithoutCancellingWhileConsumedAndCancelledHalt() {
        SimpleContainer container = new SimpleContainer(27);
        container.setItem(5, nonEmptyStack());
        Slot slot = new Slot(container, 5, 0, 0);
        ScreenContext context = new ScreenContext(mock(AbstractContainerScreen.class), BazaarScreenType.ORDERS_PAGE);

        AtomicReference<ContainerAction> seenBySecond = new AtomicReference<>();
        AbstractItemModifier remapper = modifier((stack, event) -> {
            event.remap(ContainerAction.SHIFT_LEFT);
            return Result.HANDLED;
        });
        AbstractItemModifier observer = modifier((stack, event) -> {
            seenBySecond.set(event.getAction());
            return Result.UNMODIFIED;
        });

        ContainerActionEvent.Pre remapEvent = preEvent(slot, context, ContainerAction.LEFT, false);
        ItemModifiers.dispatchClick(remapEvent, List.of(remapper, observer));
        assertFalse(remapEvent.isCancelled());
        assertEquals(ContainerAction.SHIFT_LEFT, seenBySecond.get());
        assertEquals(ContainerAction.SHIFT_LEFT, remapEvent.getAction());

        AtomicInteger afterConsumed = new AtomicInteger();
        AbstractItemModifier consumer = modifier((stack, event) -> Result.CONSUMED);
        AbstractItemModifier trailing = modifier((stack, event) -> {
            afterConsumed.incrementAndGet();
            return Result.UNMODIFIED;
        });

        ContainerActionEvent.Pre consumedEvent = preEvent(slot, context, ContainerAction.LEFT, false);
        ItemModifiers.dispatchClick(consumedEvent, List.of(consumer, trailing));
        assertTrue(consumedEvent.isCancelled());
        assertEquals(0, afterConsumed.get());

        ContainerActionEvent.Pre cancelledEvent = preEvent(slot, context, ContainerAction.LEFT, false);
        ItemModifiers.dispatchClick(cancelledEvent, List.of(modifier((s, event) -> Result.CANCELLED), trailing));
        assertTrue(cancelledEvent.isCancelled());
        assertEquals(0, afterConsumed.get());
    }

    @Test
    void doubleClickBurstIsSkippedByDispatchClick() {
        SimpleContainer container = new SimpleContainer(27);
        container.setItem(5, nonEmptyStack());
        Slot slot = new Slot(container, 5, 0, 0);
        ScreenContext context = new ScreenContext(mock(AbstractContainerScreen.class), BazaarScreenType.ORDERS_PAGE);

        AtomicInteger calls = new AtomicInteger();
        AbstractItemModifier mod = modifier((s, e) -> {
            calls.incrementAndGet();
            return Result.CONSUMED;
        });

        ContainerActionEvent.Pre burst = preEvent(slot, context, ContainerAction.LEFT, true);
        ItemModifiers.dispatchClick(burst, List.of(mod));
        assertEquals(0, calls.get());
        assertFalse(burst.isCancelled());
    }

    @Test
    void itemButtonEnforcesTopContainerZoneSlotAddressAndIsClickFiltering() {
        SimpleContainer top = new SimpleContainer(27);
        top.setItem(10, nonEmptyStack());
        top.setItem(11, nonEmptyStack());
        Inventory playerInv = mock(Inventory.class);
        ItemStack playerStack = nonEmptyStack();
        when(playerInv.getItem(10)).thenReturn(playerStack);
        when(playerInv.getContainerSize()).thenReturn(36);

        AtomicInteger clicked = new AtomicInteger();
        ItemButton button = new ItemButton() {
            @Override
            public int getSlotIndex() {
                return 10;
            }

            @Override
            public @NotNull SlotAddress getSlotAddress() {
                return SlotAddress.range(10, 11);
            }

            @Override
            public ItemRef getItemRef() {
                return ItemRef.of(new ItemStackTemplate(Items.STONE));
            }

            @Override
            public Result onButtonClicked(@NotNull ContainerAction action) {
                clicked.incrementAndGet();
                return Result.CONSUMED;
            }

            @Override
            public ScreenMatcher<BazaarScreenType> screenConstraints() {
                return BazaarScreenMatcher.any();
            }
        };

        Slot topSlot10 = new Slot(top, 10, 0, 0);
        Slot topSlot11 = new Slot(top, 11, 0, 0);
        Slot playerSlot10 = new Slot(playerInv, 10, 0, 0);

        assertTrue(button.appliesTo(topSlot10.getItem(), topSlot10, null));
        assertTrue(button.appliesTo(topSlot11.getItem(), topSlot11, null));
        assertFalse(button.appliesTo(playerSlot10.getItem(), playerSlot10, null));

        ScreenContext context = new ScreenContext(mock(AbstractContainerScreen.class), BazaarScreenType.BUY_ORDER_AMOUNT);

        for (ContainerAction clickAction : List.of(
                ContainerAction.LEFT,
                ContainerAction.RIGHT,
                ContainerAction.SHIFT_LEFT,
                ContainerAction.SHIFT_RIGHT)) {
            assertEquals(Result.CONSUMED, button.onClick(topSlot10.getItem(), preEvent(topSlot10, context, clickAction, false)));
        }
        assertEquals(4, clicked.get());

        for (ContainerAction nonClick : List.of(
                ContainerAction.SWAP_OFFHAND,
                ContainerAction.DROP_ONE,
                ContainerAction.DROP_STACK,
                new ContainerAction.Swap(new ContainerAction.SwapTarget.Hotbar(2)),
                ContainerAction.CLONE)) {
            assertEquals(Result.CANCELLED, button.onClick(topSlot10.getItem(), preEvent(topSlot10, context, nonClick, false)));
        }
        assertEquals(4, clicked.get());
        assertEquals(Result.CANCELLED, button.onClick(topSlot10.getItem(), preEvent(topSlot10, context, ContainerAction.LEFT, true)));
        assertEquals(4, clicked.get());
    }

    @Test
    void higherPriorityConsumedModifierPreventsRestrictionFromBurningSafetyClick() {
        try (MockedStatic<RegistrationScope> ignoredReg = Mockito.mockStatic(RegistrationScope.class);
             MockedStatic<PlayerChat> ignoredChat = Mockito.mockStatic(PlayerChat.class);
             MockedStatic<ScreenManager> screens = Mockito.mockStatic(ScreenManager.class)) {
            screens.when(ScreenManager::getInstance).thenReturn(mock(ScreenManager.class));

            MultiRestrictionHelper<ItemInfo> restriction = new MultiRestrictionHelper<>("Test coop restriction") {
                @Override
                protected int getClicksOverride() {
                    return 3;
                }

                @Override
                protected String getMessagePrefix() {
                    return "Protected:";
                }

                @Override
                protected List<RestrictionControl<?>> getRestrictors() {
                    return List.of();
                }

                @Override
                protected boolean isActionGated(@NotNull ContainerAction action) {
                    return OrdersPageLayout.ORDER_GRID.acceptsAction(action);
                }

                @Override
                protected Optional<ItemInfo> makeState(ContainerLoadedEvent event) {
                    return Optional.of(new ItemInfo(11, ItemStack.EMPTY));
                }

                @Override
                protected Map<ItemInfo, List<RestrictionControl<?>>> computeRestrictions(@NotNull ItemInfo state) {
                    return Map.of(state, List.of(new DoubleRestrictionControl(NumericRestrictBy.PRICE, 100)));
                }

                @Override
                public boolean isEnabled() {
                    return true;
                }

                @Override
                public ScreenMatcher<BazaarScreenType> screenConstraints() {
                    return BazaarScreenMatcher.any();
                }
            };
            restriction.onContainerLoaded(null);
            assertEquals(Priority.LOW, restriction.getPriority());

            AbstractItemModifier priceChartLike = modifier((stack, event) -> Result.CONSUMED);
            List<AbstractItemModifier> sorted = Stream.of(restriction, priceChartLike)
                    .sorted(Comparator.comparingInt(AbstractItemModifier::getPriority))
                    .toList();
            assertSame(priceChartLike, sorted.getFirst());

            SimpleContainer container = new SimpleContainer(27);
            container.setItem(11, nonEmptyStack());
            Slot slot = new Slot(container, 11, 0, 0);
            ScreenContext context = new ScreenContext(mock(AbstractContainerScreen.class), BazaarScreenType.ORDERS_PAGE);
            ContainerActionEvent.Pre event = preEvent(slot, context, ContainerAction.SHIFT_LEFT, false);

            ItemModifiers.dispatchClick(event, sorted);
            assertTrue(event.isCancelled());
            assertEquals(0, restriction.getClicks(11));
        }
    }

    @Test
    void remapSlotRefreshesTargetForSubsequentModifiersAndOutsideStopsDispatch() {
        SimpleContainer top = new SimpleContainer(27);
        ItemStack topItem = nonEmptyStack();
        top.setItem(0, topItem);

        Inventory inventory = mock(Inventory.class);
        ItemStack hotbarItem = nonEmptyStack();
        when(inventory.getItem(0)).thenReturn(hotbarItem);

        AbstractContainerMenu menu = new AbstractContainerMenu(null, 1) {
            @Override
            public ItemStack quickMoveStack(Player player, int index) {
                return ItemStack.EMPTY;
            }

            @Override
            public boolean stillValid(Player player) {
                return true;
            }
        };
        Slot topSlot = new Slot(top, 0, 0, 0);
        Slot hotbarSlot = new Slot(inventory, 0, 0, 0);
        menu.slots.add(topSlot);
        topSlot.index = 0;
        menu.slots.add(hotbarSlot);
        hotbarSlot.index = 1;

        @SuppressWarnings("unchecked")
        AbstractContainerScreen<AbstractContainerMenu> screen = mock(AbstractContainerScreen.class);
        when(screen.getMenu()).thenReturn(menu);
        ScreenContext context = new ScreenContext(screen, BazaarScreenType.ORDERS_PAGE);

        AtomicReference<Slot> observedSlot = new AtomicReference<>();
        AtomicReference<SlotZone> observedZone = new AtomicReference<>();
        AtomicReference<ItemStack> observedStack = new AtomicReference<>();
        AbstractItemModifier remapToHotbar = modifier((stack, event) -> {
            event.remapSlot(1);
            return Result.HANDLED;
        });
        AbstractItemModifier observer = modifier((stack, event) -> {
            observedSlot.set(event.getSlot());
            observedZone.set(event.getZone());
            observedStack.set(stack);
            return Result.UNMODIFIED;
        });

        ContainerActionEvent.Pre remapEvent = new ContainerActionEvent.Pre(
                screen,
                context,
                ContainerInteraction.of(topSlot, 0, ContainerAction.LEFT, InteractionSource.USER, false));
        ItemModifiers.dispatchClick(remapEvent, List.of(remapToHotbar, observer));
        assertSame(hotbarSlot, observedSlot.get());
        assertEquals(SlotZone.PLAYER_HOTBAR, observedZone.get());
        assertSame(hotbarItem, observedStack.get());

        AtomicInteger afterOutside = new AtomicInteger();
        AbstractItemModifier remapOutside = modifier((stack, event) -> {
            event.remapSlot(AbstractContainerMenu.SLOT_CLICKED_OUTSIDE);
            return Result.HANDLED;
        });
        AbstractItemModifier trailing = modifier((stack, event) -> {
            afterOutside.incrementAndGet();
            return Result.UNMODIFIED;
        });

        ContainerActionEvent.Pre outsideEvent = new ContainerActionEvent.Pre(
                screen,
                context,
                ContainerInteraction.of(topSlot, 0, ContainerAction.LEFT, InteractionSource.USER, false));
        ItemModifiers.dispatchClick(outsideEvent, List.of(remapOutside, trailing));
        assertEquals(0, afterOutside.get());
        assertEquals(SlotZone.OUTSIDE, outsideEvent.getZone());
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static AbstractItemModifier modifier(ClickFn onClick) {
        return new AbstractItemModifier() {
            @Override
            public boolean isEnabled() {
                return true;
            }

            @Override
            public boolean appliesTo(ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) {
                return true;
            }

            @Override
            public Result onClick(@NotNull ItemStack stack, @NotNull ContainerActionEvent.Pre event) {
                return onClick.apply(stack, event);
            }

            @Override
            public ScreenMatcher<BazaarScreenType> screenConstraints() {
                return BazaarScreenMatcher.any();
            }
        };
    }

    private static ContainerActionEvent.Pre preEvent(
            Slot slot,
            ScreenContext context,
            ContainerAction action,
            boolean doubleClickBurst
    ) {
        AbstractContainerScreen<AbstractContainerMenu> screen = mock(AbstractContainerScreen.class);
        return new ContainerActionEvent.Pre(
                screen,
                context,
                ContainerInteraction.of(slot, slot.getContainerSlot(), action, InteractionSource.USER, doubleClickBurst));
    }

    private static ItemStack nonEmptyStack() {
        ItemStack stack = mock(ItemStack.class);
        when(stack.isEmpty()).thenReturn(false);
        return stack;
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    @FunctionalInterface
    private interface ClickFn {
        Result apply(ItemStack stack, ContainerActionEvent.Pre event);
    }
}
