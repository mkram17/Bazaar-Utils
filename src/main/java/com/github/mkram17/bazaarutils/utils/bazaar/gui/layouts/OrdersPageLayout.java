package com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts;

import com.github.mkram17.bazaarutils.events.minecraft.SlotInteractionEvent;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarSlots;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderSlotPosition;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.SlotLookup;
import com.github.mkram17.bazaarutils.utils.minecraft.components.LoreParser;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenSwitch;
import com.google.common.collect.ComparisonChain;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Function;

/**
 * Screen geometry and slot arithmetic for the Bazaar Orders page.
 *
 * <p>All methods in this class compute <em>display positions only</em> — where orders
 * appear on the Orders page. Display ordering and fill-priority ordering are distinct
 * concepts and must not be conflated. For fill-priority comparisons see
 * {@link Order#byFillPriority(PriceType)}.
 *
 * <p>Layout:
 * <ul>
 *   <li>Row 0 (slots 0–8): top frame glass, always present.</li>
 *   <li>Content rows (slots 9, 18, 27…): left glass | 7 order slots | right glass.</li>
 *   <li>SELL offers occupy at least one discrete content row; BUY orders follow.</li>
 * </ul>
 * Logical position {@code n} maps to screen slot {@code 10 + (n/7)*9 + (n%7)}.
 */
public final class OrdersPageLayout {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OrdersPageLayout.class);

    private static final int CONTENT_START = 10;
    private static final int ROW_STRIDE = 9;
    private static final int COLS = 7;
    private static final int ROWS = 4;

    private static final int RESERVED_ROWS_FOR_OTHER_SIDE = 1;
    private static final String CLAIM_TO_SACKS_LORE = "Shift Left-click to claim into Sacks!";

    public static final int SCREEN_CAPACITY = COLS * ROWS;
    public static final int MAX_SIDE_CAPACITY = SCREEN_CAPACITY - RESERVED_ROWS_FOR_OTHER_SIDE * COLS;

    private static int compareDisplayKey(
            @NotNull TransactionType.Side side,
            @NotNull String productA, double priceA, boolean filledA,
            @NotNull String productB, double priceB, boolean filledB) {
        int byProduct = productA.compareTo(productB);
        if (byProduct != 0) return byProduct;

        // Hypixel renders BUY highest bid first; SELL offers keep filled/placement order within a product.
        if (side == TransactionType.Side.BUY) {
            int byPrice = Double.compare(priceB, priceA);
            if (byPrice != 0) return byPrice;
        }

        return Boolean.compare(filledB, filledA);
    }

    /**
     * Strict total display ordering within one side of the Orders page:
     * side (SELL before BUY) → productId ascending → price descending (BUY only)
     * → filled before open → placedAt ascending → id ascending.
     */
    public static final Comparator<Order> BY_DISPLAY_ORDER = (a, b) -> ComparisonChain.start()
            .compareTrueFirst(a.isSellOffer(), b.isSellOffer())
            .compare(compareDisplayKey(
                    a.side(), a.productId(), a.pricePerItem(), a.isFilled(),
                    b.productId(), b.pricePerItem(), b.isFilled()), 0)
            .compare(a.placedAt(), b.placedAt())
            .compare(a.id(), b.id())
            .result();

    private OrdersPageLayout() {}

    /** Action resulting from clicking an order slot on the Orders page. */
    public enum ClickAction {
        OPTIONS,
        CLAIM,
        CLAIM_TO_SACKS
    }

    /** {@code true} when {@code stack}'s lore advertises Hypixel's shift-left-click claim-into-sacks action. */
    public static boolean isSackClaimable(@NotNull ItemStack stack) {
        if (stack.isEmpty()) return false;
        for (Component line : LoreParser.lines(stack)) {
            if (CLAIM_TO_SACKS_LORE.equals(Util.stripFormatCodes(line.getString()).trim())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Classifies what clicking {@code order} on the Orders page does, accounting for
     * shift-left-click sack claims when the order item advertises sack-claimability in lore.
     * Returns {@code null} if the order is off-screen or neither claiming nor opening options is valid.
     */
    public static @Nullable ClickAction classifyClick(
            @NotNull Order order,
            boolean isRightClick,
            boolean claimToSacks) {
        if (!order.isVisible()) return null;

        if (!order.isClaimable()) {
            return order.canOpenOptions() ? ClickAction.OPTIONS : null;
        }

        if (order.isBuyOrder()) {
            if (order.isFilled() && isRightClick) return ClickAction.OPTIONS;
            if (claimToSacks) return ClickAction.CLAIM_TO_SACKS;
        }

        return ClickAction.CLAIM;
    }

    /**
     * Classifies what {@code event} does to {@code order} on the Orders page, returning
     * {@code null} for non-actionable clicks or orders with no valid action.
     */
    public static @Nullable ClickAction classifyClick(@NotNull Order order, @NotNull SlotInteractionEvent event) {
        if (!event.isContainerClick()) return null;

        return classifyClick(
                order,
                event.isRightClick(),
                event.isShiftLeftClick() && isSackClaimable(event.getSlot().getItem()));
    }

    /** Returns the "Claim All Coins" hopper item when {@code context} is the Orders page. */
    public static Optional<ItemInfo> getClaimAllCoinsItem(@NotNull ScreenContext context) {
        return ScreenSwitch.<Optional<ItemInfo>>on(context)
                .when(BazaarScreenType.ORDERS_PAGE, ctx ->
                        ctx.as(ContainerScreen.class)
                                .flatMap(screen -> SlotLookup.getInventoryItem(
                                        screen.getMenu().getContainer(),
                                        BazaarSlots.ORDERS_PAGE.CLAIM_ALL_COINS.slot)))
                .orElse(Optional.empty());
    }

    /**
     * {@code true} when an order participates in Orders-page slot layout.
     * Excludes terminal orders and {@link PriceInfo.Unknown} placeholders whose
     * real price & slot have not yet been observed on screen.
     */
    public static boolean isLayoutAnchored(Order order) {
        return order.isActionable() && order.hasKnownPrice();
    }

    /**
     * Computes the 0-based logical rank of {@code target} within {@code activeOrders}
     * using the same anchored {@link #BY_DISPLAY_ORDER} and {@code sellRowsFor} layout
     * rules as {@link #reindexActive}. Returns {@link #SCREEN_CAPACITY} if {@code target}
     * is not layout-anchored.
     */
    public static int logicalPositionOf(@NotNull Order target, @NotNull List<Order> activeOrders) {
        if (!isLayoutAnchored(target)) return SCREEN_CAPACITY;

        int sameSideAhead = 0;
        int sellCount = 0;
        for (Order order : activeOrders) {
            if (!isLayoutAnchored(order) || order.id().equals(target.id())) continue;
            if (order.isSellOffer()) sellCount++;
            if (order.side() == target.side() && BY_DISPLAY_ORDER.compare(order, target) < 0) {
                sameSideAhead++;
            }
        }

        int sideOffset = target.isBuyOrder() ? sellRowsFor(sellCount) * COLS : 0;
        return sideOffset + sameSideAhead;
    }

    /** Moves a visible order off-screen with a placeholder {@link #SCREEN_CAPACITY} rank; leaves non-visible orders unchanged. */
    public static @NotNull Order demoteOffScreen(@NotNull Order order) {
        return order.slotPosition().isVisible()
                ? order.reanchored(new OrderSlotPosition.OffScreen(SCREEN_CAPACITY))
                : order;
    }

    /** Reanchors {@code order} off-screen at its computed {@link #logicalPositionOf} within {@code activeOrders}. */
    public static @NotNull Order demoteOffScreen(@NotNull Order order, @NotNull List<Order> activeOrders) {
        if (!isLayoutAnchored(order)) {
            return order.isTerminal() ? order : order.reanchored(OrderSlotPosition.Unknown.INSTANCE);
        }

        return order.reanchored(new OrderSlotPosition.OffScreen(logicalPositionOf(order, activeOrders)));
    }

    /**
     * Portion of one side's display order covered by a single Orders-page render.
     */
    public sealed interface RenderScope permits RenderScope.None, RenderScope.Full, RenderScope.UpTo {
        boolean contains(@NotNull Order order);

        /**
         * {@code true} when {@code order} may plausibly appear on screen within this scope —
         * widening {@link #contains} to include anchored horizon ties already in a visible slot.
         */
        default boolean mayBePresent(@NotNull Order order) {
            return switch (this) {
                case None ignored -> isLayoutAnchored(order);
                case Full ignored -> true;
                case UpTo upTo -> isLayoutAnchored(order)
                        && new UpTo(upTo.side(), order.productId(), order.pricePerItem(), order.isFilled()).compareTo(upTo) <= 0;
            };
        }

        /**
         * {@code true} when this render's capacity horizon proves a newly created order with
         * {@code (productId, pricePerItem, filled)} would sort past the visible slots on
         * this side. Always {@code false} for {@link None} (unreliable render) and
         * {@link Full} (spare capacity remains).
         */
        default boolean isBeyondCapacity(@NotNull String productId, double pricePerItem, boolean filled) {
            return switch (this) {
                case None ignored -> false;
                case Full ignored -> false;
                case UpTo upTo -> new UpTo(upTo.side(), productId, pricePerItem, filled).compareTo(upTo) >= 0;
            };
        }

        static <T> RenderScope of(
                @NotNull TransactionType.Side side,
                boolean reliable,
                @NotNull Collection<T> visible,
                int otherSideCount,
                @NotNull Function<T, @Nullable UpTo> boundaryOf) {
            if (!reliable) return None.INSTANCE;
            if (visible.isEmpty() || isSideExhaustive(side, visible.size(), otherSideCount)) {
                return Full.INSTANCE;
            }

            return visible.stream()
                    .map(boundaryOf)
                    .filter(Objects::nonNull)
                    .max(Comparator.naturalOrder())
                    .<RenderScope>map(upTo -> upTo)
                    .orElse(None.INSTANCE);
        }

        static RenderScope of(
                @NotNull TransactionType.Side side,
                boolean reliable,
                @NotNull List<Order> visibleSideOrders,
                int otherSideCount) {
            return of(side, reliable, visibleSideOrders, otherSideCount,
                    order -> isLayoutAnchored(order)
                            ? new UpTo(side, order.productId(), order.pricePerItem(), order.isFilled())
                            : null);
        }

        record None() implements RenderScope {
            public static final None INSTANCE = new None();

            @Override
            public boolean contains(@NotNull Order order) {
                return false;
            }
        }

        record Full() implements RenderScope {
            public static final Full INSTANCE = new Full();

            @Override
            public boolean contains(@NotNull Order order) {
                return true;
            }
        }

        record UpTo(
                @NotNull TransactionType.Side side,
                @NotNull String productId,
                double pricePerItem,
                boolean filled
        ) implements RenderScope, Comparable<UpTo> {
            @Override
            public int compareTo(@NotNull UpTo other) {
                return compareDisplayKey(
                        side, productId, pricePerItem, filled,
                        other.productId, other.pricePerItem, other.filled);
            }

            @Override
            public boolean contains(@NotNull Order order) {
                if (!isLayoutAnchored(order)) return false;

                // Strictly before the horizon on the display prefix; conservative (false) on a prefix tie.
                return new UpTo(side, order.productId(), order.pricePerItem(), order.isFilled()).compareTo(this) < 0;
            }
        }
    }

    /**
     * Content rows SELL currently occupies, and therefore how far BUY's own region is
     * pushed down. Clamped to leave at least one row for each side regardless of the
     * other's count, including zero. Factored out of {@link #computeScreenSlot}'s inline
     * computation so {@link #isSideExhaustive} can't drift from the same rule.
     */
    private static int sellRowsFor(int activeSellCount) {
        return Math.clamp((int) Math.ceil(activeSellCount / (double) COLS), RESERVED_ROWS_FOR_OTHER_SIDE, ROWS - RESERVED_ROWS_FOR_OTHER_SIDE);
    }

    /** Effective slot capacity available to {@code side} given {@code otherSideCount} visible orders on the opposite side. */
    public static int sideCapacity(@NotNull TransactionType.Side side, int otherSideCount) {
        return side == TransactionType.Side.BUY
                ? SCREEN_CAPACITY - sellRowsFor(otherSideCount) * COLS
                : MAX_SIDE_CAPACITY;
    }

    public static boolean isSideExhaustive(TransactionType.Side side, int activeCount, int otherSideCount) {
        return activeCount < sideCapacity(side, otherSideCount);
    }

    /**
     * Returns {@code true} when {@code slot} is a valid order cell.
     * Slots in the top and bottom frame rows and border columns are excluded.
     */
    public static boolean isOrderSlot(int slot, int containerSize) {
        if (slot < CONTENT_START) return false;
        if (slot >= containerSize - ROW_STRIDE) return false;
        int col = (slot - CONTENT_START) % ROW_STRIDE;

        return col < COLS;
    }

    /** Logical position → screen slot index. */
    public static int toScreenSlot(int logicalPos) {
        return CONTENT_START + (logicalPos / COLS) * ROW_STRIDE + (logicalPos % COLS);
    }

    /**
     * Recomputes {@link OrderSlotPosition} for every live (non-terminal) order using a
     * single total-order sort per side so assigned screen slots are provably unique.
     * Terminal orders are passed through unchanged; {@link PriceInfo.Unknown} placeholders
     * stay {@link OrderSlotPosition.Unknown} until confirmed on screen.
     */
    public static List<Order> reindexActive(List<Order> orders) {
        List<Order> sells = new ArrayList<>();
        List<Order> buys = new ArrayList<>();

        for (Order order : orders) {
            if (!isLayoutAnchored(order)) continue;
            if (order.isSellOffer()) sells.add(order);
            else buys.add(order);
        }

        sells.sort(BY_DISPLAY_ORDER);
        buys.sort(BY_DISPLAY_ORDER);

        int sellCapacity = MAX_SIDE_CAPACITY;
        int buyOffset = sellRowsFor(sells.size()) * COLS;

        Map<UUID, OrderSlotPosition> computedById = HashMap.newHashMap(sells.size() + buys.size());
        for (int i = 0; i < sells.size(); i++) {
            OrderSlotPosition pos = i < sellCapacity
                    ? new OrderSlotPosition.OnScreen(toScreenSlot(i))
                    : new OrderSlotPosition.OffScreen(i);
            computedById.put(sells.get(i).id(), pos);
        }
        for (int i = 0; i < buys.size(); i++) {
            int logical = buyOffset + i;
            OrderSlotPosition pos = logical < SCREEN_CAPACITY
                    ? new OrderSlotPosition.OnScreen(toScreenSlot(logical))
                    : new OrderSlotPosition.OffScreen(logical);
            computedById.put(buys.get(i).id(), pos);
        }

        List<Order> result = new ArrayList<>(orders.size());
        int movedCount = 0;
        for (Order order : orders) {
            if (order.isTerminal()) {
                result.add(order);
                continue;
            }

            OrderSlotPosition computed = computedById.getOrDefault(order.id(), OrderSlotPosition.Unknown.INSTANCE);

            if (!computed.equals(order.slotPosition())) {
                movedCount++;
                LOG.debug("reindex {} {} @{} filled={} {} → {}",
                        order.productId(), order.side(), order.price(),
                        order.isFilled(), order.slotPosition(), computed);
            }

            result.add(order.reanchored(computed));
        }

        LOG.debug("reindexActive — {} orders ({} anchored, {} moved)",
                orders.size(), sells.size() + buys.size(), movedCount);

        return result;
    }

    /**
     * Derives the display {@link OrderSlotPosition} for an order given the full active-order context.
     *
     * <p>Returns the screen slot where the order <em>appears</em> on the Orders page —
     * a display position only. This has no relation to fill priority; for fill-priority
     * ordering see {@link Order#byFillPriority(PriceType)}.
     *
     * <p>Returns {@link OrderSlotPosition.Unknown} when {@code price} is
     * {@link PriceInfo.Unknown}, {@link OrderSlotPosition.OnScreen} when logical position
     * is within the side's visible capacity, otherwise {@link OrderSlotPosition.OffScreen}.
     *
     * <p>Ordering rules (Hypixel screen layout):
     * <ol>
     *   <li>SELL offers occupy at least one full row; BUY orders begin on the next row.</li>
     *   <li>Within each side, products are sorted alphabetically by product ID.</li>
     *   <li>Within a product group, BUY orders sort by price descending first while SELL
     *       offers keep filled/placement order within the product; filled orders precede open
     *       orders, and ties break by {@code placedAt} ascending.</li>
     * </ol>
     */
    public static OrderSlotPosition computeScreenSlot(
            @NotNull String productId, @NotNull TransactionType transaction, @NotNull PriceInfo price,
            long placedAt, boolean filled, @NotNull List<Order> activeOthers) {
        if (price instanceof PriceInfo.Unknown) return OrderSlotPosition.Unknown.INSTANCE;

        double pricePerItem = price.pricePerItem();
        var side = transaction.getSide();

        var liveOthers = activeOthers.stream().filter(OrdersPageLayout::isLayoutAnchored).toList();

        var sameSideOthers = liveOthers.stream()
                .filter(order -> order.side() == side)
                .toList();

        int sideOffset;
        int sideCapacity;
        if (side == TransactionType.Side.BUY) {
            int activeSellCount = (int) liveOthers.stream()
                    .filter(order -> order.side() == TransactionType.Side.SELL)
                    .count();

            sideOffset = sellRowsFor(activeSellCount) * COLS;
            sideCapacity = SCREEN_CAPACITY;
        } else {
            sideOffset = 0;
            // Mirrors the BUY branch: SELL can never claim BUY's reserved row, so SELL's own
            // ceiling sits one row short of the full screen — regardless of BUY's actual count,
            // including zero.
            sideCapacity = MAX_SIDE_CAPACITY;
        }

        int intraSideAhead = (int) sameSideOthers.stream()
                .filter(order -> {
                    int keyCmp = compareDisplayKey(
                            side,
                            order.productId(), order.pricePerItem(), order.isFilled(),
                            productId, pricePerItem, filled);
                    return keyCmp < 0 || (keyCmp == 0 && order.placedAt() < placedAt);
                })
                .count();

        int logicalPos = sideOffset + intraSideAhead;

        if (logicalPos >= sideCapacity) {
            return new OrderSlotPosition.OffScreen(logicalPos);
        }

        return new OrderSlotPosition.OnScreen(toScreenSlot(logicalPos));
    }
}
