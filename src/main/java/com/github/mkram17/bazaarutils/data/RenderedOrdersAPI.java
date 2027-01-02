package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.ScreenConstrained;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderResolutionAudit;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyCurrentProfile;
import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.BoundedHistory;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.bazaar.components.order.ParsedPageOrder;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrdersPageGrid;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.UnitCount;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.DefaultEmpty;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;
import com.github.mkram17.bazaarutils.utils.debug.DebugBuilder;
import com.github.mkram17.bazaarutils.utils.debug.DebugDump;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.Debuggable;
import com.github.mkram17.bazaarutils.utils.debug.DeveloperTool;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.location.ServerDisconnectEvent;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugToggle;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * O(1) slot → order view of the Bazaar Orders page.
 *
 * <p>While the Orders page is open, {@link #update} seals a frozen page so background fills,
 * expiries, and co-op changes never mutate the rendered slot state (except explicit terminal
 * claim removals projected via {@link #onOrderClaimed}). Leaving the Orders page or switching
 * profiles clears the frozen page, falling back to a lazy cached projection of
 * {@link UserOrdersStorage}.
 */
@NullMarked
@BazaarUtilsModule(priority = Priority.HIGH)
public final class RenderedOrdersAPI implements ScreenConstrained {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(RenderedOrdersAPI.class);

    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarScreenMatcher.of(BazaarScreenType.ORDERS_PAGE);

    private static final ErrorSource SLOT_COLLISION_SOURCE = ErrorSource.of(
            "data/orders/rendered/slot_collision",
            OrderResolutionAudit.TOPIC,
            OrderRequestAPI.TOPIC);

    private static final State STATE = new State();

    // ── Public API ────────────────────────────────────────────────────────────

    /** Returns the order anchored at {@code slot}, or {@code null} if no order occupies it. */
    public static @Nullable Order get(int slot) {
        return STATE.get(slot);
    }

    /** Returns the unmodifiable slot → order map for the open Orders page, or the live projected layout while closed. */
    public static Int2ObjectMap<Order> bySlot() {
        return STATE.bySlot();
    }

    /** Flat list of orders that fed the current slot map. Empty when no profile is active. */
    public static List<Order> orders() {
        return STATE.orders();
    }

    /** The profile key the current view belongs to. */
    public static Optional<ProfileKey> key() {
        return STATE.key();
    }

    /** Returns {@code true} while a sealed Orders page snapshot is active. */
    public static boolean isOpen() {
        return STATE.isOpen();
    }

    /** Pull-only generation insulated from background storage writes while a frozen page is open. */
    public static Generation generation() {
        return STATE.generation();
    }

    /**
     * Seals the confirmed per-slot layout from one Orders page reconciliation and records the
     * lore-parsed entries and pending requests observed at page load into the snapshot history.
     */
    public static void update(
            Map<Integer, Order> onScreenBySlot,
            List<Order> orders,
            ProfileKey key,
            List<ParsedPageOrder> parsedEntries,
            List<OrderRequest<?>> pendingRequests,
            String screenId,
            String title
    ) {
        STATE.update(onScreenBySlot, orders, key, parsedEntries, pendingRequests, screenId, title);
    }

    /**
     * Projects a confirmed terminal order removal (e.g. a filled claim reconciled from chat)
     * onto the frozen open snapshot without reading {@link UserOrdersStorage}. Remaining frozen
     * {@link Order} objects stay insulated from background mutations while shifting forward to
     * match Hypixel's post-claim menu layout until the refreshed screen's {@link #update} arrives.
     */
    public static void projectRemoval(ProfileKey key, UUID orderId) {
        STATE.projectRemoval(key, orderId);
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    @Override
    public ScreenMatcher<BazaarScreenType> screenConstraints() {
        return SCREENS;
    }

    @Subscription(priority = Priority.HIGH)
    @OnlyCurrentProfile
    private void onOrderClaimed(UserOrderEvent.Claimed event) {
        if (event.getOrder().isTerminal()) {
            projectRemoval(event.getProfileKey(), event.getOrder().id());
        }
    }

    @Subscription(priority = Priority.HIGH)
    private void onScreenChange(ScreenChangeEvent.Post event) {
        if (event.getNewScreen() == null || !inCorrectScreen()) {
            STATE.clearFrozen();
        }
    }

    @Subscription(priority = Priority.FIRST)
    private void onProfileChange(ProfileChangeEvent ignored) {
        STATE.clearAll();
    }

    @Subscription(priority = Priority.HIGH)
    private void onServerDisconnect(ServerDisconnectEvent ignored) {
        STATE.clearAll();
    }

    // ── Debug ─────────────────────────────────────────────────────────────────

    @DeveloperTool
    public static final DebugToggle ORDERS_SCREEN_DUMP = DeveloperTools.toggle(
            "dumps/orders_screen",
            "Enables pressing F9 on the Orders screen to copy a JSON snapshot to the clipboard."
    );

    public static final DebugDumpTopic TOPIC =
            DebugDumpTopic.of("screen/orders", "Screen: Orders", false);

    @DebugDump
    public static final DebugDumpEntry DUMP = DebugDumpEntry
            .keyedScreen(TOPIC, STATE.snapshots(), STATE::captureActiveSnapshot)
            .withSnapshotExport(SCREENS, OrdersScreenSnapshotCodec.CODEC, ORDERS_SCREEN_DUMP);

    // ── State ─────────────────────────────────────────────────────────────────

    /**
     * Instantiable state backing {@link RenderedOrdersAPI}.
     *
     * <p>Holds the sealed frozen page while the Orders page is open, falls back to a lazy
     * {@link Generation}-memoized projection of {@link UserOrdersStorage} while closed,
     * and tracks recent screen snapshots.
     */
    public static final class State {
        private static final int SNAPSHOT_CAPACITY = 16;

        private record LiveStamp(GenerationKeyed.Token frozenToken, @Nullable Object liveToken) {}

        private final GenerationKeyed.Counter frozenGeneration = GenerationKeyed.counter();
        private final Generation liveGeneration = new Generation() {
            @Override
            public @Nullable Object capture() {
                return UserOrdersStorage.generation().capture();
            }

            @Override
            public boolean isCurrent(@Nullable Object captured) {
                return UserOrdersStorage.generation().isCurrent(captured);
            }
        }.and(Generation.ofValue(() -> ProfileKey.current().orElse(null)));

        private final AtomicReference<@Nullable FrozenPage> frozen = new AtomicReference<>();

        private final BoundedHistory.Keyed<String, OrdersScreenSnapshot> snapshots =
                BoundedHistory.keyed(SNAPSHOT_CAPACITY, OrdersScreenSnapshot::screenId);

        private final Supplier<@Nullable PageView> liveView = liveGeneration.memoize(() -> {
            ProfileKey key = ProfileKey.current().orElse(null);
            if (key == null) return null;

            List<Order> orders = UserOrdersStorage.active(key);
            OrdersPageGrid.SlotIndex indexed = OrdersPageGrid.indexVisible(orders);
            reportCollisions(indexed.collisions(), key, orders, snapshots.latest().map(OrdersScreenSnapshot::screenId).orElse(null));

            return new PageView(key, indexed.bySlot(), orders);
        });

        private final Generation generation = new Generation() {
            @Override
            public Object capture() {
                GenerationKeyed.Token frozenToken = frozenGeneration.getGeneration();
                if (frozen.get() != null) {
                    return frozenToken;
                }

                return new LiveStamp(frozenToken, liveGeneration.capture());
            }

            @Override
            public boolean isCurrent(@Nullable Object captured) {
                GenerationKeyed.Token frozenToken = frozenGeneration.getGeneration();
                if (frozen.get() != null) {
                    return captured == frozenToken;
                }

                return captured instanceof LiveStamp(var ft, var lt)
                        && ft == frozenToken
                        && liveGeneration.isCurrent(lt);
            }
        };

        /** Pull-only generation tracking frozen transitions when open, or live storage/profile while closed. */
        public Generation generation() {
            return generation;
        }

        public @Nullable Order get(int slot) {
            return bySlot().get(slot);
        }

        public Int2ObjectMap<Order> bySlot() {
            PageView view = activeView();
            return view != null ? view.bySlot() : Int2ObjectMaps.emptyMap();
        }

        public List<Order> orders() {
            PageView view = activeView();
            return view != null ? view.orders() : List.of();
        }

        public Optional<ProfileKey> key() {
            PageView view = activeView();

            return view != null ? Optional.of(view.key()) : Optional.empty();
        }

        public boolean isOpen() {
            return frozen.get() != null;
        }

        public void update(
                Map<Integer, Order> onScreenBySlot,
                List<Order> orders,
                ProfileKey key,
                List<ParsedPageOrder> parsedEntries,
                List<OrderRequest<?>> pendingRequests,
                String screenId,
                String title
        ) {
            FrozenPage next = new FrozenPage(
                    PageView.of(key, onScreenBySlot, orders),
                    OrdersScreenSnapshot.LoadContext.of(screenId, title, parsedEntries, pendingRequests));

            frozen.set(next);
            frozenGeneration.bump();

            snapshots.record(next.snapshotNow());
            LOG.info("[{}] Orders screen [{}] \"{}\" — {} slot(s) confirmed ({} parsed, {} pending request(s))",
                    key.profileName(), screenId, next.context().title(), next.view().bySlot().size(),
                    next.context().parsedEntries().size(), next.context().pendingRequests().size());
        }

        public void projectRemoval(ProfileKey key, UUID orderId) {
            while (true) {
                FrozenPage current = frozen.get();
                if (current == null || !key.equals(current.view().key())) return;

                FrozenPage updated = current.withoutOrder(orderId);
                if (updated == current) return;

                if (frozen.compareAndSet(current, updated)) {
                    frozenGeneration.bump();
                    return;
                }
            }
        }

        public void clearFrozen() {
            if (frozen.getAndSet(null) != null) {
                frozenGeneration.bump();
            }
        }

        public void clearAll() {
            frozen.set(null);
            snapshots.clear();
            frozenGeneration.bump();
        }

        BoundedHistory.KeyedView<String, OrdersScreenSnapshot> snapshots() {
            return snapshots.readOnly();
        }

        Optional<OrdersScreenSnapshot> captureActiveSnapshot() {
            FrozenPage page = frozen.get();
            return page != null ? Optional.of(page.snapshotNow()) : Optional.empty();
        }

        private @Nullable PageView activeView() {
            FrozenPage page = frozen.get();
            return page != null ? page.view() : liveView.get();
        }

        private static void reportCollisions(
                List<OrdersPageGrid.SlotCollision> collisions,
                ProfileKey key,
                List<Order> orders,
                @Nullable String latestScreenId
        ) {
            if (collisions.isEmpty()) return;

            long visibleActionable = orders.stream()
                    .filter(order -> order.isActionable() && order.slotPosition().isVisible())
                    .count();
            String screenId = latestScreenId != null ? latestScreenId : "none";

            for (OrdersPageGrid.SlotCollision collision : collisions) {
                ErrorReport report = ErrorReport.create()
                        .field("slot", collision.slot())
                        .field("profile", key.profileName())
                        .field("existing", collision.existing())
                        .field("replacement", collision.replacement())
                        .field("visibleActionableCount", visibleActionable)
                        .field("totalOrdersCount", orders.size())
                        .field("latestScreenId", screenId);
                PlayerChat.error(LOG, SLOT_COLLISION_SOURCE,
                        "Duplicate Orders screen slot collision detected at slot #" + collision.slot(), report);
            }
        }

        private record PageView(
                ProfileKey key,
                Int2ObjectMap<Order> bySlot,
                List<Order> orders
        ) {
            static PageView of(
                    ProfileKey key,
                    Map<Integer, Order> onScreenBySlot,
                    List<Order> orders
            ) {
                Int2ObjectMap<Order> slotCopy = onScreenBySlot.isEmpty()
                        ? Int2ObjectMaps.emptyMap()
                        : Int2ObjectMaps.unmodifiable(new Int2ObjectOpenHashMap<>(onScreenBySlot));
                return new PageView(key, slotCopy, List.copyOf(orders));
            }

            PageView withoutOrder(UUID orderId) {
                List<Order> remaining = orders.stream()
                        .filter(order -> !order.id().equals(orderId))
                        .toList();
                if (remaining.size() == orders.size()) return this;

                List<Order> reindexed = List.copyOf(OrdersPageGrid.reindexActive(remaining));

                return new PageView(key, OrdersPageGrid.indexVisible(reindexed).bySlot(), reindexed);
            }
        }

        private record FrozenPage(PageView view, OrdersScreenSnapshot.LoadContext context) {
            FrozenPage withoutOrder(UUID orderId) {
                PageView nextView = view.withoutOrder(orderId);

                return nextView == view ? this : new FrozenPage(nextView, context);
            }

            OrdersScreenSnapshot snapshotNow() {
                return OrdersScreenSnapshot.of(context, view.key(), view.bySlot(), view.orders(), System.currentTimeMillis());
            }
        }
    }
}

// ── Debug Snapshot & Codec Types ──────────────────────────────────────────────

@NullMarked
@GenerateCodec
record OrdersScreenSnapshot(
        String screenId,
        String title,
        long capturedAtMs,
        @Nullable String profileName,
        Map<Integer, Order> bySlot,
        @DefaultEmpty List<Order> offScreenOrders,
        List<ParsedEntry> parsedEntries,
        List<PendingRequest> pendingRequests
) implements Debuggable.ScreenSnapshot {
    OrdersScreenSnapshot {
        bySlot = Map.copyOf(bySlot);
        offScreenOrders = List.copyOf(offScreenOrders);
        parsedEntries = parsedEntries.stream()
                .sorted(Comparator.comparingInt(ParsedEntry::slot))
                .toList();
        pendingRequests = List.copyOf(pendingRequests);
    }

    static OrdersScreenSnapshot of(
            LoadContext context,
            ProfileKey key,
            Map<Integer, Order> bySlot,
            List<Order> orders,
            long capturedAtMs
    ) {
        List<Order> offScreen = orders.stream()
                .filter(order -> !order.isVisible())
                .toList();

        return new OrdersScreenSnapshot(
                context.screenId(),
                context.title(),
                capturedAtMs,
                key.profileName(),
                bySlot,
                offScreen,
                context.parsedEntries(),
                context.pendingRequests());
    }

    @Override
    public String suggestionSummary() {
        return "\"%s\" · %d slots".formatted(title, bySlot.size());
    }

    @Override
    public void writeDebug(DebugBuilder dump) {
        List<OrderSlotItem> renderedItems = bySlot.entrySet().stream()
                .sorted(Comparator.comparingInt(Map.Entry::getKey))
                .map(entry -> new OrderSlotItem("slot " + entry.getKey(), entry.getValue()))
                .toList();
        List<OrderSlotItem> offScreenItems = offScreenOrders.stream()
                .map(order -> new OrderSlotItem(order.slotPosition().token(), order))
                .toList();
        List<PendingRequestItem> pendingItems = pendingRequests.stream()
                .map(request -> new PendingRequestItem(request, capturedAtMs))
                .toList();

        dump.field("Screen", "[%s] \"%s\"".formatted(screenId, title))
                .timestamp("Captured", capturedAtMs)
                .field("Profile", profileName != null ? profileName : "<none>")
                .list("Rendered Slots (" + bySlot.size() + ")", renderedItems)
                .listIfNonEmpty("Off-Screen Orders (" + offScreenOrders.size() + ")", offScreenItems)
                .list("Parsed Entries (" + parsedEntries.size() + ")", parsedEntries)
                .list("Pending Requests at Load (" + pendingRequests.size() + ")", pendingItems);
    }

    record LoadContext(
            String screenId,
            String title,
            List<ParsedEntry> parsedEntries,
            List<PendingRequest> pendingRequests
    ) {
        static LoadContext of(
                String screenId,
                String title,
                List<ParsedPageOrder> parsedEntries,
                List<OrderRequest<?>> pendingRequests
        ) {
            return new LoadContext(
                    screenId,
                    Util.stripFormatCodes(title),
                    parsedEntries.stream().map(ParsedEntry::from).toList(),
                    pendingRequests.stream().map(PendingRequest::from).toList());
        }
    }

    /** Codec-serializable view of one {@link ParsedPageOrder} observed on the Orders page. */
    @GenerateCodec
    record ParsedEntry(
            int slot,
            OrderInfo info,
            UnitCount fill,
            UnitCount claimable,
            OrderAttribution attribution,
            OrderStatus observedStatus,
            @Nullable Long expiresAt,
            int contributorCount,
            boolean contributorsTruncated
    ) implements Debuggable.Item {
        static ParsedEntry from(ParsedPageOrder entry) {
            return new ParsedEntry(
                    entry.item().slotIndex(),
                    entry.info(),
                    entry.fill(),
                    entry.claimable(),
                    entry.attribution(),
                    entry.observedStatus(),
                    entry.expiresAt().isPresent() ? entry.expiresAt().getAsLong() : null,
                    entry.contributors().contributions().size(),
                    entry.contributors().truncated());
        }

        @Override
        public Object debugHeader() {
            return "slot %d: %s %s @%s".formatted(
                    slot,
                    info.productId(),
                    info.side(),
                    info.price().describe());
        }

        @Override
        public void writeDebug(DebugBuilder item) {
            item.field("fill", "%s/%dx".formatted(fill.describe(), info.volume()))
                    .field("claimable", claimable.describe())
                    .field("attrib", attribution.token())
                    .field("status", observedStatus.describe())
                    .field("contributors", contributorCount + (contributorsTruncated ? "+" : ""));
            if (expiresAt != null) {
                item.field("expires", TimeUtil.formatLocalTime(expiresAt));
            }
        }
    }

    /** Codec-serializable view of one pending {@link OrderRequest} at Orders page load. */
    @GenerateCodec
    record PendingRequest(
            String id,
            String type,
            long timestamp,
            String productId,
            String description
    ) implements Describable {
        static PendingRequest from(OrderRequest<?> request) {
            return new PendingRequest(
                    request.id().toString(),
                    request.getClass().getSimpleName(),
                    request.timestamp(),
                    request.productId(),
                    request.describe());
        }

        @Override
        public String describe() {
            return "[%s] %s".formatted(id.length() >= 8 ? id.substring(0, 8) : id, description);
        }
    }

    private record OrderSlotItem(String prefix, Order order) implements Debuggable.Item {
        @Override
        public Object debugHeader() {
            return prefix + ": " + order.debugHeader();
        }

        @Override
        public void writeDebug(DebugBuilder item) {
            order.writeDebug(item);
        }
    }

    private record PendingRequestItem(
            PendingRequest request,
            long capturedAtMs
    ) implements Debuggable.Item {
        @Override
        public Object debugHeader() {
            return request.describe();
        }

        @Override
        public void writeDebug(DebugBuilder item) {
            long ageMs = Math.max(0L, capturedAtMs - request.timestamp());

            item.field("submitted", "%s (%dms before load)".formatted(TimeUtil.formatLocalTime(request.timestamp()), ageMs));
        }
    }
}
