package com.github.mkram17.bazaarutils.utils.minecraft.item;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.features.ItemModifiersFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.ItemsRepoFixture;
import com.github.mkram17.bazaarutils.utils.Result;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotAddress;
import com.github.mkram17.bazaarutils.utils.minecraft.item.groups.StateItemGroup;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ModifyIndicator;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.AudioSource;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("ItemButton")
class ItemButtonTest {
    @RegisterExtension
    final ItemsRepoFixture itemsRepo = ItemsRepoFixture.extension();

    @RegisterExtension
    final ItemModifiersFixture itemModifiers = ItemModifiersFixture.extension();

    @RegisterExtension
    final BazaarScreenFixture screenFixture = BazaarScreenFixture.extension();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Slot targeting, metadata, and SlotAddress")
    class TargetingAndSlotAddress {
        @Test
        @DisplayName("enforces TOP_CONTAINER zone, default/custom SlotAddress, and button metadata")
        void enforcesTopContainerAndSlotAddress() {
            ItemStack item = ItemInfoFixtures.itemStack("Button");
            Inventory playerInv = StubContainer.stubPlayerInventory(10, item);
            StubContainer container = StubContainer.chest(3).put(10, item).put(11, item).put(12, item);
            ContainerScreen screen = container.asContainerScreen(playerInv);

            TestButton fixed = new TestButton(10, SlotAddress.fixed(10), ItemRef.of(new ItemStackTemplate(Items.STONE)));
            TestButton range = new TestButton(10, SlotAddress.range(10, 11), ItemRef.of(new ItemStackTemplate(Items.STONE)));

            assertTrue(fixed.isEnabled());
            assertEquals(EnumSet.of(SlotZone.TOP_CONTAINER), fixed.getSlotZones());
            assertEquals(ModifyIndicator.IndicatorPlacement.NAME_PREFIX, fixed.indicatorPlacement());
            assertEquals(AudioSource.UI, fixed.getAudioSource());

            assertTrue(fixed.appliesTo(item, container.slot(screen, 10), null));
            assertFalse(fixed.appliesTo(item, container.slot(screen, 11), null));
            assertFalse(fixed.appliesTo(item, container.playerSlot(screen, 10), null));
            assertFalse(fixed.appliesTo(item, null, null));

            assertTrue(range.appliesTo(item, container.slot(screen, 10), null));
            assertTrue(range.appliesTo(item, container.slot(screen, 11), null));
            assertFalse(range.appliesTo(item, container.slot(screen, 12), null));
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Click gating and anti-theft cancellation")
    class ClickGatingAndAntiTheft {
        @ParameterizedTest(name = "{0}")
        @MethodSource("clickActions")
        @DisplayName("dispatches Click actions to onButtonClicked with exact ContainerAction")
        void dispatchesClickActions(ContainerAction action) {
            ItemStack item = ItemInfoFixtures.itemStack("Button");
            StubContainer container = StubContainer.chest(3).put(10, item);
            ContainerScreen screen = container.asContainerScreen();
            ScreenContext context = new ScreenContext(screen, BazaarScreenType.BUY_ORDER_AMOUNT);
            Slot slot = container.slot(screen, 10);

            TestButton button = new TestButton(10, SlotAddress.fixed(10), ItemRef.of(new ItemStackTemplate(Items.STONE)));
            assertEquals(Result.CONSUMED, button.onClick(item, container.action(slot).screen(screen).context(context).click(action).pre()));
            assertEquals(List.of(action), button.clicks);
        }

        @ParameterizedTest(name = "cancels {0}")
        @MethodSource("nonClickActions")
        @DisplayName("cancels non-click actions and double-click bursts without invoking onButtonClicked")
        void cancelsNonClickActionsAndBursts(ContainerAction nonClick) {
            ItemStack item = ItemInfoFixtures.itemStack("Button");
            StubContainer container = StubContainer.chest(3).put(10, item);
            ContainerScreen screen = container.asContainerScreen();
            ScreenContext context = new ScreenContext(screen, BazaarScreenType.BUY_ORDER_AMOUNT);
            Slot slot = container.slot(screen, 10);

            TestButton button = new TestButton(10, SlotAddress.fixed(10), ItemRef.of(new ItemStackTemplate(Items.STONE)));
            assertEquals(Result.CANCELLED, button.onClick(item, container.action(slot).screen(screen).context(context).click(nonClick).pre()));
            assertEquals(Result.CANCELLED, button.onClick(item, container.action(slot).screen(screen).context(context).click(ContainerAction.LEFT).doubleClickBurst().pre()));
            assertTrue(button.clicks.isEmpty());
        }

        @Test
        @DisplayName("honors custom acceptsAction override")
        void honorsCustomAcceptsAction() {
            ItemStack item = ItemInfoFixtures.itemStack("Button");
            StubContainer container = StubContainer.chest(3).put(10, item);
            ContainerScreen screen = container.asContainerScreen();
            ScreenContext context = new ScreenContext(screen, BazaarScreenType.BUY_ORDER_AMOUNT);
            Slot slot = container.slot(screen, 10);

            TestButton dropOnly = new TestButton(10, SlotAddress.fixed(10), ItemRef.of(new ItemStackTemplate(Items.STONE))) {
                @Override
                public boolean acceptsAction(@NotNull ContainerAction action) {
                    return action.isDrop();
                }
            };

            assertEquals(Result.CANCELLED, dropOnly.onClick(item, container.action(slot).screen(screen).context(context).click(ContainerAction.LEFT).pre()));
            assertEquals(Result.CONSUMED, dropOnly.onClick(item, container.action(slot).screen(screen).context(context).click(ContainerAction.DROP_ONE).pre()));
            assertEquals(List.of(ContainerAction.DROP_ONE), dropOnly.clicks);
        }

        Stream<ContainerAction> clickActions() {
            return Stream.of(
                    ContainerAction.LEFT,
                    ContainerAction.RIGHT,
                    ContainerAction.SHIFT_LEFT,
                    ContainerAction.SHIFT_RIGHT);
        }

        Stream<ContainerAction> nonClickActions() {
            return Stream.of(
                    new ContainerAction.Swap(new ContainerAction.SwapTarget.Hotbar(2)),
                    ContainerAction.SWAP_OFFHAND,
                    ContainerAction.DROP_ONE,
                    ContainerAction.DROP_STACK,
                    ContainerAction.CLONE,
                    new ContainerAction.Clone(2),
                    ContainerAction.PICKUP_ALL,
                    new ContainerAction.QuickCraft(ContainerAction.DragPhase.END, ContainerAction.DragMode.SPLIT_EVEN));
        }
    }

    @Nested
    @DisplayName("Template resolution and retriggerModifier")
    class TemplateResolutionAndRetrigger {
        @Test
        @DisplayName("resolves Direct, ById with fallback, and Stateful ItemRefs and rejects nested Stateful")
        void resolvesAllItemRefVariants() {
            ItemStackTemplate diamond = new ItemStackTemplate(Items.DIAMOND);
            ItemStackTemplate emerald = new ItemStackTemplate(Items.EMERALD);
            itemsRepo.register("TEST_DIAMOND", diamond);

            TestButton direct = new TestButton(0, SlotAddress.fixed(0), ItemRef.of(diamond));
            assertEquals(Items.DIAMOND, direct.resolveStack().getItem());

            TestButton byIdHit = new TestButton(0, SlotAddress.fixed(0), ItemRef.of("TEST_DIAMOND"));
            assertEquals(Items.DIAMOND, byIdHit.resolveStack().getItem());

            TestButton byIdMiss = new TestButton(0, SlotAddress.fixed(0), ItemRef.of("MISSING_ITEM"));
            assertEquals(ItemButton.DEFAULT_ITEM, byIdMiss.resolveStack().getItem());

            AtomicBoolean active = new AtomicBoolean(true);
            StateItemGroup<Boolean> group = StateItemGroup.<Boolean>of(Set.of(Items.DIAMOND))
                    .on(true, emerald)
                    .configured(false)
                    .build();
            TestButton stateful = new TestButton(
                    0, SlotAddress.fixed(0), ItemRef.of(ItemRef.of("TEST_DIAMOND"), active::get, group));
            assertEquals(Items.EMERALD, stateful.resolveStack().getItem());
            active.set(false);
            assertEquals(Items.DIAMOND, stateful.resolveStack().getItem());

            StateItemGroup<Boolean> anyGroup = StateItemGroup.<Boolean>any().on(true, emerald).build();
            ItemRef inner = ItemRef.of(ItemRef.of(diamond), () -> true, anyGroup);
            TestButton nested = new TestButton(0, SlotAddress.fixed(0), ItemRef.of(inner, () -> true, anyGroup));
            assertThrows(IllegalStateException.class, nested::resolveTemplate);
        }

        @Test
        @DisplayName("delegates retriggerModifier to ItemModifiers.retrigger with current screen context and SlotAddress")
        void delegatesRetriggerModifierWithContextAndAddress() {
            StubContainer container = StubContainer.chest(3);
            ScreenContext context = screenFixture.setCurrentScreen(container.asContainerScreen(), BazaarScreenType.BUY_ORDER_AMOUNT);
            SlotAddress addr = SlotAddress.range(10, 11);
            TestButton button = new TestButton(10, addr, ItemRef.of(new ItemStackTemplate(Items.STONE)));

            button.retriggerModifier();

            assertEquals(1, itemModifiers.retriggerAddressCalls().size());
            var call = itemModifiers.retriggerAddressCalls().getFirst();
            assertSame(context, call.context());
            assertEquals(addr, call.address());
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private static class TestButton implements ItemButton {
        private final int slotIndex;
        private final SlotAddress address;
        private final ItemRef itemRef;
        private final List<ContainerAction> clicks = new ArrayList<>();

        private TestButton(int slotIndex, SlotAddress address, ItemRef itemRef) {
            this.slotIndex = slotIndex;
            this.address = address;
            this.itemRef = itemRef;
        }

        @Override public int getSlotIndex() { return slotIndex; }

        @Override public @NotNull SlotAddress getSlotAddress() { return address; }

        @Override public ItemRef getItemRef() { return itemRef; }

        @Override public ScreenMatcher<BazaarScreenType> screenConstraints() { return BazaarScreenMatcher.any(); }

        @Override public Result onButtonClicked(@NotNull ContainerAction action) {
            clicks.add(action);
            return Result.CONSUMED;
        }
    }
}
