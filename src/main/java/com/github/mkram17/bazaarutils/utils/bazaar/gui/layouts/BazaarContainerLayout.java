package com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts;

import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarInputProfile;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerQuery;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.ContainerLayout;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotAddress;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotSpec;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.NotNull;

import java.util.function.UnaryOperator;

/**
 * Bazaar container layout contract with shared navigation chrome and {@link SlotSpec}
 * factories bound to live-verified Hypixel input acceptance profiles.
 */
public interface BazaarContainerLayout extends ContainerLayout<BazaarScreenType> {
    SlotSpec GO_BACK = button(
            "GO_BACK",
            SlotAddress.fromEnd(5),
            query -> query.itemType(Items.ARROW).withCustomName("Go Back"));

    SlotSpec CLOSE = button(
            "CLOSE",
            SlotAddress.fromEnd(4),
            query -> query.itemType(Items.BARRIER).withCustomName("Close"));

    SlotSpec MANAGE_ORDERS = button(
            "MANAGE_ORDERS",
            SlotAddress.fromEnd(3),
            query -> query.itemType(Items.BOOK).withCustomName("Manage Orders"));

    static @NotNull SlotSpec button(
            @NotNull String name,
            @NotNull SlotAddress address,
            @NotNull UnaryOperator<ContainerQuery> filter) {
        return SlotSpec.of(name, address, filter, BazaarInputProfile.STANDARD_BUTTON);
    }

    /** Matches both the normal {@code OAK_SIGN} and the post-error {@code REDSTONE_BLOCK} fixup state. */
    static @NotNull SlotSpec customAmount(@NotNull String name, @NotNull SlotAddress address) {
        return button(
                name,
                address,
                query -> query.itemType(Items.OAK_SIGN, Items.REDSTONE_BLOCK)
                        .withCustomName("Custom Amount"));
    }

    /** Matches both the normal {@code OAK_SIGN} and the post-error {@code REDSTONE_BLOCK} fixup state. */
    static @NotNull SlotSpec customPrice(
            @NotNull String name,
            @NotNull SlotAddress address,
            @NotNull String lore) {
        return button(
                name,
                address,
                query -> query.itemType(Items.OAK_SIGN, Items.REDSTONE_BLOCK)
                        .withCustomName("Custom Price")
                        .withLore(lore));
    }
}
