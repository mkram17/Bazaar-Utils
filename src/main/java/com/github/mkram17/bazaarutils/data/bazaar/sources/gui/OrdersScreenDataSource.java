package com.github.mkram17.bazaarutils.data.bazaar.sources.gui;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.RenderedOrdersAPI;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataRegistry;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.BookMutation;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.FillInference;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderDelta;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderResolutionAudit;
import com.github.mkram17.bazaarutils.data.stored.ProfileFlagsStorage;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.utils.Describable;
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
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.google.common.collect.ImmutableListMultimap;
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
 * the rendered {@link OrdersPageLayout.RenderScope} past the grace window — or explained
 * directly by a pending {@link OrderRequest} — are settled/evicted), container slot
 * position (stamped directly; off-screen demotions positioned via
 * {@link OrdersPageLayout#demoteOffScreen}), fill and claim counts (floor only; stored
 * value never regressed), and newly observed orders (synthesized when no stored match
 * explains them).
 *
 * <p>Resolution runs in four phases before any external mutation. Phase 0
 * ({@link BufferProjection#project}) projects stored orders forward through evidenced
 * pending requests into one reindexed active map. Phase 1 ({@link #matchScreenEntries})
 * matches screen entries against projected state; its per-product outputs are assembled
 * into a single slot map and layout snapshot in {@link #onContainerLoaded}. Phase 2–3
 * ({@link #reconcileProduct} → {@link #stageCommit}) diffs projected vs. observed via
 * {@link Maps#difference}, composes each product's {@link BookMutation} chain, and stages
 * pure results. Phase 4 ({@link #commitAll}) applies book mutations, persists storage,
 * settles {@link FillInference}, reconciles requests, and posts events.
 */
@DataSource
public final class OrdersScreenDataSource extends BUListener {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OrdersScreenDataSource.class);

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
        String screenId = ScreenManager.getInstance().currentScreenId().orElse(ScreenManager.UNKNOWN_SCREEN_ID);
        var origin = new BazaarDataOrigin.OrdersScreen(System.currentTimeMillis(), screenId);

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
        OrderAttribution localAttribution = (isKnownCoop || observedCoop)
                ? OrderAttribution.SelfInCoop.INSTANCE : OrderAttribution.Self.INSTANCE;

        long unparsedOccupied = items.stream()
                .filter(item -> !item.isEmpty())
                .filter(item -> OrdersPageLayout.isOrderSlot(item.slotIndex(), event.getContainerSlots().size()))
                .count() - parsed.size();

        if (unparsedOccupied > 0) {
            Util.logMessage("%s — RenderScopes degraded to None (%d unparsed occupied order slot(s))"
                    .formatted(origin.describe(), unparsedOccupied));
        }

        var scopes = RenderScopes.of(parsed, unparsedOccupied == 0);
        List<OrderRequest<?>> pendingRequests = OrderRequestAPI.pending(key);
        var projection = BufferProjection.project(
                storage, parsed, pendingRequests, scopes, localAttribution, origin);

        var unclaimedParsed = parsed.stream()
                .filter(entry -> !projection.isClaimedSlot(entry.item().slotIndex()))
                .toList();
        var parsedByProduct = Multimaps.index(unclaimedParsed, entry -> entry.info().getProductId());
        var storedByProduct = Multimaps.index(storage, Order::productId);
        var projectedByProduct = Multimaps.index(projection.projectedById().values(), Order::productId);
        var touched = Sets.union(
                Sets.union(parsedByProduct.keySet(), storedByProduct.keySet()),
                projection.settledByProduct().keySet());

        // ── Phase 1 for every touched product, first ─────────────────────────
        var matches = touched.stream()
                .map(id -> matchScreenEntries(
                        id, storedByProduct.get(id), projectedByProduct.get(id),
                        parsedByProduct.get(id), projection, origin))
                .toList();

        // Whole-screen slot map and active layout snapshot assembled from Phase 0–1 outputs.
        var onScreenBySlotBuilder = new HashMap<Integer, Order>(projection.settledOnScreenBySlot());
        var observedIds = new HashSet<UUID>();
        var layoutContext = new ArrayList<Order>(storage.size() + parsed.size());
        layoutContext.addAll(projection.settledAdditions());
        for (var match : matches) {
            onScreenBySlotBuilder.putAll(match.observedBySlot());

            match.observedById().forEach((id, order) -> {
                observedIds.add(id);
                layoutContext.add(order);
            });
        }
        layoutContext.addAll(Maps.filterKeys(projection.projectedById(), id -> !observedIds.contains(id)).values());

        Map<Integer, Order> onScreenBySlot = Map.copyOf(onScreenBySlotBuilder);
        List<Order> immutableLayoutContext = List.copyOf(layoutContext);

        // ── Phase 2–3 for every touched product ──────────────────────────────
        var staged = matches.stream()
                .map(match -> reconcileProduct(key, match, projection, onScreenBySlot, immutableLayoutContext, origin, scopes))
                .toList();

        // ── Phase 4: commit side effects and refresh RenderedOrdersAPI ───────
        var committed = commitAll(staged, origin, key);
        List<Order> finalOrders = committed != null ? committed : storage;

        Map<UUID, Order> finalById = Maps.uniqueIndex(finalOrders, Order::id);
        Map<Integer, Order> finalOnScreenBySlot = Map.copyOf(
                Maps.filterValues(
                        Maps.transformValues(onScreenBySlot, order -> finalById.get(order.id())),
                        order -> order != null && order.isActionable()));

        List<RenderedOrdersAPI.ParsedEntrySnapshot> parsedSnapshots = parsed.stream()
                .map(RenderedOrdersAPI.ParsedEntrySnapshot::from)
                .toList();
        List<RenderedOrdersAPI.RequestSnapshot> requestSnapshots = pendingRequests.stream()
                .map(RenderedOrdersAPI.RequestSnapshot::from)
                .toList();

        RenderedOrdersAPI.update(finalOnScreenBySlot, finalOrders, key, parsedSnapshots, requestSnapshots, screenId);
    }

    private static String screenPath(String kind, BazaarDataOrigin.OrdersScreen origin) {
        return kind + "(" + origin.screenId() + ")";
    }

    // ── Phase 0: Buffer projection ───────────────────────────────────────────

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

    /** A pending request fully settled in Phase 0 without needing Phase 1 matching. */
    private record SettledRequest(OrderRequest<?> request, OrderDelta<BazaarDataOrigin.OrdersScreen> delta) {
        String productId() {
            return request.productId();
        }

        void log(ProfileKey key, BazaarDataOrigin.OrdersScreen origin) {
            switch (delta) {
                case OrderDelta.Place<BazaarDataOrigin.OrdersScreen> place -> {
                    LOG.info("Placed via request [{}]: {}", request, place.order());
                    OrderResolutionAudit.record(
                            key,
                            OrdersScreenDataSource.class,
                            "Placed %s %s %dx".formatted(place.order().productId(), place.order().side(), place.order().originalAmount()),
                            screenPath("screen-request", origin),
                            place.order().describe());
                }

                case OrderDelta.Evict<BazaarDataOrigin.OrdersScreen> evict -> {
                    Order before = evict.before();
                    if (before.isOpen() && before.unfilledAmount() > 0) {
                        var transaction = TransactionType.of(before.side(), TransactionType.Method.ORDER);

                        LOG.debug("Book decrement: {} {} Δ{} @ {} (cancelled via request)",
                                transaction.getPriceType(), productId(), before.unfilledAmount(),
                                (Describable) () -> Describable.formatPrice(before.pricePerItem()));
                    }

                    LOG.info("Cancelled via request [{}]: {}", request, before);
                    OrderResolutionAudit.record(
                            key,
                            OrdersScreenDataSource.class,
                            "Cancelled %s %s".formatted(productId(), before.side()),
                            screenPath("screen-request", origin),
                            before.describe());
                }

                case OrderDelta.Update<BazaarDataOrigin.OrdersScreen> update -> {
                    LOG.info("Claimed via request [{}]: {}", request, update.after());
                    OrderResolutionAudit.record(
                            key,
                            OrdersScreenDataSource.class,
                            "Claimed %s %s".formatted(productId(), update.after().side()),
                            screenPath("screen-request", origin),
                            update.after().describe());
                }

                case OrderDelta.Swap<BazaarDataOrigin.OrdersScreen> swap -> {
                    String kind = swap.newSell().isVisible() ? "Flip swap" : "Off-screen flip swap";

                    LOG.info("{} [{}]: {} → {}", kind, request, swap.buyAfter(), swap.newSell());
                    OrderResolutionAudit.recordFlip(
                            key,
                            OrdersScreenDataSource.class,
                            kind + " " + productId(),
                            screenPath("screen-request", origin),
                            swap.buyAfter(),
                            swap.newSell());
                }

                default -> {}
            }
        }
    }

    /** Complete post-request layout state produced by Phase 0 before Phase 1 matching runs. */
    private record BufferProjection(
            Map<UUID, Order> projectedById,
            ImmutableListMultimap<String, Order> deferredByProduct,
            ImmutableListMultimap<String, SettledRequest> settledByProduct,
            Map<UUID, OrderRequest.Claim> onScreenClaimsByOrderId,
            Map<Integer, Order> settledOnScreenBySlot,
            List<Order> settledAdditions
    ) {
        private record VanishedFlip(OrderRequest.Flip request, Order liveBuy) {}

        List<SettledRequest> settledFor(String productId) {
            return settledByProduct.get(productId);
        }

        List<Order> deferredFor(String productId) {
            return deferredByProduct.get(productId);
        }

        @Nullable OrderRequest.Claim onScreenClaimFor(UUID orderId) {
            return onScreenClaimsByOrderId.get(orderId);
        }

        boolean isClaimedSlot(int slot) {
            return settledOnScreenBySlot.containsKey(slot);
        }

        boolean shouldFreezeClaim(UUID orderId, ParsedPageOrder entry) {
            return onScreenClaimsByOrderId.containsKey(orderId) && !entry.claimIsExact();
        }

        /**
         * Projects stored actionable orders forward through all evidenced pending requests, settling
         * realized removals and additions directly and running {@link OrdersPageLayout#reindexActive}
         * once when any layout change was realized.
         */
        static BufferProjection project(
                List<Order> storage,
                List<ParsedPageOrder> parsed,
                List<OrderRequest<?>> pendingRequests,
                RenderScopes scopes,
                OrderAttribution localAttribution,
                BazaarDataOrigin.OrdersScreen origin) {
            Map<UUID, Order> storedById = Maps.uniqueIndex(storage, Order::id);
            if (pendingRequests.isEmpty()) {
                return new BufferProjection(
                        Map.copyOf(Maps.filterValues(storedById, Order::isActionable)),
                        ImmutableListMultimap.of(), ImmutableListMultimap.of(), Map.of(), Map.of(), List.of());
            }

            var workingActive = new LinkedHashMap<UUID, Order>();
            Maps.filterValues(storedById, Order::isActionable).forEach(workingActive::put);

            var deferred = ImmutableListMultimap.<String, Order>builder();
            var settled = ImmutableListMultimap.<String, SettledRequest>builder();
            var onScreenClaims = new HashMap<UUID, OrderRequest.Claim>();
            var settledOnScreenBySlot = new HashMap<Integer, Order>();
            var settledAdditions = new ArrayList<Order>();
            var vanishedFlips = new ArrayList<VanishedFlip>();
            var pendingPlaces = new ArrayList<OrderRequest.Place>();
            boolean layoutChanged = false;

            // Pass 1: realize evidenced removals before additions.
            for (var request : pendingRequests) {
                if (request.expectsRejection()) continue;

                switch (request) {
                    case OrderRequest.Cancel cancel -> {
                        Order live = findLiveTarget(storedById, workingActive, cancel, origin);
                        if (live == null || !isAbsentFromScope(live, workingActive.values(), parsed, scopes)) continue;

                        workingActive.remove(live.id());
                        layoutChanged = true;
                        settled.put(cancel.productId(), new SettledRequest(cancel, OrderRequest.Cancel.compose(live, origin)));
                    }

                    case OrderRequest.Claim claim -> {
                        Order live = findLiveTarget(storedById, workingActive, claim, origin);
                        if (live == null) continue;

                        if (!isAbsentFromScope(live, workingActive.values(), parsed, scopes)) {
                            onScreenClaims.putIfAbsent(live.id(), claim);
                            continue;
                        }

                        workingActive.remove(live.id());
                        layoutChanged = true;

                        if (live.isFilled() && claim.covers(live)) {
                            settled.put(claim.productId(), new SettledRequest(claim, OrderRequest.Claim.compose(live, live.unclaimedFilled(), origin)));
                        } else {
                            deferred.put(live.productId(), OrdersPageLayout.demoteOffScreen(live));
                        }
                    }

                    case OrderRequest.Flip flip -> {
                        Order liveBuy = findLiveTarget(storedById, workingActive, flip, origin);
                        if (liveBuy == null || !isAbsentFromScope(liveBuy, workingActive.values(), parsed, scopes)) continue;

                        workingActive.remove(liveBuy.id());
                        layoutChanged = true;
                        vanishedFlips.add(new VanishedFlip(flip, liveBuy));
                    }

                    case OrderRequest.Place place -> pendingPlaces.add(place);
                }
            }

            // Pass 2: claim evidenced additions (Flip newSell, Place) directly or settle off-screen Flip.
            for (var vanishedFlip : vanishedFlips) {
                OrderRequest.Flip flip = vanishedFlip.request();
                Order liveBuy = vanishedFlip.liveBuy();
                double sellPriceValue = flip.validSellPrice().orElseThrow();
                PriceInfo sellPrice = PriceInfo.exact(sellPriceValue);

                OrderQuantity expectedFlipVolume = liveBuy.unclaimed().expandLower(liveBuy.fill().unconfirmedDelta());
                var matchedEntry = pickSurplusEntry(
                        flip.productId(), TransactionType.Side.SELL, expectedFlipVolume,
                        sellPrice, workingActive.values(),
                        parsed, settledOnScreenBySlot.keySet(), scopes);
                if (matchedEntry != null) {
                    Order newSell = materializePlaced(matchedEntry, flip.timestamp(), origin);
                    var swap = OrderRequest.Flip.compose(liveBuy, newSell, origin);

                    settled.put(flip.productId(), new SettledRequest(flip, swap));
                    settledOnScreenBySlot.put(matchedEntry.item().slotIndex(), newSell);
                    settledAdditions.add(newSell);

                    continue;
                }

                long crossed = OrderRequest.Flip.simulateCrossed(
                        BazaarDataRegistry.get(flip.productId()), sellPrice, liveBuy.unclaimedFilled());
                if (scopes.sell().isBeyondCapacity(flip.productId(), sellPriceValue, crossed >= liveBuy.unclaimedFilled())) {
                    var activeSnapshot = new ArrayList<Order>(workingActive.size() + settledAdditions.size());
                    activeSnapshot.addAll(workingActive.values());
                    activeSnapshot.addAll(settledAdditions);

                    var swap = OrderRequest.Flip.composeOffScreen(liveBuy, sellPrice, crossed, origin, activeSnapshot, localAttribution);

                    settled.put(flip.productId(), new SettledRequest(flip, swap));
                    settledAdditions.add(swap.newSell());
                } else {
                    deferred.put(liveBuy.productId(), OrdersPageLayout.demoteOffScreen(liveBuy));
                }
            }

            for (var place : pendingPlaces) {
                var placeInfo = place.validInfo().orElse(null);
                if (placeInfo == null) continue;

                var matchedEntry = pickSurplusEntry(
                        place.productId(), placeInfo.side(), OrderQuantity.exact(placeInfo.volume()),
                        placeInfo.price(), workingActive.values(),
                        parsed, settledOnScreenBySlot.keySet(), scopes);
                // Unlike Flip (whose vanished buy proves execution), an off-screen Place has no screen proof; leave it pending for chat.
                if (matchedEntry == null) continue;

                Order placedOrder = materializePlaced(matchedEntry, place.timestamp(), origin);
                var delta = OrderRequest.Place.<BazaarDataOrigin.OrdersScreen>compose(placedOrder);

                settled.put(place.productId(), new SettledRequest(place, delta));
                settledOnScreenBySlot.put(matchedEntry.item().slotIndex(), placedOrder);
                settledAdditions.add(placedOrder);
                layoutChanged = true;
            }

            Map<UUID, Order> projectedById;
            if (layoutChanged) {
                var layoutOrders = new ArrayList<Order>(workingActive.size() + settledAdditions.size());
                layoutOrders.addAll(workingActive.values());
                layoutOrders.addAll(settledAdditions);

                // Include settledAdditions so workingActive gets accurate row/slot offsets, then filter them back out
                // so reindexActive never overrides settled screen slots or clamped off-screen Flip positions.
                var reindexed = Maps.uniqueIndex(OrdersPageLayout.reindexActive(layoutOrders), Order::id);
                projectedById = Map.copyOf(Maps.filterKeys(reindexed, workingActive::containsKey));
            } else {
                projectedById = Map.copyOf(workingActive);
            }

            return new BufferProjection(
                    projectedById,
                    deferred.build(),
                    settled.build(),
                    Map.copyOf(onScreenClaims),
                    Map.copyOf(settledOnScreenBySlot),
                    List.copyOf(settledAdditions));
        }

        private static @Nullable ParsedPageOrder pickSurplusEntry(
                String productId,
                TransactionType.Side side,
                OrderQuantity expectedVolume,
                PriceInfo price,
                Collection<Order> workingActive,
                List<ParsedPageOrder> parsed,
                Set<Integer> claimedSlots,
                RenderScopes scopes) {
            var entries = parsed.stream()
                    .filter(entry -> !claimedSlots.contains(entry.item().slotIndex()))
                    .filter(entry -> matchesSignature(productId, side, expectedVolume, price,
                            entry.info().getProductId(), entry.info().side(), entry.info().getVolume(), entry.info().price(), entry.attribution()))
                    .sorted(Comparator.comparingInt(entry -> entry.item().slotIndex()))
                    .toList();
            if (entries.isEmpty()) return null;

            var freshEntries = entries.stream().filter(entry -> entry.expiry().isEmpty()).toList();
            if (freshEntries.isEmpty()) return null;

            var live = workingActive.stream()
                    .filter(order -> scopes.forSide(side).mayBePresent(order)
                            && matchesSignature(productId, side, expectedVolume, price,
                            order.productId(), order.side(), order.originalAmount(), order.price(), order.attribution()))
                    .toList();
            if (entries.size() <= live.size()) return null;

            // Prefer a fresh entry no live order can legally reconcile to (e.g. a new 0% order alongside a partial/filled sibling).
            var forcedNew = freshEntries.stream()
                    .filter(entry -> live.stream().noneMatch(order -> canReconcile(entry, order)))
                    .findFirst();
            if (forcedNew.isPresent()) return forcedNew.get();

            long liveFilled = live.stream().filter(Order::isFilled).count();
            long entryFilled = entries.stream().filter(entry -> entry.observedStatus().isFilled()).count();
            boolean pickFilled = entryFilled > liveFilled;

            var bucket = freshEntries.stream()
                    .filter(entry -> entry.observedStatus().isFilled() == pickFilled)
                    .toList();
            var candidates = bucket.isEmpty() ? freshEntries : bucket;
            int liveInBucket = (int) live.stream().filter(order -> order.isFilled() == pickFilled).count();

            return candidates.get(Math.min(liveInBucket, candidates.size() - 1));
        }

        private static Order materializePlaced(
                ParsedPageOrder entry, long placedAt, BazaarDataOrigin.OrdersScreen origin) {
            var info = entry.info();
            return new Order(
                    UUID.randomUUID(), info.getProductId(), info.side(), info.price(), info.getVolume(),
                    entry.fill(), OrderQuantity.Claimed.ZERO.reconciledWith(entry.claimable(), entry.fill(), entry.fill(), info.getVolume(), false),
                    new OrderSlotPosition.OnScreen(entry.item().slotIndex()), entry.observedStatus(),
                    placedAt, origin.observedAt(), entry.attribution(),
                    Optional.of(placedAt + Order.ORDER_EXPIRY_MS));
        }

        private static boolean matchesSignature(
                String productId, TransactionType.Side side, OrderQuantity expectedVolume, PriceInfo price,
                String candidateProductId, TransactionType.Side candidateSide, int candidateVolume,
                PriceInfo candidatePrice, OrderAttribution candidateAttribution) {
            return candidateProductId.equals(productId)
                    && candidateSide == side
                    && expectedVolume.contains(candidateVolume)
                    && candidatePrice.matches(price)
                    && !(candidateAttribution instanceof OrderAttribution.CoopPeer);
        }

        private static boolean isAbsentFromScope(
                Order target, Collection<Order> liveOrders, List<ParsedPageOrder> parsed, RenderScopes scopes) {
            var scope = scopes.forSide(target.side());
            if (!scope.contains(target)) return false;

            var equivalentInScope = liveOrders.stream()
                    .filter(order -> order.isEquivalentTo(target) && scope.contains(order))
                    .toList();

            long upperInScope = equivalentInScope.stream()
                    .filter(order -> order.confirmedFilledAmount() >= target.confirmedFilledAmount())
                    .count();
            if (parsed.stream().filter(entry -> canReconcile(entry, target)).count() < upperInScope) return true;
            if (upperInScope == equivalentInScope.size()) return false;

            return parsed.stream().filter(entry -> matchesIdentity(entry, target)).count() < equivalentInScope.size();
        }

        private static @Nullable Order findLiveTarget(
                Map<UUID, Order> storedById,
                Map<UUID, Order> liveById,
                OrderRequest.Targeted<?> request,
                BazaarDataOrigin.OrdersScreen origin) {
            Order requestTarget = request.target();
            if (storedById.containsKey(requestTarget.id())) return liveById.get(requestTarget.id());

            Order fallback = liveById.values().stream()
                    .filter(order -> order.isFilled() == requestTarget.isFilled())
                    .filter(order -> order.isEquivalentTo(requestTarget))
                    .min(Comparator.comparingLong(Order::placedAt))
                    .orElse(null);
            if (fallback != null) {
                Util.logMessage("%s — Request target stale [%s], resolved via fallback: %s"
                        .formatted(origin.describe(), request.describe(), fallback.describe()));
            }

            return fallback;
        }
    }

    // ── Phase 1: Screen matching ─────────────────────────────────────────────

    private record ProductMatch(
            String productId,
            Map<UUID, Order> storedById,
            Map<UUID, Order> projectedById,
            Map<UUID, Order> observedById,
            Map<Integer, Order> observedBySlot
    ) {
        MapDifference<UUID, Order> diff() {
            return Maps.difference(projectedById, observedById);
        }

        Order stored(UUID id) {
            return Objects.requireNonNull(storedById.get(id), () -> "Projected order missing from storedById: " + id);
        }
    }

    /**
     * Phase 1 for one product: matches parsed screen entries against projected orders.
     * Entries are visited in ascending fill-ceiling order ({@link ParsedPageOrder#fillCeiling})
     * so nested threshold compatibility avoids stranding higher-fill siblings on a shift.
     */
    private ProductMatch matchScreenEntries(
            String productId,
            List<Order> stored,
            List<Order> projected,
            List<ParsedPageOrder> entries,
            BufferProjection projection,
            BazaarDataOrigin.OrdersScreen origin) {
        Map<UUID, Order> storedById = Maps.uniqueIndex(stored, Order::id);
        Map<UUID, Order> projectedById = Maps.uniqueIndex(projected, Order::id);
        if (entries.isEmpty()) return new ProductMatch(productId, storedById, projectedById, Map.of(), Map.of());

        var bySlot = entries.stream().sorted(Comparator.comparingInt(entry -> entry.item().slotIndex())).toList();
        var slotRank = new IdentityHashMap<ParsedPageOrder, Integer>(bySlot.size());
        for (int i = 0; i < bySlot.size(); i++) slotRank.put(bySlot.get(i), i);

        var sorted = entries.stream()
                .sorted(Comparator
                        .comparing((ParsedPageOrder entry) -> entry.observedStatus().isFilled())
                        .thenComparingInt(ParsedPageOrder::fillCeiling)
                        .thenComparingInt(entry -> entry.item().slotIndex()))
                .toList();

        var matchedIds = new HashSet<UUID>();
        var unmatched = Maps.filterKeys(projectedById, id -> !matchedIds.contains(id));
        var observedById = new LinkedHashMap<UUID, Order>(sorted.size());

        for (var entry : sorted) {
            Order candidate = findMatch(unmatched, entry);
            if (candidate != null) {
                matchedIds.add(candidate.id());
                boolean freezeClaim = projection.shouldFreezeClaim(candidate.id(), entry);

                Order reconciled = reconcileExisting(candidate, entry, origin, freezeClaim);
                if (freezeClaim && candidate.claimed().reconciledWith(
                        entry.claimable(), entry.fill(), reconciled.fill().confirmed(), candidate.originalAmount(), false).amount() > candidate.claimedAmount()) {
                    LOG.debug("Deferred partial claim awaiting chat (inexact screen fill): {}",
                            reconciled);
                }

                observedById.put(candidate.id(), reconciled);
            } else {
                long placedAt = resolvePlacedAt(entry, origin, bySlot.size() - 1 - slotRank.get(entry));
                Order synthesized = synthesizeNew(entry, productId, origin, placedAt);
                observedById.put(synthesized.id(), synthesized);
            }
        }

        normalizeMonotonicPlacedAt(observedById);

        return new ProductMatch(productId, storedById, projectedById, Collections.unmodifiableMap(observedById), indexBySlot(observedById));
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
            Order found, ParsedPageOrder entry, BazaarDataOrigin.OrdersScreen origin, boolean freezeClaim) {
        OrderQuantity.Fill reconciledFill = found.fill().reconciledWith(entry.fill(), found.claimedAmount(), found.originalAmount());
        boolean allowDownwardCorrection = !isWithinChatSettleGrace(found, origin);
        OrderQuantity.Claimed reconciledClaimed = freezeClaim
                ? found.claimed()
                : found.claimed().reconciledWith(entry.claimable(), entry.fill(), reconciledFill.confirmed(), found.originalAmount(), allowDownwardCorrection);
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
            ProfileKey key,
            ProductMatch match,
            BufferProjection projection,
            Map<Integer, Order> onScreenBySlot,
            List<Order> layoutContext,
            BazaarDataOrigin.OrdersScreen origin,
            RenderScopes scopes) {
        String productId = match.productId();

        var diff = match.diff();

        var preserved = new ArrayList<Order>();
        var offScreen = new ArrayList<Order>();
        var unchanged = new ArrayList<Order>();
        var deferredIds = new HashSet<UUID>();
        var deltas = new ArrayList<OrderDelta<BazaarDataOrigin.OrdersScreen>>();
        var reconciledRequests = new ArrayList<OrderRequest<?>>();
        BookMutation<BazaarDataOrigin.OrdersScreen> mutation = BookMutation.none();

        // Phase 2a: Phase 0 settled requests (Place, Flip, Cancel, terminal Claim).
        for (var settled : projection.settledFor(productId)) {
            mutation = mutation.then(settled.delta().mutation());

            deltas.add(settled.delta());
            reconciledRequests.add(settled.request());

            settled.log(key, origin);
        }

        // Phase 2b: Phase 0 deferred targets (emit positional delta when demoted from OnScreen).
        for (var deferred : projection.deferredFor(productId)) {
            deferredIds.add(deferred.id());
            Order storedBefore = match.stored(deferred.id());
            if (!storedBefore.slotPosition().equals(deferred.slotPosition())) {
                deltas.add(OrderDelta.Update.of(storedBefore, deferred, BookMutation.none()));
            } else {
                preserved.add(deferred);
            }

            LOG.debug("Deferred request awaiting chat: {}", deferred);
        }

        // Phase 2c: entriesInCommon (matched as projected).
        unchanged.addAll(diff.entriesInCommon().values());

        // Phase 2d: entriesDiffering (matched with state or unexpected slot delta).
        for (var entry : diff.entriesDiffering().entrySet()) {
            UUID id = entry.getKey();
            Order projected = entry.getValue().leftValue();
            Order observed = entry.getValue().rightValue();
            Order storedBefore = match.stored(id);

            if (!observed.slotPosition().equals(storedBefore.slotPosition()) && !observed.slotPosition().equals(projected.slotPosition())) {
                LOG.debug("Reanchored {} → {}: {}",
                        storedBefore.slotPosition(), observed.slotPosition(), observed);
            }

            if (storedBefore.hasSameStateAs(observed)) {
                unchanged.add(storedBefore);
                continue;
            }

            mutation = mutation.then(reconcileUpdatedOrder(
                    key, storedBefore, observed, projection.onScreenClaimFor(id),
                    reconciledRequests, deltas, origin));
        }

        // Phase 3a: entriesOnlyOnLeft (unmatched non-request absences / off-screen).
        for (var entry : diff.entriesOnlyOnLeft().entrySet()) {
            UUID id = entry.getKey();
            Order projected = entry.getValue();
            Order storedBefore = match.stored(id);

            Order occupant = projected.slotPosition() instanceof OrderSlotPosition.OnScreen(int slot)
                    ? onScreenBySlot.get(slot) : null;
            boolean sameProductOccupant = occupant != null && occupant.productId().equals(productId);

            if (!scopes.forSide(projected.side()).contains(projected)) {
                if (occupant != null) {
                    var demoted = OrdersPageLayout.demoteOffScreen(storedBefore, layoutContext);
                    deltas.add(OrderDelta.Update.of(storedBefore, demoted, BookMutation.none()));

                    LOG.debug("Reanchored off-screen (out of render scope) — slot held by {}: {}",
                            occupant, demoted);
                } else {
                    if (projected.slotPosition().equals(storedBefore.slotPosition())) {
                        LOG.debug("Skipped — out of render scope: {}", projected);
                    }

                    offScreen.add(projected);
                }

                continue;
            }

            if (isWithinChatSettleGrace(storedBefore, origin)) {
                if (occupant != null) {
                    var demoted = OrdersPageLayout.demoteOffScreen(storedBefore, layoutContext);
                    deltas.add(OrderDelta.Update.of(storedBefore, demoted, BookMutation.none()));

                    LOG.debug("Reanchored off-screen (position only — inside grace window) — slot confirmed held by {}: {}",
                            occupant, demoted);
                } else {
                    preserved.add(projected);
                }

                continue;
            }

            if (storedBefore.isFilled()) {
                var update = OrderRequest.Claim.compose(storedBefore, storedBefore.unclaimedFilled(), origin);

                mutation = mutation.then(update.mutation());
                deltas.add(update);

                LOG.info("Auto-claimed {} units (left screen filled{}): {}",
                        storedBefore.unclaimedFilled(),
                        sameProductOccupant ? " — slot confirmed held by " + occupant.describe() : "",
                        storedBefore);
                OrderResolutionAudit.record(
                        key,
                        OrdersScreenDataSource.class,
                        "Auto-claimed %s %dx".formatted(storedBefore.productId(), storedBefore.unclaimedFilled()),
                        screenPath("screen-absence", origin),
                        storedBefore.describe());
            } else {
                mutation = mutation.then(evictCancelled(storedBefore, origin, deltas));

                LOG.info("Cancelled — {}{}: {}",
                        sameProductOccupant ? "slot confirmed held by a different order of this same product" : "disappeared from screen",
                        storedBefore.unclaimedFilled() > 0 ? " (" + storedBefore.unclaimedFilled() + " filled units claimed with it)" : "",
                        storedBefore);
                OrderResolutionAudit.record(
                        key,
                        OrdersScreenDataSource.class,
                        "Cancelled %s %s".formatted(storedBefore.productId(), storedBefore.side()),
                        screenPath("screen-absence", origin),
                        storedBefore.describe());
            }
        }

        // Phase 3b: entriesOnlyOnRight (untracked orders).
        for (var order : diff.entriesOnlyOnRight().values()) {
            deltas.add(new OrderDelta.Place<>(order, BookMutation.none()));

            LOG.info("Synthesized untracked order: {}", order);
            OrderResolutionAudit.record(
                    key,
                    OrdersScreenDataSource.class,
                    "Synthesized %s %s %dx".formatted(order.productId(), order.side(), order.originalAmount()),
                    screenPath("screen-synthesis", origin),
                    order.describe());
        }

        return stageCommit(match, mutation, deltas, reconciledRequests, preserved, offScreen, unchanged, deferredIds, origin);
    }

    private static BookMutation<BazaarDataOrigin.OrdersScreen> reconcileUpdatedOrder(
            ProfileKey key, Order before, Order after, @Nullable OrderRequest.Claim pendingClaim,
            List<OrderRequest<?>> reconciledRequests, List<OrderDelta<BazaarDataOrigin.OrdersScreen>> deltas,
            BazaarDataOrigin.OrdersScreen origin) {
        String productId = before.productId();

        boolean freshlyExpired = after.hasExpired() && !before.hasExpired();
        boolean filledMore = after.filledAmount() > before.filledAmount();
        boolean fillCorrected = after.filledAmount() < before.filledAmount();
        boolean claimedMore = after.claimedAmount() > before.claimedAmount();
        boolean claimedCorrected = after.claimedAmount() < before.claimedAmount();
        boolean pricedDifferently = before.hasKnownPrice() && after.hasKnownPrice()
                && Double.compare(before.pricePerItem(), after.pricePerItem()) != 0;
        boolean fillSettled = !before.fill().equals(after.fill());
        boolean priceSettled = !before.price().equals(after.price());

        if (claimedMore && pendingClaim != null) reconciledRequests.add(pendingClaim);

        var transaction = TransactionType.of(after.side(), TransactionType.Method.ORDER);
        var orderMutation = composeDiffBookMutation(before, after, transaction, origin, pricedDifferently, freshlyExpired, filledMore);

        if (freshlyExpired) {
            deltas.add(OrderDelta.Update.expiry(before, after, orderMutation));

            LOG.info("Expired (Δunfilled={} @ {} decremented from book): {}",
                    after.unfilledAmount(), Describable.formatPrice(after.pricePerItem()), after);
            OrderResolutionAudit.record(
                    key,
                    OrdersScreenDataSource.class,
                    "Expired %s %s".formatted(productId, after.side()),
                    screenPath("screen-diff", origin),
                    after.describe());
            if (before.isOpen() && after.unfilledAmount() > 0) {
                LOG.debug("Book decrement: {} {} Δ{} @ {} (order expired)",
                        transaction.getPriceType(), productId, after.unfilledAmount(),
                        (Describable) () -> Describable.formatPrice(after.pricePerItem()));
            }
        } else if (filledMore) {
            int filledDelta = after.filledAmount() - before.filledAmount();

            deltas.add(OrderDelta.Update.fill(before, after, orderMutation));

            String claimNote = claimedMore ? ", claim +" + (after.claimedAmount() - before.claimedAmount()) : "";

            LOG.info("Fill advanced {} → {} (Δ{}{}): {}",
                    before.fill(), after.fill(), filledDelta, claimNote, after);
            OrderResolutionAudit.record(
                    key,
                    OrdersScreenDataSource.class,
                    "Fill advanced %s %s +%d".formatted(productId, after.side(), filledDelta),
                    screenPath("screen-diff", origin),
                    after.describe());
            if (before.isOpen()) {
                LOG.debug("Book decrement: {} {} Δ{} @ {} (fill advance)",
                        transaction.getPriceType(), productId, filledDelta,
                        (Describable) () -> Describable.formatPrice(after.pricePerItem()));
            }
        } else if (fillCorrected) {
            int fillDelta = after.filledAmount() - before.filledAmount();
            String claimNote = claimedMore ? ", claim +" + (after.claimedAmount() - before.claimedAmount()) : "";

            deltas.add(OrderDelta.Update.of(before, after, orderMutation));

            LOG.info("Fill corrected {} → {} (Δ{}{}): {}",
                    before.fill(), after.fill(), fillDelta, claimNote, after);
            OrderResolutionAudit.record(
                    key,
                    OrdersScreenDataSource.class,
                    "Fill corrected %s %s %d".formatted(productId, after.side(), fillDelta),
                    screenPath("screen-diff", origin),
                    after.describe());
        } else if (claimedMore) {
            deltas.add(OrderDelta.Update.claim(before, after));

            int claimDelta = after.claimedAmount() - before.claimedAmount();
            LOG.info("Claim advanced {} → {} (Δ{}): {}",
                    before.claimedAmount(), after.claimedAmount(), claimDelta, after);
            OrderResolutionAudit.record(
                    key,
                    OrdersScreenDataSource.class,
                    "Claim advanced %s %s +%d".formatted(productId, after.side(), claimDelta),
                    screenPath("screen-diff", origin),
                    after.describe());
        } else if (claimedCorrected) {
            deltas.add(OrderDelta.Update.of(before, after, orderMutation));

            int claimDelta = after.claimedAmount() - before.claimedAmount();
            LOG.debug("Claim corrected {} → {} (Δ{}): {}",
                    before.claimedAmount(), after.claimedAmount(), claimDelta, after);
            OrderResolutionAudit.record(
                    key,
                    OrdersScreenDataSource.class,
                    "Claim corrected %s %s %+d".formatted(productId, after.side(), claimDelta),
                    screenPath("screen-diff", origin),
                    after.describe());
        } else {
            deltas.add(OrderDelta.Update.of(before, after, orderMutation));

            if (fillSettled) {
                LOG.debug("Fill settled {} → {}: {}", before.fill(), after.fill(), after);
            }
            if (priceSettled) {
                LOG.debug("Price settled {} → {} (exact={}): {}",
                        before.price(), after.price(), after.isPriceExact(), after);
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
                LOG.debug("Book re-priced: {} {} Δ{} @ {} → {}",
                        transaction.getPriceType(), before.productId(), before.unfilledAmount(),
                        (Describable) () -> Describable.formatPrice(before.pricePerItem()),
                        (Describable) () -> Describable.formatPrice(after.pricePerItem()));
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
        var evict = OrderRequest.Cancel.compose(order, origin);

        deltas.add(evict);

        if (order.isOpen() && order.unfilledAmount() > 0) {
            var transaction = TransactionType.of(order.side(), TransactionType.Method.ORDER);

            LOG.debug("Book decrement: {} {} Δ{} @ {} (evicted)",
                    transaction.getPriceType(), order.productId(), order.unfilledAmount(),
                    (Describable) () -> Describable.formatPrice(order.pricePerItem()));
        }

        return evict.mutation();
    }

    // ── Phase 3–4: Staging & commit boundary ─────────────────────────────────

    private record StagedCommit(
            String productId,
            List<Order> orders,
            List<OrderDelta<BazaarDataOrigin.OrdersScreen>> deltas,
            List<OrderRequest<?>> reconciledRequests,
            BookMutation<BazaarDataOrigin.OrdersScreen> mutation,
            BookMutation<BazaarDataOrigin.OrdersScreen> floorMutation,
            boolean orderChanged
    ) {}

    private StagedCommit stageCommit(
            ProductMatch match,
            BookMutation<BazaarDataOrigin.OrdersScreen> mutation,
            List<OrderDelta<BazaarDataOrigin.OrdersScreen>> deltas,
            List<OrderRequest<?>> reconciledRequests,
            List<Order> preserved,
            List<Order> offScreen,
            List<Order> unchanged,
            Set<UUID> deferredIds,
            BazaarDataOrigin.OrdersScreen origin) {
        var next = new ArrayList<Order>(preserved.size() + offScreen.size() + unchanged.size() + deltas.size());

        next.addAll(preserved);
        next.addAll(offScreen);
        next.addAll(unchanged);

        for (var delta : deltas) {
            Order result = delta.result();
            if (result != null) next.add(result);
        }

        var openForFloor = next.stream().filter(Order::isOpen).filter(order -> !deferredIds.contains(order.id())).toList();
        var reconciledDeltas = OrderDelta.reconcileWithBook(deltas, openForFloor);
        var reconciledMutation = reconciledDeltas.equals(deltas)
                ? mutation
                : reconciledDeltas.stream()
                        .map(OrderDelta::mutation)
                        .reduce(BookMutation.none(), BookMutation::then);
        var floorMutation = affirmBookFloors(openForFloor, origin);

        boolean orderChanged = !reconciledDeltas.isEmpty() || !Maps.difference(
                Maps.filterValues(match.storedById(), Order::isActionable),
                Maps.uniqueIndex(next, Order::id)
        ).areEqual();

        if (!reconciledDeltas.isEmpty() && LOG.isDebugEnabled()) {
            long placed = reconciledDeltas.stream().filter(it -> it instanceof OrderDelta.Place).count();
            long swapped = reconciledDeltas.stream().filter(it -> it instanceof OrderDelta.Swap).count();
            long evicted = reconciledDeltas.stream().filter(it -> it instanceof OrderDelta.Evict).count();
            long expired = reconciledDeltas.stream().filter(it -> it instanceof OrderDelta.Update update && update.after().hasExpired() && !update.before().hasExpired()).count();
            long updated = reconciledDeltas.stream().filter(it -> it instanceof OrderDelta.Update update && !(update.after().hasExpired() && !update.before().hasExpired())).count();

            LOG.debug("{} staged: Δ{} placed, Δ{} swapped, Δ{} evicted, Δ{} updated, Δ{} expired",
                    match.productId(), placed, swapped, evicted, updated, expired);
        }

        return new StagedCommit(match.productId(), next, List.copyOf(reconciledDeltas), List.copyOf(reconciledRequests), reconciledMutation, floorMutation, orderChanged);
    }

    /**
     * Applies every staged {@link BookMutation}, persists storage atomically when orders changed,
     * settles {@link FillInference} for non-floor book changes, reconciles matched requests, and
     * posts events.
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

        var reconciledIds = staged.stream()
                .flatMap(commit -> commit.reconciledRequests().stream())
                .map(OrderRequest::id)
                .toList();
        if (!reconciledIds.isEmpty()) {
            OrderRequestAPI.reconcileAll(key, reconciledIds, origin, OrdersScreenDataSource.class);
        }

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