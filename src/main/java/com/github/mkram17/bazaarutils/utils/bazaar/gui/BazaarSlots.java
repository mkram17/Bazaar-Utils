package com.github.mkram17.bazaarutils.utils.bazaar.gui;

import com.github.mkram17.bazaarutils.utils.minecraft.SlotLookup;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerQuery;
import lombok.AllArgsConstructor;
import net.minecraft.world.Container;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.NotNull;

import java.util.function.Function;

public class BazaarSlots {
    public record BazaarSlot(
            @NotNull SlotLookup.IndexReference ref,
            @NotNull Function<ContainerQuery, ContainerQuery> builder
    ) {
        public @NotNull ContainerQuery query(@NotNull Container container) {
            return builder.apply(ref.query(container));
        }
    }

    @AllArgsConstructor
    public enum OVERVIEW_PAGE {
        SELL_INVENTORY(new BazaarSlot(
                SlotLookup.IndexReference.fixed(47),
                (query) -> query
                        .itemType(Items.CHEST)
                        .withCustomName("Sell Inventory Now", "Sell Essence Now")
                )
        ),

        SELL_SACKS(new BazaarSlot(
                SlotLookup.IndexReference.fixed(48),
                (query) -> query
                        .itemType(Items.CAULDRON)
                        .withCustomName("Sell Sacks Now")
                )
        );

        public final @NotNull BazaarSlot slot;

        public @NotNull ContainerQuery query(@NotNull Container container) {
            return slot.query(container);
        }
    }

    @AllArgsConstructor
    public enum PRODUCT_PAGE {
        BUY_INSTANTLY(new BazaarSlot(
                SlotLookup.IndexReference.fixed(10),
                (query) -> query
                        .itemType(Items.GOLDEN_HORSE_ARMOR)
                        .withCustomName("Buy Instantly")
                )
        ),

        SELL_INSTANTLY(new BazaarSlot(
                SlotLookup.IndexReference.fixed(11),
                (query) -> query
                        .itemType(Items.HOPPER)
                        .withCustomName("Sell Instantly")
                )
        ),

        ITEM_DISPLAY(new BazaarSlot(
                SlotLookup.IndexReference.fixed(13),
                (query) -> query)
        ),

        CREATE_BUY_ORDER(new BazaarSlot(
                SlotLookup.IndexReference.fixed(15),
                (query) -> query
                        .itemType(Items.FILLED_MAP)
                        .withCustomName("Create Buy Order")
                )
        ),

        CREATE_SELL_OFFER(new BazaarSlot(
                SlotLookup.IndexReference.fixed(16),
                (query) -> query
                        .itemType(Items.MAP)
                        .withCustomName("Create Sell Offer")
                )
        ),

        SELL_SACKS(new BazaarSlot(
                SlotLookup.IndexReference.fixed(29),
                (query) -> query
                        .itemType(Items.CAULDRON)
                        .withCustomName("Sell Sacks Now")
                )
        ),

        VIEW_GRAPHS(new BazaarSlot(
                SlotLookup.IndexReference.fixed(33),
                (query) -> query
                        .itemType(Items.PAPER)
                        .withCustomName("View Graphs")
                )
        );

        public final @NotNull BazaarSlot slot;

        public @NotNull ContainerQuery query(@NotNull Container container) {
            return slot.query(container);
        }
    }

    @AllArgsConstructor
    public enum GRAPHS_PAGE {
        INSTANT_SELL_MOVING_COINS_REPORT(new BazaarSlot(
                SlotLookup.IndexReference.fixed(16),
                (query) -> query
                        .itemType(Items.PAPER)
                        .withCustomName("Instant Sell Moving Coins")
            )
        );

        public final @NotNull BazaarSlot slot;

        public @NotNull ContainerQuery query(@NotNull Container container) {
            return slot.query(container);
        }
    }

    @AllArgsConstructor
    public enum PRODUCTS_CATALOG_PAGE {
        SELL_INVENTORY(
                new BazaarSlot(
                        SlotLookup.IndexReference.negativeOffset(6),
                        (query) -> query
                                .itemType(Items.CHEST)
                                .withCustomName("Sell Inventory Now", "Sell Essence Now")
                )
        ),

        SELL_SACKS(new BazaarSlot(
                SlotLookup.IndexReference.negativeOffset(2),
                (query) -> query
                        .itemType(Items.CAULDRON)
                        .withCustomName("Sell Sacks Now")
                )
        ),

        SWITCH_VIEW_MODE(new BazaarSlot(
                SlotLookup.IndexReference.negativeOffset(1),
                (query) -> query
                        .itemType(Items.IRON_ORE, Items.GOLD_ORE)
                        .withCustomName("Advanced Mode", "Direct Mode")
                        .withLore("Click to toggle view!")
                )
        );

        public final @NotNull BazaarSlot slot;

        public @NotNull ContainerQuery query(@NotNull Container container) {
            return slot.query(container);
        }
    }

    @AllArgsConstructor
    public enum ORDERS_PAGE {
        CLAIM_ALL_COINS(new BazaarSlot(
                SlotLookup.IndexReference.negativeOffset(3),
                (query) -> query
                        .itemType(Items.HOPPER)
                        .withCustomName("Claim All Coins")
                        .withLore("Click to claim!")
                )
        );

        public final @NotNull BazaarSlot slot;

        public @NotNull ContainerQuery query(@NotNull Container container) {
            return slot.query(container);
        }
    }

    @AllArgsConstructor
    public enum ORDER_OPTIONS {
        FLIP_FILLED_BUY_ORDER(new BazaarSlot(
                SlotLookup.IndexReference.fixed(15),
                (query) -> query
                        .itemType(Items.NAME_TAG)
                        .withCustomName("Flip Order")
                        .withLore("Click to pick new price!")
                )
        ),

        CANCEL_FILLED_BUY_ORDER (new BazaarSlot(
                SlotLookup.IndexReference.fixed(11),
                (query) -> query
                        .itemType(Items.DYED_TERRACOTTA.red())
                        .withCustomName("Cancel Order")
                        .withLore("Cannot cancel order while there are goods to claim!")
                )
        ),

        FLIP_UNFILLED_BUY_ORDER(new BazaarSlot(
                SlotLookup.IndexReference.fixed(15),
                (query) -> query
                        .itemType(Items.NAME_TAG)
                        .withCustomName("Flip Order")
                        .withLore("This order can't be flipped until it is filled!")
                )
        ),

        CANCEL_UNFILLED_BUY_ORDER(new BazaarSlot(
                SlotLookup.IndexReference.fixed(11),
                (query) -> query
                        .itemType(Items.DYED_TERRACOTTA.green())
                        .withCustomName("Cancel Order")
                        .withLore("x missing items.")
        )
        ),

        CANCEL_SELL_OFFER(new BazaarSlot(
                SlotLookup.IndexReference.fixed(13),
                (query) -> query
                        .itemType(Items.DYED_TERRACOTTA.green())
                        .withCustomName("Cancel Order")
                        .withLore("x items.")
                )
        );


        public final @NotNull BazaarSlot slot;

        public @NotNull ContainerQuery query(@NotNull Container container) {
            return slot.query(container);
        }
    }

    @AllArgsConstructor
    public enum BUY_ORDER {
        INPUT_CUSTOM_AMOUNT(new BazaarSlot(
                SlotLookup.IndexReference.fixed(16),
                (query) -> query
                        .itemType(Items.OAK_SIGN)
                        .withCustomName("Custom Amount")
                )
        ),

        INPUT_CUSTOM_PRICE(new BazaarSlot(
                SlotLookup.IndexReference.range(15, 16),
                (query) -> query
                        .itemType(Items.OAK_SIGN)
                        .withCustomName("Custom Price")
                        .withLore("Buy Order Setup")
                )
        ),

        CONFIRM_BUY_ORDER(new BazaarSlot(
                SlotLookup.IndexReference.fixed(13),
                (query) -> query
                        .withCustomName("Buy Order")
                )
        );

        public final @NotNull BazaarSlot slot;

        public @NotNull ContainerQuery query(@NotNull Container container) {
            return slot.query(container);
        }
    }

    @AllArgsConstructor
    public enum INSTANT_BUY {
        BUY_INVENTORY(new BazaarSlot(
                SlotLookup.IndexReference.fixed(14),
                (query) -> query
                        .itemType(Items.CHEST)
                        .withCustomName("Fill my inventory!")
                )
        ),

        INPUT_FILLING_AMOUNT(new BazaarSlot(
                SlotLookup.IndexReference.fixed(14),
                (query) -> query
                        .itemType(Items.OAK_SIGN)
                        .withCustomName("Fill my inventory!")
                )
        ),

        INPUT_CUSTOM_AMOUNT(new BazaarSlot(
                SlotLookup.IndexReference.fixed(16),
                (query) -> query
                        .itemType(Items.OAK_SIGN)
                        .withCustomName("Custom Amount")
                )
        );

        public final @NotNull BazaarSlot slot;

        public @NotNull ContainerQuery query(@NotNull Container container) {
            return slot.query(container);
        }
    }

    @AllArgsConstructor
    public enum SELL_OFFER {
        INPUT_CUSTOM_AMOUNT(new BazaarSlot(
                SlotLookup.IndexReference.fixed(16),
                (query) -> query
                        .itemType(Items.OAK_SIGN)
                        .withCustomName("Custom Amount")
                )
        ),

        INPUT_CUSTOM_PRICE(new BazaarSlot(
                SlotLookup.IndexReference.range(15, 16),
                (query) -> query
                        .itemType(Items.OAK_SIGN)
                        .withCustomName("Custom Price")
                        .withLore("Sell Offer Setup")
                )
        ),

        CONFIRM_SELL_OFFER(new BazaarSlot(
                SlotLookup.IndexReference.fixed(13),
                (query) -> query
                        .withCustomName("Sell Offer")
                )
        );

        public final @NotNull BazaarSlot slot;

        public @NotNull ContainerQuery query(@NotNull Container container) {
            return slot.query(container);
        }
    }

    @AllArgsConstructor
    public enum INSTANT_SELL_PRODUCT {
        SELL_INVENTORY(new BazaarSlot(
                SlotLookup.IndexReference.fixed(15),
                (query) -> query
                        .itemType(Items.CHEST)
                        .withCustomName("Sell whole inventory!")
                )
        ),

        CONFIRM_SELL(new BazaarSlot(
                SlotLookup.IndexReference.fixed(13),
                query -> query
                        .itemType(Items.BARRIER)
                        .withCustomName("WARNING")
                )
        );

        public final @NotNull BazaarSlot slot;

        public @NotNull ContainerQuery query(@NotNull Container container) {
            return slot.query(container);
        }
    }

    @AllArgsConstructor
    public enum INSTANT_SELL_CATALOG {
        CONFIRM_SELL(new BazaarSlot(
                SlotLookup.IndexReference.fixed(11),
                (query) -> query
                        .itemType(Items.HOPPER)
                        .withCustomName("Selling whole inventory")
                )
        );

        public final @NotNull BazaarSlot slot;

        public @NotNull ContainerQuery query(@NotNull Container container) {
            return slot.query(container);
        }
    }
}


