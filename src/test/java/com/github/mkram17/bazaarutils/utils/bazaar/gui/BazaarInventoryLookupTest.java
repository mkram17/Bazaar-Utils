package com.github.mkram17.bazaarutils.utils.bazaar.gui;

import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversionsTestBridge;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("BazaarInventoryLookup")
class BazaarInventoryLookupTest {
    @Order(1)
    @RegisterExtension
    final FabricRuntimeFixture fabricRuntime = FabricRuntimeFixture.extension();

    @Order(2)
    @RegisterExtension
    final ProfileSessionFixture profileSession = ProfileSessionFixture.extension();

    @Order(3)
    @RegisterExtension
    final BazaarScreenFixture screenFixture = BazaarScreenFixture.extension();

    private Inventory playerInventory;

    private MockedStatic<ProductInfo> productInfoMock;

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @BeforeEach
    void setUp() {
        BazaarConversionsTestBridge.seedDefaults(Map.of(
                "MITHRIL", "Mithril",
                "GOLD_INGOT", "Gold Ingot"));
        playerInventory = StubContainer.stubPlayerInventory();
        LocalPlayer player = mock(LocalPlayer.class, Mockito.withSettings().stubOnly());
        when(player.getInventory()).thenReturn(playerInventory);
        profileSession.setLocalPlayer(player);

        productInfoMock = Mockito.mockStatic(ProductInfo.class);
        productInfoMock.when(() -> ProductInfo.fromItemStack(any(ItemStack.class))).thenAnswer(invocation -> {
            ItemStack stack = invocation.getArgument(0, ItemStack.class);
            if (stack.isEmpty()) return Optional.empty();
            return ProductInfo.fromDisplayName(stack.getHoverName().getString());
        });
        productInfoMock.when(() -> ProductInfo.fromDisplayName(any(String.class))).thenCallRealMethod();
    }

    @AfterEach
    void tearDown() {
        if (productInfoMock != null) {
            productInfoMock.close();
            productInfoMock = null;
        }
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("findScreenSlotByProductId")
    class FindScreenSlotByProductId {
        @ParameterizedTest(name = "rows={0}, invIndex={1} -> screenSlot={2}")
        @CsvSource(delimiter = '|', value = {
                "3 | 0  | 54",
                "3 | 8  | 62",
                "3 | 9  | 27",
                "3 | 35 | 53",
                "6 | 0  | 81",
                "6 | 8  | 89",
                "6 | 9  | 54",
                "6 | 35 | 80"
        })
        @DisplayName("maps hotbar and main-inventory indices to exact vanilla ChestMenu screen slots")
        void mapsInventoryIndicesToVanillaScreenSlots(int rows, int invIndex, int expectedScreenSlot) {
            playerInventory.setItem(invIndex, ItemInfoFixtures.itemStack("Mithril"));
            StubContainer container = StubContainer.chest(rows);
            ContainerScreen screen = container.asContainerScreen(playerInventory);
            screenFixture.setCurrentScreen(screen, BazaarScreenType.MAIN_PAGE);

            int found = BazaarInventoryLookup.findScreenSlotByProductId("MITHRIL").orElseThrow();
            assertEquals(expectedScreenSlot, found);
            assertEquals(invIndex, screen.getMenu().getSlot(found).getContainerSlot());
        }

        @Test
        @DisplayName("prefers hotbar indices over main inventory when both contain the product")
        void prefersHotbarOverMainInventory() {
            playerInventory.setItem(12, ItemInfoFixtures.itemStack("Mithril"));
            playerInventory.setItem(3, ItemInfoFixtures.itemStack("Mithril"));
            StubContainer container = StubContainer.chest(3);
            screenFixture.setCurrentScreen(container.asContainerScreen(playerInventory), BazaarScreenType.MAIN_PAGE);

            assertEquals(27 + 27 + 3, BazaarInventoryLookup.findScreenSlotByProductId("MITHRIL").orElseThrow());
        }

        @Test
        @DisplayName("returns empty when product absent, screen is not ContainerScreen, player is null, or client is null")
        void returnsEmptyForMissingContext() {
            StubContainer container = StubContainer.chest(3);
            screenFixture.setCurrentScreen(container.asContainerScreen(playerInventory), BazaarScreenType.MAIN_PAGE);
            assertTrue(BazaarInventoryLookup.findScreenSlotByProductId("MITHRIL").isEmpty());

            playerInventory.setItem(0, ItemInfoFixtures.itemStack("Mithril"));
            screenFixture.setCurrentScreen(mock(Screen.class), BazaarScreenType.MAIN_PAGE);
            assertTrue(BazaarInventoryLookup.findScreenSlotByProductId("MITHRIL").isEmpty());

            screenFixture.setCurrentScreen(container.asContainerScreen(playerInventory), BazaarScreenType.MAIN_PAGE);
            profileSession.setLocalPlayer(null);
            assertTrue(BazaarInventoryLookup.findScreenSlotByProductId("MITHRIL").isEmpty());

            // Verify null Minecraft.getInstance() guard cleanly via closing ProfileSessionFixture temporarily.
            profileSession.close();
            try (MockedStatic<Minecraft> minecraft = Mockito.mockStatic(Minecraft.class)) {
                minecraft.when(Minecraft::getInstance).thenReturn(null);
                assertTrue(BazaarInventoryLookup.findScreenSlotByProductId("MITHRIL").isEmpty());
            }
        }
    }

    @Nested
    @DisplayName("remainingInventoryCapacity")
    class RemainingInventoryCapacity {
        @Test
        @DisplayName("computes empty capacity for 64-stackable, 16-stackable, and unstackable reference items")
        void computesEmptyCapacityByMaxStackSize() {
            assertEquals(36 * 64, BazaarInventoryLookup.remainingInventoryCapacity(
                    playerInventory, new ItemStack(Items.COBBLESTONE), "MITHRIL"));
            assertEquals(36 * 16, BazaarInventoryLookup.remainingInventoryCapacity(
                    playerInventory, new ItemStack(Items.ENDER_PEARL), "MITHRIL"));
            assertEquals(36, BazaarInventoryLookup.remainingInventoryCapacity(
                    playerInventory, new ItemStack(Items.IRON_SWORD), "MITHRIL"));
        }

        @Test
        @DisplayName("counts partial stacks, skips full and foreign stacks, and clamps overstacked items to zero")
        void countsPartialClampsOverstackedAndSkipsForeign() {
            ItemStack partial = namedStack(Items.COBBLESTONE, "Mithril", 20);
            ItemStack full = namedStack(Items.COBBLESTONE, "Mithril", 64);
            ItemStack overstacked = namedStack(Items.COBBLESTONE, "Mithril", 100);
            ItemStack foreign = namedStack(Items.GOLD_INGOT, "Gold Ingot", 10);

            playerInventory.setItem(0, partial);
            playerInventory.setItem(1, full);
            playerInventory.setItem(2, overstacked);
            playerInventory.setItem(3, foreign);

            // 32 empty slots * 64 + (64 - 20) partial + 0 full + 0 overstacked + 0 foreign
            int expected = (32 * 64) + 44;
            assertEquals(expected, BazaarInventoryLookup.remainingInventoryCapacity(
                    playerInventory, new ItemStack(Items.COBBLESTONE), "MITHRIL"));
        }

        private static ItemStack namedStack(Item item, String name, int count) {
            ItemStack stack = ItemInfoFixtures.itemStack(item, name);
            stack.setCount(count);
            return stack;
        }
    }
}
