package com.github.mkram17.bazaarutils.data.bazaar.sources.gui;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.RenderedOrdersAPI;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataRegistry;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataSource;
import com.github.mkram17.bazaarutils.data.bazaar.DataSource;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.BookMutation;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderDelta;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderResolutionAudit;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderSettlement;
import com.github.mkram17.bazaarutils.data.stored.ProfileFlagsStorage;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.utils.bazaar.components.PageOrderParser;
import com.github.mkram17.bazaarutils.utils.bazaar.components.order.ParsedPageOrder;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OrdersPageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrdersPageGrid;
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
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.helpers.McPlayer;

import java.util.*;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * Reconciles all tracked orders against the live Orders page on each container load.
 *
 * <p>The screen is the authoritative source for: order existence (absent orders within
 * the rendered {@link OrdersPageGrid.RenderScope} past the grace window — or explained
 * directly by a pending {@link OrderRequest} — are settled/evicted), container slot
 * position (stamped directly; off-screen demotions positioned via
 * {@link OrdersPageGrid#demoteOffScreen}), fill and claim counts (floor only; stored
 * value never regressed), and newly observed orders (synthesized when no stored match
 * explains them).
 *
 * <p>Resolution runs in four phases before any external mutation. Phase 0
 * ({@link BufferProjection#project}) projects stored orders forward through evidenced
 * pending requests into one reindexed active map. Phase 1 ({@link #matchScreenEntries})
 * matches screen entries against projected state; its per-product outputs are assembled
 * into a single slot map and layout snapshot in {@link #onContainerLoaded}. Phase 2–3
 * ({@link #reconcileProduct} → {@link #stageCommit}) diffs projected vs. observed via
 * {@link Maps#difference} and stages pure deltas and floor mutations. Phase 4
 * ({@link #commitAll}) delegates book settlement and storage persistence to
 * {@link OrderSettlement}, reconciles requests, and posts events.
 */
@DataSource
public final class OrdersScreenDataSource implements BazaarDataSource {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OrdersScreenDataSource.class);

    /**
     * Minimum age of the last update, in milliseconds, before a stored order can be evicted by
     * screen absence. Guards against the race where a chat event (fill, claim, cancel) stamps
     * {@code lastUpdatedAt} right before the container-loaded event fires.
     */
    private static final long EVICTION_GRACE_MS = 600L;

    private final @NotNull LongSupplier clock;

    public OrdersScreenDataSource() {
        this(System::currentTimeMillis);
    }

    OrdersScreenDataSource(@NotNull LongSupplier clock) {
        this.clock = clock;
    }

    /**
     * Reconciles every product's tracked orders against this tick's Orders page render.
     */
    @Subscription(priority = Priority.HIGHEST)
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(BazaarScreenType.ORDERS_PAGE)
    private void onContainerLoaded(@NotNull ContainerLoadedEvent event) {
        String screenId = ScreenManager.getInstance().currentScreenId().orElse(ScreenManager.UNKNOWN_SCREEN_ID);
        var origin = new BazaarDataOrigin.OrdersScreen(clock.getAsLong(), screenId);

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
        OrderAttribution localAttribution = OrderAttribution.self(isKnownCoop || observedCoop);

        long unparsedOccupied = items.stream()
                .filter(item -> !item.isEmpty())
                .filter(item -> OrdersPageLayout.isOrderSlot(item.slotIndex(), event.getContainerSlots().size()))
                .count() - parsed.size();

        if (unparsedOccupied > 0) {
            LOG.warn("{} — RenderScopes degraded to None ({} unparsed occupied order slot(s))",
                    origin, unparsedOccupied);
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
        var onScreenBySlotBuilder = new Int2ObjectOpenHashMap<Order>(projection.settledOnScreenBySlot());
        var observedIds = new HashSet<UUID>();
        var layoutContext = new ArrayList<Order>(storage.size() + parsed.size());
        layoutContext.addAll(projection.settledAdditions());
        layoutContext.addAll(projection.deferredByProduct().values());
        for (var match : matches) {
            onScreenBySlotBuilder.putAll(match.observedBySlot());

            match.observedById().forEach((id, order) -> {
                observedIds.add(id);
                layoutContext.add(order);
            });
        }
        layoutContext.addAll(Maps.filterKeys(projection.projectedById(), id -> !observedIds.contains(id)).values());

        Int2ObjectMap<Order> onScreenBySlot = onScreenBySlotBuilder.isEmpty()
                ? Int2ObjectMaps.emptyMap()
                : Int2ObjectMaps.unmodifiable(onScreenBySlotBuilder);
        List<Order> immutableLayoutContext = List.copyOf(layoutContext);

        // ── Phase 2–3 for every touched product ──────────────────────────────
        var staged = matches.stream()
                .map(match -> reconcileProduct(key, match, projection, onScreenBySlot, immutableLayoutContext, origin, scopes))
                .toList();

        // ── Phase 4: commit side effects and refresh RenderedOrdersAPI ───────
        var committed = commitAll(staged, origin, key);
        List<Order> finalOrders = committed != null ? committed : storage;

        Map<UUID, Order> finalById = Maps.uniqueIndex(finalOrders, Order::id);
        var finalOnScreenBySlot = new Int2ObjectOpenHashMap<Order>(onScreenBySlot.size());
        for (var entry : Int2ObjectMaps.fastIterable(onScreenBySlot)) {
            Order resolved = finalById.get(entry.getValue().id());
            if (resolved != null && resolved.isActionable()) {
                finalOnScreenBySlot.put(entry.getIntKey(), resolved);
            }
        }

        List<RenderedOrdersAPI.ParsedEntrySnapshot> parsedSnapshots = parsed.stream()
                .map(RenderedOrdersAPI.ParsedEntrySnapshot::from)
                .toList();
        List<RenderedOrdersAPI.RequestSnapshot> requestSnapshots = pendingRequests.stream()
                .map(RenderedOrdersAPI.RequestSnapshot::from)
                .toList();

        RenderedOrdersAPI.update(finalOnScreenBySlot, finalOrders, key, parsedSnapshots, requestSnapshots, screenId, event.getTitle());
    }

    private static @NotNull String screenPath(@NotNull String kind, @NotNull BazaarDataOrigin.OrdersScreen origin) {
        return kind + "(" + origin.screenId() + ")";
    }

    // ── Phase 0: Buffer projection ───────────────────────────────────────────

    /** Per-side {@link OrdersPageGrid.RenderScope} derived from this tick's screen entries. */
    private record RenderScopes(@NotNull OrdersPageGrid.RenderScope buy, @NotNull OrdersPageGrid.RenderScope sell) {
        @NotNull OrdersPageGrid.RenderScope forSide(@NotNull TransactionType.Side side) {
            return side == TransactionType.Side.BUY ? buy : sell;
        }

        static @NotNull RenderScopes of(@NotNull List<ParsedPageOrder> parsed, boolean reliable) {
            var buys = parsed.stream().filter(entry -> entry.info().side() == TransactionType.Side.BUY).toList();
            var sells = parsed.stream().filter(entry -> entry.info().side() == TransactionType.Side.SELL).toList();

            Function<ParsedPageOrder, OrdersPageGrid.RenderScope.@Nullable UpTo> boundaryOf =
                    entry -> new OrdersPageGrid.RenderScope.UpTo(
                            entry.info().side(),
                            entry.info().getProductId(),
                            entry.info().getPricePerItem(),
                            entry.observedStatus().isFilled());

            return new RenderScopes(
                    OrdersPageGrid.RenderScope.of(TransactionType.Side.BUY, reliable, buys, sells.size(), boundaryOf),
                    OrdersPageGrid.RenderScope.of(TransactionType.Side.SELL, reliable, sells, buys.size(), boundaryOf));
        }
    }

    /** A pending request fully settled in Phase 0 without needing Phase 1 matching. */
    private record SettledRequest(@NotNull OrderRequest<?> request, @NotNull OrderDelta<BazaarDataOrigin.OrdersScreen> delta) {
        @NotNull String productId() {
            return request.productId();
        }

        void log(@NotNull ProfileKey key, @NotNull BazaarDataOrigin.OrdersScreen origin, @NotNull OrderResolutionAudit.Batch auditBatch) {
            switch (delta) {
                case OrderDelta.Place<BazaarDataOrigin.OrdersScreen> place -> {
                    LOG.debug("Placed via request [{}]: {}", request, place.order());
                    auditBatch.record(
                            key,
                            OrdersScreenDataSource.class,
                            "Placed %dx".formatted(place.order().originalAmount()),
                            screenPath("screen-request", origin),
                            place.order());
                }

                case OrderDelta.Evict<BazaarDataOrigin.OrdersScreen> evict -> {
                    Order before = evict.before();
                    logBookDecrement(before, origin, "cancelled via request");

                    LOG.debug("Cancelled via request [{}]: {}", request, before);
                    auditBatch.record(
                            key,
                            OrdersScreenDataSource.class,
                            "Cancelled",
                            screenPath("screen-request", origin),
                            before);
                }

                case OrderDelta.Update<BazaarDataOrigin.OrdersScreen> update -> {
                    LOG.debug("Claimed via request [{}]: {}", request, update.after());
                    auditBatch.record(
                            key,
                            OrdersScreenDataSource.class,
                            "Claimed",
                            screenPath("screen-request", origin),
                            update.after());
                }

                case OrderDelta.Swap<BazaarDataOrigin.OrdersScreen> swap -> {
                    String kind = swap.newSell().isVisible() ? "Flip swap" : "Off-screen flip swap";

                    LOG.debug("{} [{}]: {} → {}", kind, request, swap.buyAfter(), swap.newSell());
                    auditBatch.recordFlip(
                            key,
                            OrdersScreenDataSource.class,
                            kind,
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
            @NotNull Map<UUID, Order> projectedById,
            @NotNull ImmutableListMultimap<String, Order> deferredByProduct,
            @NotNull ImmutableListMultimap<String, SettledRequest> settledByProduct,
            @NotNull Map<UUID, OrderRequest.Claim> onScreenClaimsByOrderId,
            @NotNull Int2ObjectMap<Order> settledOnScreenBySlot,
            @NotNull List<Order> settledAdditions
    ) {
        private record VanishedFlip(@NotNull OrderRequest.Flip request, @NotNull Order liveBuy) {}

        @NotNull List<SettledRequest> settledFor(@NotNull String productId) {
            return settledByProduct.get(productId);
        }

        @NotNull List<Order> deferredFor(@NotNull String productId) {
            return deferredByProduct.get(productId);
        }

        @Nullable OrderRequest.Claim onScreenClaimFor(@NotNull UUID orderId) {
            return onScreenClaimsByOrderId.get(orderId);
        }

        boolean isClaimedSlot(int slot) {
            return settledOnScreenBySlot.containsKey(slot);
        }

        boolean shouldFreezeClaim(@NotNull UUID orderId, @NotNull ParsedPageOrder entry) {
            return onScreenClaimsByOrderId.containsKey(orderId) && !entry.claimIsExact();
        }

        /**
         * Projects stored actionable orders forward through all evidenced pending requests, settling
         * realized removals and additions directly and running {@link OrdersPageGrid#reindexActive}
         * once when any layout change was realized.
         */
        static @Nullable BufferProjection project(
                @NotNull List<Order> storage,
                @NotNull List<ParsedPageOrder> parsed,
                @NotNull List<OrderRequest<?>> pendingRequests,
                @NotNull RenderScopes scopes,
                @NotNull OrderAttribution localAttribution,
                @NotNull BazaarDataOrigin.OrdersScreen origin) {
            Map<UUID, Order> storedById = Maps.uniqueIndex(storage, Order::id);
            if (pendingRequests.isEmpty()) {
                return new BufferProjection(
                        Map.copyOf(Maps.filterValues(storedById, Order::isActionable)),
                        ImmutableListMultimap.of(), ImmutableListMultimap.of(), Map.of(), Int2ObjectMaps.emptyMap(), List.of());
            }

            var workingActive = new LinkedHashMap<UUID, Order>();
            Maps.filterValues(storedById, Order::isActionable).forEach(workingActive::put);

            var deferredRaw = new ArrayList<Order>();
            var settled = ImmutableListMultimap.<String, SettledRequest>builder();
            var onScreenClaims = new HashMap<UUID, OrderRequest.Claim>();
            var settledOnScreenBySlot = new Int2ObjectOpenHashMap<Order>();
            var settledAdditions = new ArrayList<Order>();
            var vanishedFlips = new ArrayList<VanishedFlip>();
            var pendingPlaces = new ArrayList<OrderRequest.Place>();
            boolean layoutChanged = false;

            // Pass 1: realize evidenced removals before additions.
            for (var request : pendingRequests) {
                if (request.expectsRejection()) continue;

                switch (request) {
                    case OrderRequest.Cancel cancel -> {
                        Order live = findLiveTarget(storedById, workingActive, cancel);
                        if (live == null || !isAbsentFromScope(live, workingActive.values(), parsed, scopes)) continue;

                        workingActive.remove(live.id());
                        layoutChanged = true;
                        settled.put(cancel.productId(), new SettledRequest(cancel, OrderRequest.Cancel.compose(live, origin)));
                    }

                    case OrderRequest.Claim claim -> {
                        Order live = findLiveTarget(storedById, workingActive, claim);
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
                            deferredRaw.add(live);
                        }
                    }

                    case OrderRequest.Flip flip -> {
                        Order liveBuy = findLiveTarget(storedById, workingActive, flip);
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

                UnitCount expectedFlipVolume = liveBuy.progress().confirmedUnclaimed().spanWith(liveBuy.progress().predictedUnclaimed());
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
                    deferredRaw.add(liveBuy);
                }
            }

            for (var place : pendingPlaces) {
                var placeInfo = place.validInfo().orElse(null);
                if (placeInfo == null) continue;

                var matchedEntry = pickSurplusEntry(
                        place.productId(), placeInfo.side(), UnitCount.exact(placeInfo.volume()),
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

            var layoutOrders = (layoutChanged || !deferredRaw.isEmpty())
                    ? new ArrayList<Order>(workingActive.size() + settledAdditions.size() + deferredRaw.size())
                    : null;
            if (layoutOrders != null) {
                layoutOrders.addAll(workingActive.values());
                layoutOrders.addAll(settledAdditions);
                layoutOrders.addAll(deferredRaw);
            }

            Map<UUID, Order> projectedById;
            if (layoutChanged) {
                // Include settledAdditions and deferredRaw so workingActive gets accurate row/slot offsets,
                // then filter them back out so reindexActive never overrides settled or deferred positions.
                var reindexed = Maps.uniqueIndex(OrdersPageGrid.reindexActive(layoutOrders), Order::id);
                projectedById = Map.copyOf(Maps.filterKeys(reindexed, workingActive::containsKey));
            } else {
                projectedById = Map.copyOf(workingActive);
            }

            var deferred = ImmutableListMultimap.<String, Order>builder();
            for (var live : deferredRaw) {
                deferred.put(live.productId(), OrdersPageGrid.demoteOffScreen(live, layoutOrders));
            }

            return new BufferProjection(
                    projectedById,
                    deferred.build(),
                    settled.build(),
                    Map.copyOf(onScreenClaims),
                    settledOnScreenBySlot.isEmpty() ? Int2ObjectMaps.emptyMap() : Int2ObjectMaps.unmodifiable(settledOnScreenBySlot),
                    List.copyOf(settledAdditions));
        }

        private static @Nullable ParsedPageOrder pickSurplusEntry(
                @NotNull String productId,
                @NotNull TransactionType.Side side,
                @NotNull UnitCount expectedVolume,
                @NotNull PriceInfo price,
                @NotNull Collection<Order> workingActive,
                @NotNull List<ParsedPageOrder> parsed,
                @NotNull IntSet claimedSlots,
                @NotNull RenderScopes scopes) {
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

        private static @NotNull Order materializePlaced(
                @NotNull ParsedPageOrder entry, long placedAt, @NotNull BazaarDataOrigin.OrdersScreen origin) {
            return buildObservedOrder(entry, placedAt, OptionalLong.of(placedAt + Order.ORDER_EXPIRY_MS), origin);
        }

        private static boolean matchesSignature(
                @NotNull String productId, @NotNull TransactionType.Side side, @NotNull UnitCount expectedVolume, @NotNull PriceInfo price,
                @NotNull String candidateProductId, @NotNull TransactionType.Side candidateSide, int candidateVolume,
                @NotNull PriceInfo candidatePrice, @NotNull OrderAttribution candidateAttribution) {
            return candidateProductId.equals(productId)
                    && candidateSide == side
                    && expectedVolume.contains(candidateVolume)
                    && candidatePrice.matches(price)
                    && !(candidateAttribution instanceof OrderAttribution.CoopPeer);
        }

        private static boolean isAbsentFromScope(
                @NotNull Order target, @NotNull Collection<Order> liveOrders, @NotNull List<ParsedPageOrder> parsed, @NotNull RenderScopes scopes) {
            var scope = scopes.forSide(target.side());
            if (!scope.contains(target)) return false;

            var equivalentInScope = liveOrders.stream()
                    .filter(order -> order.isEquivalentTo(target) && scope.contains(order))
                    .toList();

            long upperInScope = equivalentInScope.stream()
                    .filter(order -> order.progress().confirmedFilledAmount() >= target.progress().confirmedFilledAmount())
                    .count();
            if (parsed.stream().filter(entry -> canReconcile(entry, target)).count() < upperInScope) return true;
            if (upperInScope == equivalentInScope.size()) return false;

            return parsed.stream().filter(entry -> matchesIdentity(entry, target)).count() < equivalentInScope.size();
        }

        private static @Nullable Order findLiveTarget(
                @NotNull Map<UUID, Order> storedById,
                @NotNull Map<UUID, Order> liveById,
                @NotNull OrderRequest.Targeted<?> request) {
            Order requestTarget = request.target();
            if (storedById.containsKey(requestTarget.id())) return liveById.get(requestTarget.id());

            Order fallback = liveById.values().stream()
                    .filter(order -> order.isFilled() == requestTarget.isFilled())
                    .filter(order -> order.isEquivalentTo(requestTarget))
                    .min(Comparator.comparingLong(Order::placedAt))
                    .orElse(null);
            if (fallback != null) {
                LOG.warn("Request target stale [{}], resolved via fallback: {}", request, fallback);
            }

            return fallback;
        }
    }

    // ── Phase 1: Screen matching ─────────────────────────────────────────────

    private record ProductMatch(
            @NotNull String productId,
            @NotNull Map<UUID, Order> storedById,
            @NotNull Map<UUID, Order> projectedById,
            @NotNull Map<UUID, Order> observedById,
            @NotNull Int2ObjectMap<Order> observedBySlot
    ) {
        @NotNull MapDifference<UUID, Order> diff() {
            return Maps.difference(projectedById, observedById);
        }

        @NotNull Order stored(@NotNull UUID id) {
            return Objects.requireNonNull(storedById.get(id), () -> "Projected order missing from storedById: " + id);
        }
    }

    /**
     * Phase 1 for one product: matches parsed screen entries against projected orders.
     * Entries are visited in ascending fill-ceiling order ({@link ParsedPageOrder#fillCeiling})
     * so nested threshold compatibility avoids stranding higher-fill siblings on a shift.
     */
    private @NotNull ProductMatch matchScreenEntries(
            @NotNull String productId,
            @NotNull List<Order> stored,
            @NotNull List<Order> projected,
            @NotNull List<ParsedPageOrder> entries,
            @NotNull BufferProjection projection,
            @NotNull BazaarDataOrigin.OrdersScreen origin) {
        Map<UUID, Order> storedById = Maps.uniqueIndex(stored, Order::id);
        Map<UUID, Order> projectedById = Maps.uniqueIndex(projected, Order::id);
        if (entries.isEmpty()) return new ProductMatch(productId, storedById, projectedById, Map.of(), Int2ObjectMaps.emptyMap());

        var bySlot = entries.stream().sorted(Comparator.comparingInt(entry -> entry.item().slotIndex())).toList();
        var slotRank = new Reference2IntOpenHashMap<ParsedPageOrder>(bySlot.size());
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
                if (freezeClaim && candidate.progress().reconcileScreen(
                        entry.fill(), entry.claimable(), candidate.originalAmount(), false, false).claimedAmount() > candidate.claimedAmount()) {
                    LOG.debug("Deferred partial claim awaiting chat (inexact screen fill): {}",
                            reconciled);
                }

                observedById.put(candidate.id(), reconciled);
            } else {
                long placedAt = resolvePlacedAt(entry, origin, bySlot.size() - 1 - slotRank.getInt(entry));
                Order synthesized = buildObservedOrder(entry, placedAt, entry.expiresAt(), origin);
                observedById.put(synthesized.id(), synthesized);
            }
        }

        normalizeMonotonicPlacedAt(observedById);

        return new ProductMatch(productId, storedById, projectedById, Collections.unmodifiableMap(observedById), indexBySlot(observedById));
    }

    private record DisplayTieGroup(@NotNull TransactionType.Side side, long priceBits) {
        static @NotNull DisplayTieGroup of(@NotNull Order order) {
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
    private static void normalizeMonotonicPlacedAt(@NotNull Map<UUID, Order> observedById) {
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

                LOG.debug("Normalized inverted placedAt ({} → {} for {} before {}): {}",
                        earlier.placedAt(), corrected, earlier.slotPosition(), later.slotPosition(), updated);
            }
        }
    }

    /**
     * Lazy tiered match: slot+exact → slot+fuzzy → exact → compatible → {@code Unknown}.
     */
    private static @Nullable Order findMatch(@NotNull Map<UUID, Order> candidates, @NotNull ParsedPageOrder entry) {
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

    private static boolean isWithinChatSettleGrace(@NotNull Order order, @NotNull BazaarDataOrigin.OrdersScreen origin) {
        return (origin.observedAt() - order.lastUpdatedAt()) < EVICTION_GRACE_MS;
    }

    /**
     * Advances a matched order's state from its screen entry, returning the original
     * reference when no field changed (relied upon by {@link Maps#difference}).
     */
    private static @NotNull Order reconcileExisting(
            @Nullable Order found, @NotNull ParsedPageOrder entry, @NotNull BazaarDataOrigin.OrdersScreen origin, boolean freezeClaim) {
        boolean allowDownwardCorrection = !isWithinChatSettleGrace(found, origin);
        OrderProgress reconciledProgress = found.progress().reconcileScreen(
                entry.fill(), entry.claimable(), found.originalAmount(), freezeClaim, allowDownwardCorrection);
        OrderStatus reconciledStatus = found.status().reconciledWith(
                found.progress(), reconciledProgress, found.originalAmount(), entry.expired(), origin.observedAt());

        OptionalLong reconciledExpiresAt = found.expiresAt();
        var obs = entry.expiry().orElse(null);
        if (obs != null && (found.expiresAt().isEmpty()
                || (obs.precision() != ParsedPageOrder.ExpiryPrecision.EXPIRED
                && Math.abs(obs.expiresAt() - found.expiresAt().getAsLong()) > obs.precision().windowMs()))) {
            reconciledExpiresAt = OptionalLong.of(obs.expiresAt());
        }

        long reconciledPlacedAt = (entry.expiresAt().isPresent() && found.expiresAt().isEmpty())
                ? entry.expiresAt().getAsLong() - Order.ORDER_EXPIRY_MS : found.placedAt();
        OrderAttribution reconciledAttribution = found.attribution().reconciledWith(entry.attribution());
        PriceInfo reconciledPrice = found.price().isExact() ? found.price() : entry.info().price();

        boolean stateChanged = !found.progress().equals(reconciledProgress)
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
                reconciledProgress, new OrderSlotPosition.OnScreen(entry.item().slotIndex()),
                reconciledStatus, reconciledPlacedAt, stateChanged ? origin.observedAt() : found.lastUpdatedAt(),
                reconciledAttribution, reconciledExpiresAt);
    }

    private static @NotNull Order buildObservedOrder(
            @NotNull ParsedPageOrder entry, long placedAt, @NotNull OptionalLong expiresAt, @NotNull BazaarDataOrigin.OrdersScreen origin) {
        var info = entry.info();

        return new Order(
                UUID.randomUUID(), info.getProductId(), info.side(), info.price(), info.getVolume(),
                OrderProgress.fromScreen(entry.fill(), entry.claimable(), info.getVolume()),
                new OrderSlotPosition.OnScreen(entry.item().slotIndex()), entry.observedStatus(),
                placedAt, origin.observedAt(), entry.attribution(), expiresAt);
    }

    private static boolean matchesIdentity(@NotNull ParsedPageOrder entry, @NotNull Order order) {
        return matchesIdentity(entry, order, true);
    }

    private static boolean matchesIdentity(@NotNull ParsedPageOrder entry, @NotNull Order order, boolean requireKnownPrice) {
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

    private static boolean canReconcile(@NotNull ParsedPageOrder entry, @NotNull Order order) {
        return canReconcile(entry, order, true);
    }

    private static boolean canReconcileUnknown(@NotNull ParsedPageOrder entry, @NotNull Order order) {
        return canReconcile(entry, order, false);
    }

    private static boolean canReconcile(@NotNull ParsedPageOrder entry, @NotNull Order order, boolean requireKnownPrice) {
        return matchesIdentity(entry, order, requireKnownPrice)
                && (!(order.isFilled() && order.progress().isConfirmed()) || entry.observedStatus().isFilled())
                && order.canHaveAdvancedTo(entry.fill());
    }

    private static long resolvePlacedAt(@NotNull ParsedPageOrder entry, @NotNull BazaarDataOrigin.OrdersScreen origin, long staggerOffset) {
        long base = entry.expiresAt().isPresent()
                ? entry.expiresAt().getAsLong() - Order.ORDER_EXPIRY_MS
                : origin.observedAt();

        return base - staggerOffset;
    }

    private static @NotNull Int2ObjectMap<Order> indexBySlot(@NotNull Map<UUID, Order> observedById) {
        var bySlot = new Int2ObjectOpenHashMap<Order>(observedById.size());

        for (var order : observedById.values()) {
            if (order.slotPosition() instanceof OrderSlotPosition.OnScreen(int slot)) bySlot.put(slot, order);
        }

        return bySlot.isEmpty() ? Int2ObjectMaps.emptyMap() : Int2ObjectMaps.unmodifiable(bySlot);
    }

    // ── Phase 2–3: Pure per-product diff & staging ───────────────────────────

    private @Nullable StagedCommit reconcileProduct(
            @NotNull ProfileKey key,
            @NotNull ProductMatch match,
            @NotNull BufferProjection projection,
            @NotNull Int2ObjectMap<Order> onScreenBySlot,
            @NotNull List<Order> layoutContext,
            @NotNull BazaarDataOrigin.OrdersScreen origin,
            @NotNull RenderScopes scopes) {
        String productId = match.productId();

        var diff = match.diff();

        var preserved = new ArrayList<Order>();
        var offScreen = new ArrayList<Order>();
        var unchanged = new ArrayList<Order>();
        var deferredIds = new HashSet<UUID>();
        var deltas = new ArrayList<OrderDelta<BazaarDataOrigin.OrdersScreen>>();
        var reconciledRequests = new ArrayList<OrderRequest<?>>();
        var syntheticReconciled = new ArrayList<OrderRequest<?>>();
        var auditBatch = OrderResolutionAudit.newBatch();

        // Phase 2a: Phase 0 settled requests (Place, Flip, Cancel, terminal Claim).
        for (var settled : projection.settledFor(productId)) {
            deltas.add(settled.delta());
            reconciledRequests.add(settled.request());

            settled.log(key, origin, auditBatch);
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

            reconcileUpdatedOrder(
                    key, storedBefore, observed, projection.onScreenClaimFor(id),
                    reconciledRequests, deltas, auditBatch, origin);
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
                    var demoted = OrdersPageGrid.demoteOffScreen(storedBefore, layoutContext);
                    if (!demoted.equals(storedBefore)) {
                        deltas.add(OrderDelta.Update.of(storedBefore, demoted, BookMutation.none()));

                        LOG.debug("Reanchored off-screen (out of render scope) — slot held by {}: {}",
                                occupant, demoted);
                    } else {
                        offScreen.add(storedBefore);
                    }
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
                    var demoted = OrdersPageGrid.demoteOffScreen(storedBefore, layoutContext);
                    if (!demoted.equals(storedBefore)) {
                        deltas.add(OrderDelta.Update.of(storedBefore, demoted, BookMutation.none()));

                        LOG.debug("Reanchored off-screen (position only — inside grace window) — slot confirmed held by {}: {}",
                                occupant, demoted);
                    } else {
                        preserved.add(storedBefore);
                    }
                } else {
                    preserved.add(projected);
                }

                continue;
            }

            if (storedBefore.isFilled()) {
                var update = OrderRequest.Claim.compose(storedBefore, storedBefore.unclaimedFilled(), origin);

                deltas.add(update);
                syntheticReconciled.add(new OrderRequest.Claim(
                        UUID.randomUUID(), origin.timestamp(), storedBefore, OptionalInt.of(storedBefore.unclaimedFilled())));

                if (sameProductOccupant) {
                    LOG.debug("Auto-claimed {} units (left screen filled — slot confirmed held by {}): {}",
                            storedBefore.unclaimedFilled(), occupant, storedBefore);
                } else {
                    LOG.debug("Auto-claimed {} units (left screen filled): {}",
                            storedBefore.unclaimedFilled(), storedBefore);
                }
                auditBatch.record(
                        key,
                        OrdersScreenDataSource.class,
                        "Auto-claimed %dx".formatted(storedBefore.unclaimedFilled()),
                        screenPath("screen-absence", origin),
                        update.after());
            } else {
                evictCancelled(storedBefore, origin, deltas);
                syntheticReconciled.add(new OrderRequest.Cancel(UUID.randomUUID(), origin.timestamp(), storedBefore));

                String absenceReason = sameProductOccupant
                        ? "slot confirmed held by a different order of this same product"
                        : "disappeared from screen";
                if (storedBefore.unclaimedFilled() > 0) {
                    LOG.debug("Cancelled — {} ({} filled units claimed with it): {}",
                            absenceReason, storedBefore.unclaimedFilled(), storedBefore);
                } else {
                    LOG.debug("Cancelled — {}: {}", absenceReason, storedBefore);
                }

                auditBatch.record(
                        key,
                        OrdersScreenDataSource.class,
                        "Cancelled",
                        screenPath("screen-absence", origin),
                        storedBefore);
            }
        }

        // Phase 3b: entriesOnlyOnRight (untracked orders).
        for (var order : diff.entriesOnlyOnRight().values()) {
            deltas.add(new OrderDelta.Place<>(order, BookMutation.none()));

            LOG.debug("Synthesized untracked order: {}", order);
            auditBatch.record(
                    key,
                    OrdersScreenDataSource.class,
                    "Synthesized %dx".formatted(order.originalAmount()),
                    screenPath("screen-synthesis", origin),
                    order);
        }

        return stageCommit(match, deltas, reconciledRequests, syntheticReconciled, preserved, offScreen, unchanged, deferredIds, auditBatch, origin);
    }

    private static void reconcileUpdatedOrder(
            @NotNull ProfileKey key, @NotNull Order before, @NotNull Order after, @Nullable OrderRequest.Claim pendingClaim,
            @NotNull List<OrderRequest<?>> reconciledRequests, @NotNull List<OrderDelta<BazaarDataOrigin.OrdersScreen>> deltas,
            @NotNull OrderResolutionAudit.Batch auditBatch, @NotNull BazaarDataOrigin.OrdersScreen origin) {
        String productId = before.productId();

        boolean freshlyExpired = after.hasExpired() && !before.hasExpired();
        boolean filledMore = after.filledAmount() > before.filledAmount();
        boolean fillCorrected = after.filledAmount() < before.filledAmount();
        boolean claimedMore = after.claimedAmount() > before.claimedAmount();
        boolean claimedCorrected = after.claimedAmount() < before.claimedAmount();
        boolean pricedDifferently = before.hasKnownPrice() && after.hasKnownPrice()
                && Double.compare(before.pricePerItem(), after.pricePerItem()) != 0;
        boolean fillSettled = !before.progress().effectiveFill().equals(after.progress().effectiveFill())
                || before.progress().isConfirmed() != after.progress().isConfirmed();
        boolean priceSettled = !before.price().equals(after.price());

        if (claimedMore && pendingClaim != null) reconciledRequests.add(pendingClaim);

        var transaction = TransactionType.of(after.side(), TransactionType.Method.ORDER);
        var orderMutation = composeDiffBookMutation(before, after, transaction, origin, pricedDifferently, freshlyExpired, filledMore);

        if (freshlyExpired) {
            deltas.add(OrderDelta.Update.expiry(before, after, orderMutation));

            LOG.debug("Expired (Δunfilled={} @ {} decremented from book): {}",
                    after.unfilledAmount(), Describable.price(after.pricePerItem()), after);
            auditBatch.record(
                    key,
                    OrdersScreenDataSource.class,
                    "Expired",
                    screenPath("screen-diff", origin),
                    after);
            if (before.isOpen() && after.unfilledAmount() > 0) {
                LOG.debug("Book decrement: {} {} Δ{} @ {} (order expired)",
                        transaction.getPriceType(), productId, after.unfilledAmount(),
                        Describable.price(after.pricePerItem()));
            }
        } else if (filledMore) {
            int filledDelta = after.filledAmount() - before.filledAmount();

            deltas.add(OrderDelta.Update.fill(before, after, orderMutation));

            if (claimedMore) {
                LOG.debug("Fill advanced {} → {} (Δ{}, claim +{}): {}",
                        before.progress().describe(), after.progress().describe(), filledDelta, after.claimedAmount() - before.claimedAmount(), after);
            } else {
                LOG.debug("Fill advanced {} → {} (Δ{}): {}",
                        before.progress().describe(), after.progress().describe(), filledDelta, after);
            }
            auditBatch.record(
                    key,
                    OrdersScreenDataSource.class,
                    "Fill advanced +%dx".formatted(filledDelta),
                    screenPath("screen-diff", origin),
                    after);
            if (before.isOpen()) {
                LOG.debug("Book decrement: {} {} Δ{} @ {} (fill advance)",
                        transaction.getPriceType(), productId, filledDelta,
                        Describable.price(after.pricePerItem()));
            }
        } else if (fillCorrected) {
            int fillDelta = after.filledAmount() - before.filledAmount();

            deltas.add(OrderDelta.Update.of(before, after, orderMutation));

            if (claimedMore) {
                LOG.debug("Fill corrected {} → {} (Δ{}, claim +{}): {}",
                        before.progress().describe(), after.progress().describe(), fillDelta, after.claimedAmount() - before.claimedAmount(), after);
            } else {
                LOG.debug("Fill corrected {} → {} (Δ{}): {}",
                        before.progress().describe(), after.progress().describe(), fillDelta, after);
            }
            auditBatch.record(
                    key,
                    OrdersScreenDataSource.class,
                    "Fill corrected %+dx".formatted(fillDelta),
                    screenPath("screen-diff", origin),
                    after);
        } else if (claimedMore) {
            deltas.add(OrderDelta.Update.claim(before, after, orderMutation));

            int claimDelta = after.claimedAmount() - before.claimedAmount();

            LOG.debug("Claim advanced {} → {} (Δ{}): {}", before.claimedAmount(), after.claimedAmount(), claimDelta, after);

            auditBatch.record(
                    key,
                    OrdersScreenDataSource.class,
                    "Claim advanced +%dx".formatted(claimDelta),
                    screenPath("screen-diff", origin),
                    after);
        } else if (claimedCorrected) {
            deltas.add(OrderDelta.Update.of(before, after, orderMutation));

            int claimDelta = after.claimedAmount() - before.claimedAmount();

            LOG.debug("Claim corrected {} → {} (Δ{}): {}", before.claimedAmount(), after.claimedAmount(), claimDelta, after);

            auditBatch.record(
                    key,
                    OrdersScreenDataSource.class,
                    "Claim corrected %+dx".formatted(claimDelta),
                    screenPath("screen-diff", origin),
                    after);
        } else {
            deltas.add(OrderDelta.Update.of(before, after, orderMutation));

            if (fillSettled) {
                LOG.debug("Fill settled {} → {}: {}", before.progress().describe(), after.progress().describe(), after);
            }
            if (priceSettled) {
                LOG.debug("Price settled {} → {} (exact={}): {}",
                        before.price(), after.price(), after.price().isExact(), after);
            }
        }
    }

    private static @NotNull BookMutation<BazaarDataOrigin.OrdersScreen> composeDiffBookMutation(
            @NotNull Order before, @NotNull Order after, @NotNull TransactionType transaction, @NotNull BazaarDataOrigin.OrdersScreen origin,
            boolean pricedDifferently, boolean freshlyExpired, boolean filledMore) {
        if (!before.isOpen() || !before.hasKnownPrice()) return BookMutation.none();

        if (pricedDifferently) {
            if (before.unfilledAmount() > 0) {
                LOG.debug("Book re-priced: {} {} Δ{} @ {} → {}",
                        transaction.getPriceType(), before.productId(), before.unfilledAmount(),
                        Describable.price(before.pricePerItem()),
                        Describable.price(after.pricePerItem()));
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

    private static @NotNull BookMutation<BazaarDataOrigin.OrdersScreen> affirmBookFloors(@NotNull List<Order> open) {
        BookMutation<BazaarDataOrigin.OrdersScreen> floor = BookMutation.none();

        for (var side : TransactionType.Side.values()) {
            var transaction = TransactionType.of(side, TransactionType.Method.ORDER);
            var sideOrders = open.stream()
                    .filter(order -> order.side() == side && order.unfilledAmount() > 0 && order.hasKnownPrice())
                    .toList();
            if (sideOrders.isEmpty()) continue;

            var floors = Maps.transformValues(
                    Multimaps.index(sideOrders, Order::pricePerItem).asMap(),
                    orders -> PriceLevel.Occupancy.foldMap(orders, Order::occupancy));
            floor = floor.then(BookMutation.floor(transaction, floors));
        }

        return floor;
    }

    private static void evictCancelled(
            @NotNull Order order, @NotNull BazaarDataOrigin.OrdersScreen origin,
            @NotNull List<OrderDelta<BazaarDataOrigin.OrdersScreen>> deltas) {
        deltas.add(OrderRequest.Cancel.compose(order, origin));
        logBookDecrement(order, origin, "evicted");
    }

    private static void logBookDecrement(@NotNull Order order, @NotNull BazaarDataOrigin.OrdersScreen origin, @NotNull String reason) {
        if (order.isOpen() && order.hasKnownPrice() && order.unfilledAmount() > 0) {
            var transaction = TransactionType.of(order.side(), TransactionType.Method.ORDER);

            LOG.debug("Book decrement: {} {} Δ{} @ {} ({})",
                    transaction.getPriceType(), order.productId(), order.unfilledAmount(),
                    Describable.price(order.pricePerItem()), reason);
        }
    }

    // ── Phase 3–4: Staging & commit boundary ─────────────────────────────────

    private record StagedCommit(
            @NotNull String productId,
            @NotNull List<Order> orders,
            @NotNull List<OrderDelta<BazaarDataOrigin.OrdersScreen>> deltas,
            @NotNull List<OrderRequest<?>> reconciledRequests,
            @NotNull List<OrderRequest<?>> syntheticReconciled,
            @NotNull BookMutation<BazaarDataOrigin.OrdersScreen> floorMutation,
            @NotNull OrderResolutionAudit.Batch auditBatch,
            boolean orderChanged
    ) {}

    private @NotNull StagedCommit stageCommit(
            @NotNull ProductMatch match,
            @NotNull List<OrderDelta<BazaarDataOrigin.OrdersScreen>> deltas,
            @NotNull List<OrderRequest<?>> reconciledRequests,
            @NotNull List<OrderRequest<?>> syntheticReconciled,
            @NotNull List<Order> preserved,
            @NotNull List<Order> offScreen,
            @NotNull List<Order> unchanged,
            @NotNull Set<UUID> deferredIds,
            @NotNull OrderResolutionAudit.Batch auditBatch,
            @NotNull BazaarDataOrigin.OrdersScreen origin) {
        var next = new ArrayList<Order>(preserved.size() + offScreen.size() + unchanged.size() + deltas.size());

        next.addAll(preserved);
        next.addAll(offScreen);
        next.addAll(unchanged);

        for (var delta : deltas) {
            Order result = delta.result();
            if (result != null) next.add(result);
        }

        var openForFloor = next.stream().filter(Order::isOpen).filter(order -> !deferredIds.contains(order.id())).toList();
        var floorMutation = affirmBookFloors(openForFloor);

        boolean orderChanged = !deltas.isEmpty() || !Maps.difference(
                Maps.filterValues(match.storedById(), Order::isActionable),
                Maps.uniqueIndex(next, Order::id)
        ).areEqual();

        if (!deltas.isEmpty() && LOG.isDebugEnabled()) {
            long placed = deltas.stream().filter(it -> it instanceof OrderDelta.Place).count();
            long swapped = deltas.stream().filter(it -> it instanceof OrderDelta.Swap).count();
            long evicted = deltas.stream().filter(it -> it instanceof OrderDelta.Evict).count();
            long expired = deltas.stream().filter(it -> it instanceof OrderDelta.Update update && update.after().hasExpired() && !update.before().hasExpired()).count();
            long updated = deltas.stream().filter(it -> it instanceof OrderDelta.Update update && !(update.after().hasExpired() && !update.before().hasExpired())).count();

            LOG.debug("{} staged: Δ{} placed, Δ{} swapped, Δ{} evicted, Δ{} updated, Δ{} expired",
                    match.productId(), placed, swapped, evicted, updated, expired);
        }

        return new StagedCommit(match.productId(), next, List.copyOf(deltas), List.copyOf(reconciledRequests), List.copyOf(syntheticReconciled), floorMutation, auditBatch, orderChanged);
    }

    /**
     * Commits every staged product batch through {@link OrderSettlement} (applying book/floor
     * mutations, persisting storage atomically when orders changed, and settling fill inference),
     * reconciles matched requests, and posts events.
     */
    private @Nullable List<Order> commitAll(
            @NotNull List<StagedCommit> staged, @NotNull BazaarDataOrigin.OrdersScreen origin, @NotNull ProfileKey key) {
        boolean anyOrderChanged = staged.stream().anyMatch(StagedCommit::orderChanged);
        var batches = staged.stream()
                .map(commit -> new OrderSettlement.ProductBatch<>(commit.productId(), commit.deltas(), commit.floorMutation()))
                .toList();

        if (!anyOrderChanged) {
            OrderSettlement.commitBookOnly(batches, origin)
                    .forEach(productId -> new BazaarDataUpdateEvent(productId, origin).post(BazaarUtils.EVENT_BUS));
            return null;
        }

        var next = new ArrayList<Order>(staged.stream().mapToInt(commit -> commit.orders().size()).sum());
        staged.forEach(commit -> next.addAll(commit.orders()));

        var result = OrderSettlement.commitBatches(key, batches, origin, ignored -> next);
        staged.forEach(commit -> commit.auditBatch().flush());
        List<Order> committed = result.orders();

        var reconciledIds = staged.stream()
                .flatMap(commit -> commit.reconciledRequests().stream())
                .map(OrderRequest::id)
                .toList();
        if (!reconciledIds.isEmpty()) {
            OrderRequestAPI.reconcileAll(key, reconciledIds, origin, OrdersScreenDataSource.class);
        }

        var syntheticReconciled = staged.stream()
                .flatMap(commit -> commit.syntheticReconciled().stream())
                .toList();
        if (!syntheticReconciled.isEmpty()) {
            OrderRequestAPI.recordReconciledAll(key, syntheticReconciled, origin, OrdersScreenDataSource.class);
        }

        Map<UUID, Order> primaryById = Maps.uniqueIndex(result.primaryOrders(), Order::id);
        for (var commit : staged) {
            for (var delta : commit.deltas()) {
                delta.events(primaryById, key).forEach(event -> event.post(BazaarUtils.EVENT_BUS));
            }
        }
        result.postInferredEvents();

        result.changedProducts().forEach(productId -> new BazaarDataUpdateEvent(productId, origin).post(BazaarUtils.EVENT_BUS));

        return committed;
    }
}
