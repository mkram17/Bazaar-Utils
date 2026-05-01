package com.github.mkram17.bazaarutils.data.bazaar.sources.gui;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.data.RenderedOrdersAPI;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.BookMutation;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.FillInference;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderDelta;
import com.github.mkram17.bazaarutils.data.stored.ProfileFlagsStorage;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.misc.NotificationType;
import com.github.mkram17.bazaarutils.utils.PlayerActionUtil;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DataSource;
import com.github.mkram17.bazaarutils.utils.bazaar.components.PageOrderParser;
import com.github.mkram17.bazaarutils.utils.bazaar.components.order.ParsedPageOrder;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.OrdersPageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.*;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.google.common.collect.MapDifference;
import com.google.common.collect.Maps;
import com.google.common.collect.Multimaps;
import com.google.common.collect.Sets;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.helpers.McPlayer;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Reconciles all tracked orders against the live Orders page on each container load.
 *
 * <p>The screen is the authoritative source for: order existence (absent orders within
 * the rendered {@link OrdersPageLayout.RenderScope} past the grace window are evicted or
 * auto-claimed), container slot position (stamped directly; off-screen demotions positioned
 * via {@link OrdersPageLayout#demoteOffScreen}), fill and claim counts (floor only; stored
 * value never regressed), and newly observed orders (synthesized when no stored match exists).
 *
 * <p>Resolution runs in four phases before any external mutation. Phase 1
 * ({@link #matchScreenEntries}) matches screen entries against stored active orders; its
 * per-product outputs are assembled into a single slot map and layout snapshot in
 * {@link #onContainerLoaded}. Phase 2–3 ({@link #reconcileProduct} → {@link #stageCommit}) diffs
 * stored active vs. observed via {@link Maps#difference}, composes each product's
 * {@link BookMutation} chain, and stages pure results. Phase 4 ({@link #commitAll}) applies book
 * mutations, persists storage, settles {@link FillInference}, and posts events.
 */
@DataSource
public final class OrdersScreenDataSource extends BUListener {
    /**
     * Minimum age of the last update, in milliseconds, before a stored order can be evicted by
     * screen absence. Guards against the race where a chat event (fill, claim, cancel) stamps
     * {@code lastUpdatedAt} right before the container-loaded event fires.
     */
    private static final long EVICTION_GRACE_MS = 600L;

    public OrdersScreenDataSource() {}

    /**
     * Reconciles every product's tracked orders against this tick's Orders page render.
     */
    @Subscription(priority = Priority.HIGHEST)
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(BazaarScreenType.ORDERS_PAGE)
    public void onContainerLoaded(ContainerLoadedEvent event) {
        var origin = new BazaarDataOrigin.OrdersScreen(System.currentTimeMillis());

        var key = ProfileKey.requireProfile(origin.describe());
        if (key == null) return;

        var storage = UserOrdersStorage.orders(key);
        boolean previouslyKnownCoop = ProfileFlagsStorage.isKnownCoop(key);
        boolean isTitleCoop = event.getTitle().equals("Co-op Bazaar Orders");
        boolean isKnownCoop = previouslyKnownCoop || isTitleCoop;

        List<ItemInfo> items = event.getContainerSlots().stream()
                .map(slot -> new ItemInfo(slot.getContainerSlot(), slot.getItem()))
                .toList();

        List<ParsedPageOrder> parsed = PageOrderParser.parse(
                items, event.getContainerSlots().size(), key, McPlayer.INSTANCE.getName(), isKnownCoop, origin);

        boolean observedCoop = isTitleCoop || parsed.stream().anyMatch(entry -> entry.attribution().isCoopContext());
        if (!previouslyKnownCoop && observedCoop) ProfileFlagsStorage.markObservedCoop(key);

        long unparsedOccupied = items.stream()
                .filter(item -> !item.isEmpty())
                .filter(item -> OrdersPageLayout.isOrderSlot(item.slotIndex(), event.getContainerSlots().size()))
                .count() - parsed.size();

        if (unparsedOccupied > 0) {
            Util.logMessage("%s — RenderScopes degraded to None (%d unparsed occupied order slot(s))"
                    .formatted(origin.describe(), unparsedOccupied));
        }

        var scopes = RenderScopes.of(parsed, unparsedOccupied == 0);

        var parsedByProduct = Multimaps.index(parsed, entry -> entry.info().getProductId());
        var storedByProduct = Multimaps.index(storage, Order::productId);
        var activeById = Maps.uniqueIndex(storage.stream().filter(Order::isActionable).toList(), Order::id);
        var activeByProduct = Multimaps.index(activeById.values(), Order::productId);
        var touched = Sets.union(parsedByProduct.keySet(), storedByProduct.keySet());

        // ── Phase 1 for every touched product, first ─────────────────────────
        var matches = touched.stream()
                .map(id -> matchScreenEntries(
                        id, storedByProduct.get(id), activeByProduct.get(id),
                        parsedByProduct.get(id), origin))
                .toList();

        // Whole-screen slot map and active layout snapshot assembled from Phase 1 outputs.
        var onScreenBySlotBuilder = new HashMap<Integer, Order>();
        var observedIds = new HashSet<UUID>();
        var layoutContext = new ArrayList<Order>(storage.size() + parsed.size());
        for (var match : matches) {
            onScreenBySlotBuilder.putAll(match.observedBySlot());

            match.observedById().forEach((id, order) -> {
                observedIds.add(id);
                layoutContext.add(order);
            });
        }
        layoutContext.addAll(Maps.filterKeys(activeById, id -> !observedIds.contains(id)).values());

        Map<Integer, Order> onScreenBySlot = Map.copyOf(onScreenBySlotBuilder);
        List<Order> immutableLayoutContext = List.copyOf(layoutContext);

        // ── Phase 2–3 for every touched product ──────────────────────────────
        var staged = matches.stream()
                .map(match -> reconcileProduct(match, onScreenBySlot, immutableLayoutContext, origin, scopes))
                .toList();

        // ── Phase 4: commit side effects and refresh RenderedOrdersAPI ───────
        var committed = commitAll(staged, origin, key);
        List<Order> finalOrders = committed != null ? committed : storage;

        Map<UUID, Order> finalById = Maps.uniqueIndex(finalOrders, Order::id);
        Map<Integer, Order> finalOnScreenBySlot = Map.copyOf(
                Maps.filterValues(
                        Maps.transformValues(onScreenBySlot, order -> finalById.get(order.id())),
                        order -> order != null && order.isActionable()));

        RenderedOrdersAPI.update(finalOnScreenBySlot, finalOrders, key);
    }

    /** Per-side {@link OrdersPageLayout.RenderScope} derived from this tick's screen entries. */
    private record RenderScopes(OrdersPageLayout.RenderScope buy, OrdersPageLayout.RenderScope sell) {
        OrdersPageLayout.RenderScope forSide(TransactionType.Side side) {
            return side == TransactionType.Side.BUY ? buy : sell;
        }

        static RenderScopes of(List<ParsedPageOrder> parsed, boolean reliable) {
            var buys = parsed.stream().filter(entry -> entry.info().side() == TransactionType.Side.BUY).toList();
            var sells = parsed.stream().filter(entry -> entry.info().side() == TransactionType.Side.SELL).toList();

            Function<ParsedPageOrder, OrdersPageLayout.RenderScope.@Nullable UpTo> boundaryOf =
                    entry -> new OrdersPageLayout.RenderScope.UpTo(
                            entry.info().side(),
                            entry.info().getProductId(),
                            entry.info().getPricePerItem(),
                            entry.observedStatus().isFilled());

            return new RenderScopes(
                    OrdersPageLayout.RenderScope.of(TransactionType.Side.BUY, reliable, buys, sells.size(), boundaryOf),
                    OrdersPageLayout.RenderScope.of(TransactionType.Side.SELL, reliable, sells, buys.size(), boundaryOf));
        }
    }

    // ── Phase 1: Screen matching ─────────────────────────────────────────────

    private record ProductMatch(
            String productId,
            Map<UUID, Order> storedById,
            Map<UUID, Order> activeById,
            Map<UUID, Order> observedById,
            Map<Integer, Order> observedBySlot
    ) {
        MapDifference<UUID, Order> diff() {
            return Maps.difference(activeById, observedById);
        }

        Order stored(UUID id) {
            return Objects.requireNonNull(storedById.get(id), () -> "Active order missing from storedById: " + id);
        }
    }

    /**
     * Phase 1 for one product: matches parsed screen entries against stored active orders.
     * Entries are visited in ascending fill-ceiling order ({@link ParsedPageOrder#fillCeiling})
     * so nested threshold compatibility avoids stranding higher-fill siblings on a shift.
     */
    private ProductMatch matchScreenEntries(
            String productId,
            List<Order> stored,
            List<Order> active,
            List<ParsedPageOrder> entries,
            BazaarDataOrigin.OrdersScreen origin) {
        Map<UUID, Order> storedById = Maps.uniqueIndex(stored, Order::id);
        Map<UUID, Order> activeById = Maps.uniqueIndex(active, Order::id);
        if (entries.isEmpty()) return new ProductMatch(productId, storedById, activeById, Map.of(), Map.of());

        var bySlot = entries.stream().sorted(Comparator.comparingInt(e -> e.item().slotIndex())).toList();
        var slotRank = new IdentityHashMap<ParsedPageOrder, Integer>(bySlot.size());
        for (int i = 0; i < bySlot.size(); i++) slotRank.put(bySlot.get(i), i);

        var ordered = bySlot.stream()
                .sorted(Comparator
                        .comparing((ParsedPageOrder e) -> e.observedStatus().isFilled())
                        .thenComparingInt(ParsedPageOrder::fillCeiling)
                        .thenComparingInt(e -> e.item().slotIndex()))
                .toList();

        var matchedIds = new HashSet<UUID>();
        var unmatched = Maps.filterKeys(activeById, id -> !matchedIds.contains(id));
        var observedById = new LinkedHashMap<UUID, Order>(ordered.size());

        for (var entry : ordered) {
            Order candidate = findMatch(unmatched, entry);
            if (candidate != null) {
                matchedIds.add(candidate.id());
                observedById.put(candidate.id(), reconcileExisting(candidate, entry, origin));
            } else {
                long placedAt = resolvePlacedAt(entry, origin, bySlot.size() - 1 - slotRank.get(entry));
                Order synthesized = synthesizeNew(entry, productId, origin, placedAt);
                observedById.put(synthesized.id(), synthesized);
            }
        }

        normalizeMonotonicPlacedAt(observedById);

        return new ProductMatch(productId, storedById, activeById, Collections.unmodifiableMap(observedById), indexBySlot(observedById));
    }

    private record DisplayTieGroup(TransactionType.Side side, long priceBits) {
        static DisplayTieGroup of(Order order) {
            long priceBits = order.isBuyOrder() ? Double.doubleToLongBits(order.pricePerItem()) : 0L;
            return new DisplayTieGroup(order.side(), priceBits);
        }
    }

    /**
     * Keeps non-filled open orders sharing a display tie-break group ({@code (BUY, productId, price)}
     * or {@code (SELL, productId)}) strictly monotonic in {@code placedAt} along live Orders-page
     * slot order, pulling inverted earlier-slot timestamps downward so screen-synthesized or
     * coarse-expiry orders preserve newer chat timestamps.
     */
    private static void normalizeMonotonicPlacedAt(Map<UUID, Order> observedById) {
        var byGroup = new HashMap<DisplayTieGroup, List<Order>>();
        for (Order order : observedById.values()) {
            if (order.isFilled() || !order.hasKnownPrice()) continue;
            if (!(order.slotPosition() instanceof OrderSlotPosition.OnScreen)) continue;

            byGroup.computeIfAbsent(DisplayTieGroup.of(order), ignored -> new ArrayList<>()).add(order);
        }

        for (var groupOrders : byGroup.values()) {
            if (groupOrders.size() < 2) continue;

            groupOrders.sort(Comparator.comparingInt(order -> ((OrderSlotPosition.OnScreen) order.slotPosition()).slot()));

            for (int i = groupOrders.size() - 2; i >= 0; i--) {
                Order earlier = groupOrders.get(i);
                Order later = groupOrders.get(i + 1);
                if (earlier.placedAt() < later.placedAt()) continue;

                long corrected = later.placedAt() - 1L;
                Order updated = earlier.withPlacedAt(corrected);
                groupOrders.set(i, updated);
                observedById.put(updated.id(), updated);

                Util.logMessage("Normalized inverted placedAt (%d → %d for %s before %s): %s".formatted(
                        earlier.placedAt(), corrected, earlier.slotPosition().describe(), later.slotPosition().describe(), updated.describe()));
            }
        }
    }

    /**
     * Lazy tiered match: slot+exact → slot+fuzzy → exact → compatible → filled {@code Unknown}.
     */
    private static @Nullable Order findMatch(Map<UUID, Order> candidates, ParsedPageOrder entry) {
        Predicate<Order> compatible = order -> canReconcile(entry, order);
        Predicate<Order> exactPrice = Order.forExactPrice(entry.info().getPricePerItem());
        Predicate<Order> onThisSlot = order -> order.slotPosition().isOnScreenAt(entry.item().slotIndex());
        Comparator<Order> priority = Comparator
                .comparing((Order order) -> order.hasExpired() != entry.expired())
                .thenComparingInt(order -> Math.abs(order.filledAmount() - entry.filledAmount()))
                .thenComparingLong(Order::placedAt);

        return candidates.values().stream().filter(compatible.and(exactPrice).and(onThisSlot)).min(priority)
                .or(() -> candidates.values().stream().filter(compatible.and(onThisSlot)).min(priority))
                .or(() -> candidates.values().stream().filter(compatible.and(exactPrice)).min(priority))
                .or(() -> candidates.values().stream().filter(compatible).min(priority))
                .or(() -> candidates.values().stream().filter(order -> canReconcileUnknown(entry, order)).min(priority))
                .orElse(null);
    }

    private static boolean isWithinChatSettleGrace(Order order, BazaarDataOrigin.OrdersScreen origin) {
        return (origin.observedAt() - order.lastUpdatedAt()) < EVICTION_GRACE_MS;
    }

    /**
     * Advances a matched order's state from its screen entry, returning the original
     * reference when no field changed (relied upon by {@link Maps#difference}).
     */
    private static Order reconcileExisting(
            Order found, ParsedPageOrder entry, BazaarDataOrigin.OrdersScreen origin) {
        OrderQuantity.Fill reconciledFill = found.fill().reconciledWith(entry.fill(), found.claimedAmount(), found.originalAmount());
        boolean allowDownwardCorrection = !isWithinChatSettleGrace(found, origin);
        OrderQuantity.Claimed reconciledClaimed = found.claimed()
                .reconciledWith(entry.claimable(), entry.fill(), reconciledFill.confirmed(), found.originalAmount(), allowDownwardCorrection);
        reconciledFill = reconciledFill.withMinimumConfirmed(reconciledClaimed.amount());
        OrderStatus reconciledStatus = found.status().reconciledWith(
                found.fill(), reconciledFill, found.originalAmount(), entry.expired(), origin.observedAt());

        Optional<Long> reconciledExpiresAt = entry.expiry()
                .filter(obs -> found.expiresAt().isEmpty()
                        || (obs.precision() != ParsedPageOrder.ExpiryPrecision.EXPIRED
                        && Math.abs(obs.expiresAt() - found.expiresAt().get()) > obs.precision().windowMs()))
                .map(ParsedPageOrder.ExpiryObservation::expiresAt)
                .or(found::expiresAt);

        long reconciledPlacedAt = (entry.expiresAt().isPresent() && found.expiresAt().isEmpty())
                ? entry.expiresAt().get() - Order.ORDER_EXPIRY_MS : found.placedAt();
        OrderAttribution reconciledAttribution = found.attribution().reconciledWith(entry.attribution());
        PriceInfo reconciledPrice = found.isPriceExact() ? found.price() : entry.info().price();

        boolean stateChanged = !found.fill().equals(reconciledFill)
                || !found.claimed().equals(reconciledClaimed)
                || !found.status().equals(reconciledStatus)
                || !found.price().equals(reconciledPrice)
                || !found.attribution().equals(reconciledAttribution);

        if (!stateChanged
                && found.slotPosition().isOnScreenAt(entry.item().slotIndex())
                && found.placedAt() == reconciledPlacedAt
                && Objects.equals(found.expiresAt(), reconciledExpiresAt)) {
            return found;
        }

        // Preserve lastUpdatedAt on pure positional/metadata updates so reanchoring never extends EVICTION_GRACE_MS.
        return new Order(
                found.id(), found.productId(), found.side(), reconciledPrice, found.originalAmount(),
                reconciledFill, reconciledClaimed, new OrderSlotPosition.OnScreen(entry.item().slotIndex()),
                reconciledStatus, reconciledPlacedAt, stateChanged ? origin.observedAt() : found.lastUpdatedAt(),
                reconciledAttribution, reconciledExpiresAt);
    }

    private static Order synthesizeNew(
            ParsedPageOrder entry, String productId, BazaarDataOrigin.OrdersScreen origin, long placedAt) {
        var info = entry.info();

        return new Order(
                UUID.randomUUID(), productId, info.side(), info.price(), info.getVolume(),
                entry.fill(), OrderQuantity.Claimed.ZERO.reconciledWith(entry.claimable(), entry.fill(), entry.fill(), info.getVolume(), false),
                new OrderSlotPosition.OnScreen(entry.item().slotIndex()), entry.observedStatus(),
                placedAt, origin.observedAt(), entry.attribution(), entry.expiresAt());
    }

    private static boolean matchesIdentity(ParsedPageOrder entry, Order order) {
        return matchesIdentity(entry, order, true);
    }

    private static boolean matchesIdentity(ParsedPageOrder entry, Order order, boolean requireKnownPrice) {
        var info = entry.info();
        boolean priceMatches = requireKnownPrice
                ? Order.forPrice(info.price()).test(order)
                : !order.hasKnownPrice();

        return order.isActionable()
                && order.productId().equals(info.getProductId())
                && order.side() == info.side()
                && order.originalAmount() == info.getVolume()
                && priceMatches
                && order.attribution().compatibleWith(entry.attribution());
    }

    private static boolean canReconcile(ParsedPageOrder entry, Order order) {
        return canReconcile(entry, order, true);
    }

    private static boolean canReconcileUnknown(ParsedPageOrder entry, Order order) {
        return order.isFilled() && canReconcile(entry, order, false);
    }

    private static boolean canReconcile(ParsedPageOrder entry, Order order, boolean requireKnownPrice) {
        return matchesIdentity(entry, order, requireKnownPrice)
                && (!order.isConfirmedFilled() || entry.observedStatus().isFilled())
                && order.canHaveAdvancedTo(entry.fill());
    }

    private static long resolvePlacedAt(ParsedPageOrder entry, BazaarDataOrigin.OrdersScreen origin, long staggerOffset) {
        long base = entry.expiresAt()
                .map(expires -> expires - Order.ORDER_EXPIRY_MS)
                .orElseGet(origin::observedAt);

        return base - staggerOffset;
    }

    private static Map<Integer, Order> indexBySlot(Map<UUID, Order> observedById) {
        var bySlot = new HashMap<Integer, Order>(observedById.size());

        for (var order : observedById.values()) {
            if (order.slotPosition() instanceof OrderSlotPosition.OnScreen(int slot)) bySlot.put(slot, order);
        }

        return Map.copyOf(bySlot);
    }

    // ── Phase 2–3: Pure per-product diff & staging ───────────────────────────

    private StagedCommit reconcileProduct(
            ProductMatch match,
            Map<Integer, Order> onScreenBySlot,
            List<Order> layoutContext,
            BazaarDataOrigin.OrdersScreen origin,
            RenderScopes scopes) {
        String productId = match.productId();

        var diff = match.diff();

        var preserved = new ArrayList<Order>();
        var offScreen = new ArrayList<Order>();
        var unchanged = new ArrayList<Order>();
        var deltas = new ArrayList<OrderDelta<BazaarDataOrigin.OrdersScreen>>();
        BookMutation<BazaarDataOrigin.OrdersScreen> mutation = BookMutation.none();

        // Phase 2c: entriesInCommon (matched without change).
        unchanged.addAll(diff.entriesInCommon().values());

        // Phase 2d: entriesDiffering (matched with state or unexpected slot delta).
        for (var entry : diff.entriesDiffering().entrySet()) {
            UUID id = entry.getKey();
            Order observed = entry.getValue().rightValue();
            Order storedBefore = match.stored(id);

            if (!observed.slotPosition().equals(storedBefore.slotPosition())) {
                PlayerActionUtil.notifyAll("%s — Reanchored %s → %s: %s".formatted(
                        origin.describe(), storedBefore.slotPosition().describe(), observed.slotPosition().describe(),
                        observed.describe()), NotificationType.ORDERDATA);
            }

            if (storedBefore.hasSameStateAs(observed)) {
                unchanged.add(storedBefore);
                continue;
            }

            mutation = mutation.then(reconcileUpdatedOrder(storedBefore, observed, deltas, origin));
        }

        // Phase 3a: entriesOnlyOnLeft (unmatched absences / off-screen).
        for (var entry : diff.entriesOnlyOnLeft().entrySet()) {
            UUID id = entry.getKey();
            Order activeOrder = entry.getValue();
            Order storedBefore = match.stored(id);

            Order occupant = activeOrder.slotPosition() instanceof OrderSlotPosition.OnScreen(int slot)
                    ? onScreenBySlot.get(slot) : null;
            boolean sameProductOccupant = occupant != null && occupant.productId().equals(productId);

            if (!scopes.forSide(activeOrder.side()).contains(activeOrder)) {
                if (occupant != null) {
                    var demoted = OrdersPageLayout.demoteOffScreen(storedBefore, layoutContext);
                    deltas.add(OrderDelta.Update.of(storedBefore, demoted, BookMutation.none()));

                    PlayerActionUtil.notifyAll("%s — Reanchored off-screen (out of render scope) — slot held by %s: %s".formatted(
                            origin.describe(), occupant.describe(), demoted.describe()), NotificationType.ORDERDATA);
                } else {
                    if (activeOrder.slotPosition().equals(storedBefore.slotPosition())) {
                        PlayerActionUtil.notifyAll("%s — Skipped — out of render scope: %s".formatted(
                                origin.describe(), activeOrder.describe()), NotificationType.ORDERDATA);
                    }

                    offScreen.add(activeOrder);
                }

                continue;
            }

            if (isWithinChatSettleGrace(storedBefore, origin)) {
                if (occupant != null) {
                    var demoted = OrdersPageLayout.demoteOffScreen(storedBefore, layoutContext);
                    deltas.add(OrderDelta.Update.of(storedBefore, demoted, BookMutation.none()));

                    PlayerActionUtil.notifyAll("%s — Reanchored off-screen (position only — inside grace window) — slot confirmed held by %s: %s".formatted(
                            origin.describe(), occupant.describe(), demoted.describe()), NotificationType.ORDERDATA);
                } else {
                    preserved.add(activeOrder);
                }

                continue;
            }

            if (storedBefore.isFilled()) {
                var update = OrderDelta.Update.claim(storedBefore, storedBefore.withClaim(storedBefore.unclaimedFilled(), origin));

                deltas.add(update);

                PlayerActionUtil.notifyAll("%s — Auto-claimed %d units (left screen filled%s): %s".formatted(
                        origin.describe(), storedBefore.unclaimedFilled(),
                        sameProductOccupant ? " — slot confirmed held by " + occupant.describe() : "",
                        storedBefore.describe()), NotificationType.ORDERDATA);
            } else {
                mutation = mutation.then(evictCancelled(storedBefore, origin, deltas));

                PlayerActionUtil.notifyAll("%s — Cancelled — %s%s: %s".formatted(
                        origin.describe(),
                        sameProductOccupant ? "slot confirmed held by a different order of this same product" : "disappeared from screen",
                        storedBefore.unclaimedFilled() > 0 ? " (" + storedBefore.unclaimedFilled() + " filled units claimed with it)" : "",
                        storedBefore.describe()), NotificationType.ORDERDATA);
            }
        }

        // Phase 3b: entriesOnlyOnRight (untracked orders).
        for (var order : diff.entriesOnlyOnRight().values()) {
            deltas.add(new OrderDelta.Place<>(order, BookMutation.none()));

            PlayerActionUtil.notifyAll("%s — Synthesized untracked order: %s".formatted(
                    origin.describe(), order.describe()), NotificationType.ORDERDATA);
        }

        return stageCommit(match, mutation, deltas, preserved, offScreen, unchanged, origin);
    }

    private static BookMutation<BazaarDataOrigin.OrdersScreen> reconcileUpdatedOrder(
            Order before, Order after,
            List<OrderDelta<BazaarDataOrigin.OrdersScreen>> deltas,
            BazaarDataOrigin.OrdersScreen origin) {
        String productId = before.productId();

        boolean freshlyExpired = after.hasExpired() && !before.hasExpired();
        boolean filledMore = after.filledAmount() > before.filledAmount();
        boolean claimedMore = after.claimedAmount() > before.claimedAmount();
        boolean claimedCorrected = after.claimedAmount() < before.claimedAmount();
        boolean pricedDifferently = before.hasKnownPrice() && after.hasKnownPrice()
                && Double.compare(before.pricePerItem(), after.pricePerItem()) != 0;
        boolean priceSettled = !before.price().equals(after.price());

        var transaction = TransactionType.of(after.side(), TransactionType.Method.ORDER);
        var orderMutation = composeDiffBookMutation(before, after, transaction, origin, pricedDifferently, freshlyExpired, filledMore);

        if (freshlyExpired) {
            deltas.add(OrderDelta.Update.expiry(before, after, orderMutation));

            PlayerActionUtil.notifyAll("%s — Expired (Δunfilled=%d @ %.4f decremented from book): %s"
                    .formatted(origin.describe(), after.unfilledAmount(), after.pricePerItem(), after.describe()), NotificationType.ORDERDATA);
            if (before.isOpen() && after.unfilledAmount() > 0) {
                PlayerActionUtil.notifyAll("%s — Book decrement: %s %s Δ%d @ %.4f (order expired)"
                                .formatted(origin.describe(), transaction.getPriceType(), productId, after.unfilledAmount(), after.pricePerItem()),
                        NotificationType.BAZAARDATA);
            }
        } else if (filledMore) {
            int filledDelta = after.filledAmount() - before.filledAmount();

            deltas.add(OrderDelta.Update.fill(before, after, orderMutation));

            String claimNote = claimedMore ? ", claim +" + (after.claimedAmount() - before.claimedAmount()) : "";

            PlayerActionUtil.notifyAll("%s — Fill advanced %d → %d (Δ%d%s): %s"
                            .formatted(origin.describe(), before.filledAmount(), after.filledAmount(), filledDelta, claimNote, after.describe()),
                    NotificationType.ORDERDATA);
            if (before.isOpen()) {
                PlayerActionUtil.notifyAll("%s — Book decrement: %s %s Δ%d @ %.4f (fill advance)"
                                .formatted(origin.describe(), transaction.getPriceType(), productId, filledDelta, after.pricePerItem()),
                        NotificationType.BAZAARDATA);
            }
        } else if (claimedMore) {
            deltas.add(OrderDelta.Update.claim(before, after));

            PlayerActionUtil.notifyAll("%s — Claim advanced %d → %d (Δ%d): %s"
                    .formatted(origin.describe(), before.claimedAmount(), after.claimedAmount(),
                            after.claimedAmount() - before.claimedAmount(), after.describe()), NotificationType.ORDERDATA);
        } else if (claimedCorrected) {
            deltas.add(OrderDelta.Update.of(before, after, orderMutation));

            PlayerActionUtil.notifyAll("%s — Claim corrected %d → %d (%+d): %s"
                    .formatted(origin.describe(), before.claimedAmount(), after.claimedAmount(),
                            after.claimedAmount() - before.claimedAmount(), after.describe()), NotificationType.ORDERDATA);
        } else {
            deltas.add(OrderDelta.Update.of(before, after, orderMutation));

            if (priceSettled) {
                PlayerActionUtil.notifyAll("%s — Price settled %s → %s (exact=%b): %s"
                                .formatted(origin.describe(), before.price().describe(), after.price().describe(), after.isPriceExact(), after.describe()),
                        NotificationType.ORDERDATA);
            }
        }

        return orderMutation;
    }

    private static BookMutation<BazaarDataOrigin.OrdersScreen> composeDiffBookMutation(
            Order before, Order after, TransactionType transaction, BazaarDataOrigin.OrdersScreen origin,
            boolean pricedDifferently, boolean freshlyExpired, boolean filledMore) {
        if (!before.isOpen()) return BookMutation.none();

        if (pricedDifferently) {
            if (before.unfilledAmount() > 0) {
                PlayerActionUtil.notifyAll("%s — Book re-priced: %s %s Δ%d @ %.4f → %.4f".formatted(
                        origin.describe(), transaction.getPriceType(), before.productId(), before.unfilledAmount(),
                        before.pricePerItem(), after.pricePerItem()), NotificationType.BAZAARDATA);
            }

            return BookMutation.withdrawn(transaction, before.pricePerItem(), before.unfilledAmount());
        }

        BookMutation<BazaarDataOrigin.OrdersScreen> mutation = BookMutation.none();
        if (filledMore) {
            mutation = BookMutation.filled(after.id(), transaction, after.pricePerItem(), after.filledAmount() - before.filledAmount(), after.isFilled());
        }
        if (freshlyExpired && after.unfilledAmount() > 0) {
            mutation = mutation.then(BookMutation.withdrawn(transaction, after.pricePerItem(), after.unfilledAmount()));
        }

        return mutation;
    }

    private static BookMutation<BazaarDataOrigin.OrdersScreen> affirmBookFloors(
            List<Order> open, BazaarDataOrigin.OrdersScreen origin) {
        BookMutation<BazaarDataOrigin.OrdersScreen> floor = BookMutation.none();

        for (var side : TransactionType.Side.values()) {
            var transaction = TransactionType.of(side, TransactionType.Method.ORDER);
            var sideOrders = open.stream()
                    .filter(order -> order.side() == side && order.unfilledAmount() > 0 && order.hasKnownPrice())
                    .toList();
            if (sideOrders.isEmpty()) continue;

            var levels = Multimaps.index(sideOrders, Order::pricePerItem).asMap().entrySet().stream()
                    .map(entry -> PriceLevel.of(
                            entry.getKey(),
                            PriceLevel.Occupancy.foldMap(entry.getValue(), Order::occupancy),
                            origin))
                    .toList();
            floor = floor.then(BookMutation.floor(transaction, levels));
        }

        return floor;
    }

    private static BookMutation<BazaarDataOrigin.OrdersScreen> evictCancelled(
            Order order, BazaarDataOrigin.OrdersScreen origin,
            List<OrderDelta<BazaarDataOrigin.OrdersScreen>> deltas) {
        Order settled = order.unclaimedFilled() > 0
                ? order.withClaim(order.unclaimedFilled(), origin)
                : order;
        var transaction = TransactionType.of(order.side(), TransactionType.Method.ORDER);
        BookMutation<BazaarDataOrigin.OrdersScreen> cancelMutation = order.isOpen()
                ? BookMutation.withdrawn(transaction, order.pricePerItem(), order.unfilledAmount())
                : BookMutation.none();

        deltas.add(new OrderDelta.Evict<>(order, settled.cancelled(origin), cancelMutation));

        if (order.isOpen() && order.unfilledAmount() > 0) {
            PlayerActionUtil.notifyAll("%s — Book decrement: %s %s Δ%d @ %.4f (evicted)"
                            .formatted(origin.describe(), transaction.getPriceType(), order.productId(), order.unfilledAmount(), order.pricePerItem()),
                    NotificationType.BAZAARDATA);
        }

        return cancelMutation;
    }

    // ── Phase 3–4: Staging & commit boundary ─────────────────────────────────

    private record StagedCommit(
            String productId,
            List<Order> orders,
            List<OrderDelta<BazaarDataOrigin.OrdersScreen>> deltas,
            BookMutation<BazaarDataOrigin.OrdersScreen> mutation,
            BookMutation<BazaarDataOrigin.OrdersScreen> floorMutation,
            boolean orderChanged
    ) {}

    private StagedCommit stageCommit(
            ProductMatch match,
            BookMutation<BazaarDataOrigin.OrdersScreen> mutation,
            List<OrderDelta<BazaarDataOrigin.OrdersScreen>> deltas,
            List<Order> preserved,
            List<Order> offScreen,
            List<Order> unchanged,
            BazaarDataOrigin.OrdersScreen origin) {
        var next = new ArrayList<Order>(preserved.size() + offScreen.size() + unchanged.size() + deltas.size());

        next.addAll(preserved);
        next.addAll(offScreen);
        next.addAll(unchanged);

        for (var delta : deltas) {
            Order result = delta.result();
            if (result != null) next.add(result);
        }

        var openForFloor = next.stream().filter(Order::isOpen).toList();
        var floorMutation = affirmBookFloors(openForFloor, origin);

        boolean orderChanged = !deltas.isEmpty() || !Maps.difference(
                Maps.filterValues(match.storedById(), Order::isActionable),
                Maps.uniqueIndex(next, Order::id)
        ).areEqual();

        if (!deltas.isEmpty() && NotificationType.ORDERDATA.isEnabled()) {
            long placed = deltas.stream().filter(it -> it instanceof OrderDelta.Place).count();
            long evicted = deltas.stream().filter(it -> it instanceof OrderDelta.Evict).count();
            long expired = deltas.stream().filter(it -> it instanceof OrderDelta.Update u && u.after().hasExpired() && !u.before().hasExpired()).count();
            long updated = deltas.stream().filter(it -> it instanceof OrderDelta.Update u && !(u.after().hasExpired() && !u.before().hasExpired())).count();

            PlayerActionUtil.notifyAll("%s — %s staged: Δ%d placed, Δ%d evicted, Δ%d updated, Δ%d expired"
                    .formatted(origin.describe(), match.productId(), placed, evicted, updated, expired), NotificationType.ORDERDATA);
        }

        return new StagedCommit(match.productId(), next, List.copyOf(deltas), mutation, floorMutation, orderChanged);
    }

    /**
     * Applies every staged {@link BookMutation}, persists storage atomically when orders changed,
     * settles {@link FillInference} for non-floor book changes, and posts events.
     */
    private @Nullable List<Order> commitAll(
            List<StagedCommit> staged, BazaarDataOrigin.OrdersScreen origin, ProfileKey key) {
        var inferenceOutcomes = new ArrayList<BookMutation.MutationOutcome>();
        var bookChangedProducts = new LinkedHashSet<String>();
        boolean anyOrderChanged = false;

        for (var commit : staged) {
            anyOrderChanged |= commit.orderChanged();

            var outcome = commit.mutation().apply(commit.productId(), origin);
            var floorOutcome = commit.floorMutation().apply(commit.productId(), origin);

            if (outcome.changed()) {
                inferenceOutcomes.add(outcome);
                bookChangedProducts.add(commit.productId());
            } else if (floorOutcome.changed()) {
                bookChangedProducts.add(commit.productId());
            }
        }
        if (!anyOrderChanged) {
            bookChangedProducts.forEach(productId -> new BazaarDataUpdateEvent(productId, origin).post(BazaarUtils.EVENT_BUS));
            return null;
        }

        var next = new ArrayList<Order>(staged.stream().mapToInt(commit -> commit.orders().size()).sum());
        staged.forEach(commit -> next.addAll(commit.orders()));

        var result = FillInference.applyAndSettle(key, inferenceOutcomes, origin, ignored -> next);
        List<Order> committed = result.ordersOrElse(key, next);

        Map<UUID, Order> committedById = Maps.uniqueIndex(committed, Order::id);
        for (var commit : staged) {
            for (var delta : commit.deltas()) {
                delta.events(committedById, key).forEach(event -> event.post(BazaarUtils.EVENT_BUS));
            }
        }

        var changedProducts = new LinkedHashSet<>(result.changedProducts());
        changedProducts.addAll(bookChangedProducts);
        changedProducts.forEach(productId -> new BazaarDataUpdateEvent(productId, origin).post(BazaarUtils.EVENT_BUS));

        return committed;
    }
}