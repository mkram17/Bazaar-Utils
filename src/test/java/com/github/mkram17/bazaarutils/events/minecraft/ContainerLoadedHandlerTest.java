package com.github.mkram17.bazaarutils.events.minecraft;

import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OrderOptionsLayouts;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.ContainerLayout;

import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("ContainerLoadedHandler — ChestMenu S2C authoritative loading")
class ContainerLoadedHandlerTest {
    @Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @Order(2)
    @RegisterExtension
    final MinecraftClientFixture minecraft = MinecraftClientFixture.extension();

    @Order(3)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    private LocalPlayer player;

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeEach
    void setUp() {
        ensureBazaarScreenTypesRegistered();
        player = mock(LocalPlayer.class, Mockito.withSettings().stubOnly());
        minecraft.withLocalPlayer(player).runTasksImmediately(false);
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("S2C ingestion and coalescing")
    class IngestionAndCoalescing {
        @Test
        @DisplayName("coalesces atomic onServerContents into one client.schedule task and emits matched type")
        void atomicContentsFiresOnceOnDrain() {
            ContainerScreen screen = open(StubContainer.chest(3), 1, "Order options");
            assertEquals(OptionalInt.empty(), ContainerManager.stateId(screen.getMenu()));
            assertEquals(0L, ContainerManager.revision(screen.getMenu()));

            List<ItemStack> items = emptyList(27);
            items.set(13, cancelSellOfferStack());
            items.set(26, borderStack());

            ContainerLoadedHandler.onServerContents(screen.getMenu(), 42, items);
            assertTrue(loadedEvents().isEmpty(), "Must wait for coalesced client.schedule task drain");
            assertEquals(1, minecraft.queuedTasks().size());
            assertEquals(OptionalInt.of(42), ContainerManager.stateId(screen.getMenu()));
            assertEquals(1L, ContainerManager.revision(screen.getMenu()));

            minecraft.drainTasks();

            List<ContainerLoadedEvent> events = loadedEvents();
            assertEquals(1, events.size());
            ContainerLoadedEvent event = events.getFirst();
            assertSame(screen, event.getScreen());
            assertEquals(Optional.of(BazaarScreenType.SELL_OFFER_OPTIONS), event.getType());
            assertSame(ContainerManager.authoritative(screen.getMenu()), event.getContainer(),
                    "ContainerLoadedEvent should share the menu's server-authoritative container");
            assertEquals(Items.DYED_TERRACOTTA.green(), event.getContainer().getItem(13).getItem());
            assertEquals(27, event.getContainerItems().size());
            assertEquals(27, event.getLiveContainerSlots().size());
            assertEquals(36, event.getLivePlayerSlots().size());
        }

        @Test
        @DisplayName("truncates oversized onServerContents, clears trailing slots on undersized sync, and treats null stack as EMPTY")
        void handlesUndersizedOversizedAndNullStacks() {
            ContainerScreen screen = open(StubContainer.chest(3), 15, "Sizing");
            assertSame(screen.getMenu().getContainer(), ContainerManager.authoritative(screen.getMenu()));

            // Oversized list (> 27) is truncated safely without throwing.
            List<ItemStack> oversized = emptyList(32);
            oversized.set(0, ItemInfoFixtures.itemStack(Items.DIAMOND, "First"));
            oversized.set(26, borderStack());
            oversized.set(30, ItemInfoFixtures.itemStack(Items.BEDROCK, "Extra"));
            ContainerLoadedHandler.onServerContents(screen.getMenu(), 1, oversized);
            Container authoritative = ContainerManager.authoritative(screen.getMenu());
            assertNotSame(screen.getMenu().getContainer(), authoritative);
            assertEquals(Items.DIAMOND, authoritative.getItem(0).getItem());
            assertEquals(Items.GLASS_PANE, authoritative.getItem(26).getItem());

            // Undersized list (< 27) clears trailing stale slots to ItemStack.EMPTY.
            List<ItemStack> undersized = List.of(ItemInfoFixtures.itemStack(Items.GOLD_INGOT, "Replacement"));
            ContainerLoadedHandler.onServerContents(screen.getMenu(), 2, undersized);
            assertEquals(Items.GOLD_INGOT, authoritative.getItem(0).getItem());
            assertTrue(authoritative.getItem(26).isEmpty());

            // null stack passed to onServerSlot normalizes to ItemStack.EMPTY.
            ContainerLoadedHandler.onServerSlot(screen.getMenu(), 0, 3, null);
            assertTrue(authoritative.getItem(0).isEmpty());
        }

        @Test
        @DisplayName("holds on empty onServerContents shell and fires once final slot arrives via onServerSlot")
        void emptyContentsShellThenSlotStream() {
            ContainerScreen screen = open(StubContainer.chest(3), 2, "Order options");

            ContainerLoadedHandler.onServerContents(screen.getMenu(), 1, emptyList(27));
            minecraft.drainTasks();
            assertTrue(loadedEvents().isEmpty());
            assertEquals(OptionalInt.of(1), ContainerManager.stateId(screen.getMenu()));
            assertEquals(1L, ContainerManager.revision(screen.getMenu()));

            ContainerLoadedHandler.onServerSlot(screen.getMenu(), 13, 2, cancelSellOfferStack());
            minecraft.drainTasks();
            assertTrue(loadedEvents().isEmpty(), "Must not fire while last slot is still empty");
            assertEquals(OptionalInt.of(2), ContainerManager.stateId(screen.getMenu()));
            assertEquals(2L, ContainerManager.revision(screen.getMenu()));

            ContainerLoadedHandler.onServerSlot(screen.getMenu(), 26, 3, borderStack());
            minecraft.drainTasks();

            assertEquals(1, loadedEvents().size());
            assertEquals(Optional.of(BazaarScreenType.SELL_OFFER_OPTIONS), loadedEvents().getFirst().getType());
            assertEquals(OptionalInt.of(3), ContainerManager.stateId(screen.getMenu()));
            assertEquals(3L, ContainerManager.revision(screen.getMenu()));
        }

        @Test
        @DisplayName("coalesces out-of-order same-frame onServerSlot burst so slot N-1 before slot 13 does not fire mid-burst")
        void coalescesOutOfOrderSameFrameBurst() {
            ContainerScreen screen = open(StubContainer.chest(3), 3, "Order options");

            ContainerLoadedHandler.onServerSlot(screen.getMenu(), 26, 10, borderStack());
            ContainerLoadedHandler.onServerSlot(screen.getMenu(), 13, 11, cancelSellOfferStack());
            assertEquals(1, minecraft.queuedTasks().size(), "Same-frame burst must schedule only one evaluation task");
            assertEquals(OptionalInt.of(11), ContainerManager.stateId(screen.getMenu()));
            assertEquals(2L, ContainerManager.revision(screen.getMenu()));

            minecraft.drainTasks();

            List<ContainerLoadedEvent> events = loadedEvents();
            assertEquals(1, events.size());
            assertEquals(Optional.of(BazaarScreenType.SELL_OFFER_OPTIONS), events.getFirst().getType());
            assertEquals(Items.DYED_TERRACOTTA.green(), events.getFirst().getContainer().getItem(13).getItem());
        }
    }

    @Nested
    @DisplayName("Local mutation isolation")
    class LocalMutationIsolation {
        @Test
        @DisplayName("stays immune to local doClick mutations across readiness, matching, and active/historical layouts")
        void immuneToLocalDoClickMutations() {
            ItemStack cancelStack = cancelSellOfferStack();
            cancelStack.setCount(4);
            ItemStack loadingSell = ItemInfoFixtures.itemStack(Items.CHEST, "Sell Inventory Now", "§7Calculating: §eLoading...");
            ItemStack border = borderStack();

            StubContainer live = StubContainer.chest(3)
                    .put(13, cancelStack)
                    .put(22, loadingSell)
                    .put(26, border);
            ContainerScreen screen = open(live, 4, "Order options");

            List<ItemStack> initial = emptyList(27);
            initial.set(13, cancelStack);
            initial.set(22, loadingSell);
            initial.set(26, border);
            ContainerLoadedHandler.onServerContents(screen.getMenu(), 1, initial);
            minecraft.drainTasks();
            assertTrue(loadedEvents().isEmpty(), "Sell item with Loading lore must hold");

            // Simulate aggressive local doClick mutations while loading.
            live.setItem(13, ItemStack.EMPTY);
            live.setItem(26, ItemStack.EMPTY);
            cancelStack.setCount(1);

            ContainerLoadedHandler.onServerSlot(
                    screen.getMenu(), 22, 2, ItemInfoFixtures.itemStack(Items.CHEST, "Sell Inventory Now", "§7Total: §61,200 coins"));
            minecraft.drainTasks();

            List<ContainerLoadedEvent> events = loadedEvents();
            assertEquals(1, events.size());
            ContainerLoadedEvent event = events.getFirst();
            assertEquals(Optional.of(BazaarScreenType.SELL_OFFER_OPTIONS), event.getType());
            assertEquals(4, event.getContainer().getItem(13).getCount());
            assertFalse(event.getContainer().getItem(26).isEmpty());

            Container activeResolved = ContainerLayout.containerOf(event.asContext()).orElseThrow();
            assertSame(ContainerManager.authoritative(screen.getMenu()), activeResolved);
            assertEquals(4, activeResolved.getItem(13).getCount());
            assertTrue(OrderOptionsLayouts.SellOffer.CANCEL.resolve(activeResolved).isPresent());

            // Historical lookup after navigating to a new screen still resolves the authoritative container.
            ScreenContext previousContext = event.asContext();
            open(StubContainer.chest(3), 5, "Next screen");
            Container historicalResolved = ContainerLayout.containerOf(previousContext).orElseThrow();
            assertEquals(4, historicalResolved.getItem(13).getCount());
        }

        @Test
        @DisplayName("honors ItemStack.EMPTY S2C clears and refreshes authoritative container post-load without re-firing")
        void honorsEmptyClearsAndPostLoadUpdates() {
            ContainerScreen screen = open(StubContainer.chest(3), 5, "Order options");

            List<ItemStack> initial = emptyList(27);
            initial.set(13, cancelSellOfferStack());
            initial.set(14, ItemInfoFixtures.itemStack(Items.DIAMOND, "Clear Me"));
            initial.set(26, borderStack());
            ContainerLoadedHandler.onServerContents(screen.getMenu(), 7, initial);

            ContainerLoadedHandler.onServerSlot(screen.getMenu(), 14, 8, ItemStack.EMPTY);
            minecraft.drainTasks();

            assertEquals(1, loadedEvents().size());
            Container authoritative = loadedEvents().getFirst().getContainer();
            assertSame(ContainerManager.authoritative(screen.getMenu()), authoritative);
            assertTrue(authoritative.getItem(14).isEmpty());
            assertEquals(OptionalInt.of(8), ContainerManager.stateId(screen.getMenu()));
            assertEquals(2L, ContainerManager.revision(screen.getMenu()));

            ContainerLoadedHandler.onServerSlot(screen.getMenu(), 13, 9, ItemStack.EMPTY);
            minecraft.drainTasks();

            assertEquals(1, loadedEvents().size());
            assertTrue(authoritative.getItem(13).isEmpty(),
                    "Post-load S2C clears should update the shared authoritative container without re-firing");
            assertEquals(OptionalInt.of(9), ContainerManager.stateId(screen.getMenu()));
            assertEquals(3L, ContainerManager.revision(screen.getMenu()));
        }
    }

    @Nested
    @DisplayName("Loading placeholder gate")
    class LoadingPlaceholderGate {
        @Test
        @DisplayName("gates on Loading name and Sell+Loading lore, but ignores Loading lore on non-Sell items")
        void loadingGatePrecision() {
            ContainerScreen screen = open(StubContainer.chest(3), 6, "Test");

            List<ItemStack> items = emptyList(27);
            items.set(10, ItemInfoFixtures.itemStack(Items.PAPER, "Loading..."));
            items.set(26, borderStack());
            ContainerLoadedHandler.onServerContents(screen.getMenu(), 1, items);
            minecraft.drainTasks();
            assertTrue(loadedEvents().isEmpty(), "Loading custom name must hold");

            ContainerLoadedHandler.onServerSlot(
                    screen.getMenu(), 10, 2, ItemInfoFixtures.itemStack(Items.BOOK, "Info", "Loading tips here"));
            minecraft.drainTasks();
            assertEquals(1, loadedEvents().size());
        }
    }

    @Nested
    @DisplayName("Guards and re-entrancy")
    class GuardsAndReentrancy {
        @Test
        @DisplayName("ignores off-thread calls and non-active ChestMenu instances")
        void ignoresOffThreadAndInactiveMenus() {
            ContainerScreen screen = open(StubContainer.chest(3), 7, "Active");
            ContainerScreen inactive = StubContainer.chest(3).screen().containerId(8).title("Inactive").build();

            minecraft.setSameThread(false);
            ContainerLoadedHandler.onServerContents(screen.getMenu(), 1, emptyList(27));
            ContainerLoadedHandler.onServerSlot(screen.getMenu(), 26, 1, borderStack());
            minecraft.setSameThread(true);

            ContainerLoadedHandler.onServerContents(inactive.getMenu(), 2, emptyList(27));
            ContainerLoadedHandler.onServerSlot(inactive.getMenu(), 26, 3, borderStack());

            assertTrue(minecraft.queuedTasks().isEmpty());
            assertEquals(OptionalInt.empty(), ContainerManager.stateId(screen.getMenu()));
            assertEquals(0L, ContainerManager.revision(screen.getMenu()));
            assertEquals(OptionalInt.empty(), ContainerManager.stateId(inactive.getMenu()));
            assertEquals(0L, ContainerManager.revision(inactive.getMenu()));
        }

        @ParameterizedTest(name = "slot={0}")
        @ValueSource(ints = {-1, 27, 62})
        @DisplayName("ignores out-of-bounds and player-inventory slot indices")
        void ignoresNonContainerSlots(int slot) {
            ContainerScreen screen = open(StubContainer.chest(3), 7, "Active");
            ContainerLoadedHandler.onServerSlot(screen.getMenu(), slot, 5, ItemInfoFixtures.itemStack(Items.STONE, "Ignored"));
            assertTrue(minecraft.queuedTasks().isEmpty());
            assertNull(ContainerLoadedHandler.authoritativeContainer(screen.getMenu()));
            assertEquals(OptionalInt.empty(), ContainerManager.stateId(screen.getMenu()));
            assertEquals(0L, ContainerManager.revision(screen.getMenu()));
        }

        @Test
        @DisplayName("isolates distinct ChestMenu instances sharing containerId and prevents re-entrant double emit")
        void isolatesMenuIdentityAndHandlesReentrancy() {
            ContainerScreen first = open(StubContainer.chest(3), 7, "First");
            ContainerLoadedHandler.onServerSlot(first.getMenu(), 26, 1, borderStack());
            assertEquals(1, minecraft.queuedTasks().size());
            Runnable staleTask = minecraft.queuedTasks().getFirst();
            minecraft.clearTasks();

            ContainerScreen second = open(StubContainer.chest(3), 7, "Second");
            ContainerLoadedHandler.onServerSlot(second.getMenu(), 13, 1, cancelSellOfferStack());
            ContainerLoadedHandler.onServerSlot(second.getMenu(), 26, 2, borderStack());

            staleTask.run();
            assertTrue(loadedEvents().isEmpty());

            Object reentrantListener = new Object() {
                @Subscription
                private void onLoaded(@NotNull ContainerLoadedEvent event) {
                    if (event.getScreen() == second) {
                        ContainerLoadedHandler.onServerSlot(second.getMenu(), 26, 3, borderStack());
                        minecraft.drainTasks();
                    }
                }
            };
            eventBus.register(reentrantListener);
            minecraft.drainTasks();

            List<ContainerLoadedEvent> events = loadedEvents();
            assertEquals(1, events.size());
            assertSame(second, events.getFirst().getScreen());
            assertNotSame(first, events.getFirst().getScreen());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static void ensureBazaarScreenTypesRegistered() {
        ContainerScreen probe = StubContainer.chest(3).screen().title("Bazaar Orders").build();
        if (ScreenManager.matchType(probe).isEmpty()) {
            BazaarScreenType.registerAll();
        }
    }

    private ContainerScreen open(StubContainer live, int containerId, String title) {
        ContainerScreen screen = live.screen()
                .playerInventory(StubContainer.stubPlayerInventory())
                .containerId(containerId)
                .title(title)
                .build();
        player.containerMenu = screen.getMenu();
        minecraft.withScreen(screen);

        return screen;
    }

    private List<ContainerLoadedEvent> loadedEvents() {
        return eventBus.emittedEvents(ContainerLoadedEvent.class);
    }

    private static ItemStack cancelSellOfferStack() {
        return ItemInfoFixtures.itemStack(
                Items.DYED_TERRACOTTA.green(),
                "Cancel Order",
                "§7Refunds §a100x items.");
    }

    private static ItemStack borderStack() {
        return ItemInfoFixtures.itemStack(Items.GLASS_PANE, " ");
    }

    private static List<ItemStack> emptyList(int size) {
        return new ArrayList<>(Collections.nCopies(size, ItemStack.EMPTY));
    }
}
