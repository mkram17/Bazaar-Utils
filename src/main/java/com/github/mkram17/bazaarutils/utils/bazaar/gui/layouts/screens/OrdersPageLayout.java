package com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens;

import com.github.mkram17.bazaarutils.utils.bazaar.components.PageOrderParser;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarInputProfile;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.BazaarContainerLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrdersPageGrid;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerInteraction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotAddress;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotRegion;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotSpec;
import lombok.Getter;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * 1:1 layout descriptor and click classification for the Bazaar Orders page ({@code ORDERS_PAGE}).
 *
 * <p>For display-order sorting, capacity math, slot projection, and {@link OrdersPageGrid.RenderScope},
 * see {@link OrdersPageGrid}.
 */
public final class OrdersPageLayout implements BazaarContainerLayout {
    public static final SlotSpec GO_BACK = BazaarContainerLayout.GO_BACK;
    public static final SlotSpec CLOSE = BazaarContainerLayout.CLOSE;

    public static final SlotSpec CLAIM_ALL_COINS = SlotSpec.of(
            "CLAIM_ALL_COINS",
            SlotAddress.fromEnd(3),
            query -> query.itemType(Items.HOPPER)
                    .withCustomName("Claim All Coins")
                    .withLore("Click to claim!"),
            BazaarInputProfile.CLAIM_ALL_COINS);

    public static final SlotRegion ORDER_GRID = new SlotRegion(
            "ORDER_GRID",
            OrdersPageGrid.FIRST_COL,
            OrdersPageGrid.FIRST_COL + OrdersPageGrid.COLS - 1,
            OrdersPageGrid.FIRST_ROW,
            1,
            true,
            BazaarInputProfile.ORDER_SLOT);

    public static final OrdersPageLayout INSTANCE = new OrdersPageLayout();

    @Getter
    private final @NotNull List<SlotSpec> slots = List.of(GO_BACK, CLOSE, CLAIM_ALL_COINS);

    @Getter
    private final @NotNull List<SlotRegion> regions = List.of(ORDER_GRID);

    private OrdersPageLayout() {}

    @Override
    public @NotNull BazaarScreenType getScreen() {
        return BazaarScreenType.ORDERS_PAGE;
    }

    /**
     * Returns {@code true} when {@code slot} is a valid order cell.
     * Slots in the top and bottom frame rows and border columns are excluded.
     */
    public static boolean isOrderSlot(int slot, int containerSize) {
        return ORDER_GRID.contains(slot, containerSize);
    }

    /**
     * Classifies what {@code interaction} does to {@code order} on the Orders page, returning
     * {@code null} if the order is off-screen, the interaction does not trigger an order slot, or
     * neither claiming nor opening options is valid.
     */
    public static @Nullable ClickAction classifyClick(
            @NotNull Order order,
            @NotNull ContainerInteraction interaction) {
        if (!order.isVisible() || !ORDER_GRID.accepts(interaction)) {
            return null;
        }

        if (!order.isClaimable()) {
            return order.canOpenOptions() ? ClickAction.OPTIONS : null;
        }

        ContainerAction action = interaction.action();
        if (order.isBuyOrder()) {
            if (order.isFilled() && (action.isRightClick() || action.isShiftRightClick())) {
                return ClickAction.OPTIONS;
            }
            if (action.isShiftLeftClick() && PageOrderParser.isSackClaimable(interaction.item())) {
                return ClickAction.CLAIM_TO_SACKS;
            }
        }

        return ClickAction.CLAIM;
    }

    /** Action resulting from clicking an order slot on the Orders page. */
    public enum ClickAction {
        OPTIONS,
        CLAIM,
        CLAIM_TO_SACKS
    }
}
