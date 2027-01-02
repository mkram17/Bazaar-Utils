package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.ScreenConstrained;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderResolutionAudit;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.BoundedHistory;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.bazaar.components.order.ParsedPageOrder;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrdersPageGrid;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/**
 * O(1) slot → order view of the Bazaar Orders page.
 *
 * <p>While the Orders page is open, {@link #update} seals a {@link State.FrozenPage} so background
 * fills, expiries, and co-op changes never mutate the rendered slot state (except explicit
 * claim removals via {@link #projectRemoval}). Leaving the Orders page or switching profiles
 * clears the frozen page, falling back to a lazy cached projection of {@link UserOrdersStorage}.
 */
@NullMarked
@BazaarUtilsModule(priority = Priority.HIGH)
public final class RenderedOrdersAPI implements ScreenConstrained, GenerationKeyed {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(RenderedOrdersAPI.class);
    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarScreenMatcher.of(BazaarScreenType.ORDERS_PAGE);
    private static final State STATE = new State();

    // ── Public API ────────────────────────────────────────────────────────────

    /** Returns the order anchored at {@code slot}, or empty if no order occupies it. */
    public static Optional<Order> get(int slot) {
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

    /** Bumped atomically every time the active slot → order mapping changes. */
    public static GenerationKeyed.Token generation() {
        return STATE.generation();
    }

    @Override
    public GenerationKeyed.Token getGeneration() {
        return generation();
    }

    /**
     * Seals the confirmed per-slot layout from one Orders page reconciliation and records the
     * lore-parsed entries and pending requests observed at page load into the snapshot history.
     */
    public static void update(
            Map<Integer, Order> onScreenBySlot,
            List<Order> orders,
            ProfileKey key,
            List<ParsedEntrySnapshot> parsedEntries,
            List<RequestSnapshot> pendingRequests,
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
            .withSnapshotExport(SCREENS, RenderedOrdersAPICodec.OrdersSnapshot.CODEC, ORDERS_SCREEN_DUMP);

    // ── State & Snapshots ─────────────────────────────────────────────────────

    /**
     * Instantiable state backing {@link RenderedOrdersAPI}.
     *
     * <p>Holds the sealed {@link FrozenPage} while the Orders page is open, falls back to a lazy
     * cached projection of {@link UserOrdersStorage} while closed, and tracks recent screen snapshots.
     */
    public static final class State implements GenerationKeyed {
        private static final GenerationKeyed.Token EMPTY_GENERATION = GenerationKeyed.Token.initial();
        private static final int SNAPSHOT_CAPACITY = 16;

        private final GenerationKeyed.Counter generation = GenerationKeyed.counter();
        private final AtomicReference<@Nullable FrozenPage> frozen = new AtomicReference<>();
        private final AtomicReference<@Nullable LiveView> liveCache = new AtomicReference<>();
        private final BoundedHistory.Keyed<String, OrdersSnapshot> snapshots =
                BoundedHistory.keyed(SNAPSHOT_CAPACITY, OrdersSnapshot::screenId);

        public Optional<Order> get(int slot) {
            return Optional.ofNullable(bySlot().get(slot));
        }

        public Int2ObjectMap<Order> bySlot() {
            FrozenPage page = frozen.get();
            if (page != null) return page.bySlot();

            LiveView live = liveView();
            return live != null ? live.bySlot() : Int2ObjectMaps.emptyMap();
        }

        public List<Order> orders() {
            FrozenPage page = frozen.get();
            if (page != null) return page.orders();

            LiveView live = liveView();
            return live != null ? live.orders() : List.of();
        }

        public Optional<ProfileKey> key() {
            FrozenPage page = frozen.get();
            if (page != null) return Optional.of(page.key());

            LiveView live = liveView();
            return live != null ? Optional.of(live.key()) : Optional.empty();
        }

        public boolean isOpen() {
            return frozen.get() != null;
        }

        public GenerationKeyed.Token generation() {
            FrozenPage page = frozen.get();
            if (page != null) return page.generation();

            LiveView live = liveView();
            return live != null ? live.generation() : EMPTY_GENERATION;
        }

        @Override
        public GenerationKeyed.Token getGeneration() {
            return generation();
        }

        public void update(
                Map<Integer, Order> onScreenBySlot,
                List<Order> orders,
                ProfileKey key,
                List<ParsedEntrySnapshot> parsedEntries,
                List<RequestSnapshot> pendingRequests,
                String screenId,
                String title
        ) {
            String cleanTitle = Util.stripFormatCodes(title);
            Int2ObjectMap<Order> slotCopy = onScreenBySlot.isEmpty()
                    ? Int2ObjectMaps.emptyMap()
                    : Int2ObjectMaps.unmodifiable(new Int2ObjectOpenHashMap<>(onScreenBySlot));
            List<Order> orderCopy = List.copyOf(orders);
            List<ParsedEntrySnapshot> parsedCopy = parsedEntries.stream()
                    .sorted(Comparator.comparingInt(ParsedEntrySnapshot::slot))
                    .toList();
            List<RequestSnapshot> requestCopy = List.copyOf(pendingRequests);

            FrozenPage next = new FrozenPage(
                    generation.bump(),
                    screenId,
                    cleanTitle,
                    slotCopy,
                    orderCopy,
                    key,
                    parsedCopy,
                    requestCopy);
            frozen.set(next);

            snapshots.record(snapshotOf(next, System.currentTimeMillis()));

            LOG.info("[{}] Orders screen [{}] \"{}\" — {} slot(s) confirmed ({} parsed, {} pending request(s))",
                    key.profileName(), screenId, cleanTitle, slotCopy.size(), parsedCopy.size(), requestCopy.size());
        }

        public void projectRemoval(ProfileKey key, UUID orderId) {
            frozen.updateAndGet(page -> page != null && key.equals(page.key())
                    ? withoutOrder(page, orderId)
                    : page);
        }

        public void clearFrozen() {
            frozen.set(null);
        }

        public void clearAll() {
            frozen.set(null);
            liveCache.set(null);
            snapshots.clear();
        }

        public BoundedHistory.KeyedView<String, OrdersSnapshot> snapshots() {
            return snapshots.readOnly();
        }

        public Optional<OrdersSnapshot> captureActiveSnapshot() {
            FrozenPage page = frozen.get();
            return page != null
                    ? Optional.of(snapshotOf(page, System.currentTimeMillis()))
                    : Optional.empty();
        }

        private FrozenPage withoutOrder(FrozenPage page, UUID orderId) {
            List<Order> remaining = page.orders().stream()
                    .filter(order -> !order.id().equals(orderId))
                    .toList();
            if (remaining.size() == page.orders().size()) return page;

            List<Order> reindexed = List.copyOf(OrdersPageGrid.reindexActive(remaining));
            SlotIndexResult indexed = indexVisible(reindexed);
            return new FrozenPage(
                    generation.bump(),
                    page.screenId(),
                    page.title(),
                    indexed.bySlot(),
                    reindexed,
                    page.key(),
                    page.parsedEntries(),
                    page.pendingRequests());
        }

        private @Nullable LiveView liveView() {
            ProfileKey key = ProfileKey.current().orElse(null);
            if (key == null) return null;

            long storageVersion = UserOrdersStorage.version();
            LiveView cached = liveCache.get();
            if (cached != null && cached.storageVersion() == storageVersion && key.equals(cached.key())) {
                return cached;
            }

            List<Order> orders = UserOrdersStorage.active(key);
            SlotIndexResult indexed = indexVisible(orders);
            LiveView next = new LiveView(generation.bump(), storageVersion, key, indexed.bySlot(), orders);
            if (liveCache.compareAndSet(cached, next)) {
                String latestScreenId = snapshots.latest().map(OrdersSnapshot::screenId).orElse(null);
                reportCollisions(indexed.collisions(), key, orders, latestScreenId);
            }
            return next;
        }

        private static SlotIndexResult indexVisible(List<Order> orders) {
            Int2ObjectOpenHashMap<Order> map = new Int2ObjectOpenHashMap<>();
            List<SlotCollision> collisions = null;

            for (Order order : orders) {
                if (!order.isActionable() || !order.slotPosition().isVisible()) continue;

                int slot = order.slotPosition().indexIfVisible().getAsInt();
                Order previous = map.put(slot, order);
                if (previous != null) {
                    if (collisions == null) collisions = new ArrayList<>();
                    collisions.add(new SlotCollision(slot, previous, order));
                }
            }

            return new SlotIndexResult(
                    map.isEmpty() ? Int2ObjectMaps.emptyMap() : Int2ObjectMaps.unmodifiable(map),
                    collisions == null ? List.of() : List.copyOf(collisions));
        }

        private static void reportCollisions(
                List<SlotCollision> collisions,
                @Nullable ProfileKey key,
                List<Order> orders,
                @Nullable String latestScreenId) {
            if (collisions.isEmpty()) return;

            long visibleActionableCount = orders.stream()
                    .filter(order -> order.isActionable() && order.slotPosition().isVisible())
                    .count();
            String profileName = key != null ? key.profileName() : "<none>";

            for (SlotCollision collision : collisions) {
                ErrorReport report = ErrorReport.create()
                        .field("slot", collision.slot())
                        .field("profile", profileName)
                        .field("existing", collision.existing())
                        .field("replacement", collision.replacement())
                        .field("visibleActionableCount", visibleActionableCount)
                        .field("totalOrdersCount", orders.size())
                        .field("latestScreenId", latestScreenId != null ? latestScreenId : "none");
                PlayerChat.error(
                        LOG,
                        ErrorSource.of(
                                "data/orders/rendered/slot_collision",
                                OrderResolutionAudit.TOPIC,
                                OrderRequestAPI.TOPIC),
                        "Duplicate Orders screen slot collision detected at slot #" + collision.slot(),
                        report);
            }
        }

        private static OrdersSnapshot snapshotOf(FrozenPage page, long capturedAtMs) {
            List<Order> offScreen = page.orders().stream()
                    .filter(order -> !order.isVisible())
                    .toList();

            return new OrdersSnapshot(
                    page.screenId(),
                    page.title(),
                    capturedAtMs,
                    page.key().profileName(),
                    page.bySlot(),
                    offScreen,
                    page.parsedEntries(),
                    page.pendingRequests());
        }

        private record FrozenPage(
                GenerationKeyed.Token generation,
                String screenId,
                String title,
                Int2ObjectMap<Order> bySlot,
                List<Order> orders,
                ProfileKey key,
                List<ParsedEntrySnapshot> parsedEntries,
                List<RequestSnapshot> pendingRequests
        ) {}

        private record LiveView(
                GenerationKeyed.Token generation,
                long storageVersion,
                ProfileKey key,
                Int2ObjectMap<Order> bySlot,
                List<Order> orders
        ) {}

        private record SlotCollision(int slot, Order existing, Order replacement) {}

        private record SlotIndexResult(Int2ObjectMap<Order> bySlot, List<SlotCollision> collisions) {}
    }

    /** Codec-serializable view of one {@link ParsedPageOrder} observed on the Orders page. */
    @GenerateCodec
    public record ParsedEntrySnapshot(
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
        public static ParsedEntrySnapshot from(ParsedPageOrder entry) {
            Integer slotIndex = entry.item() != null ? entry.item().slotIndex() : null;

            return new ParsedEntrySnapshot(
                    slotIndex != null ? slotIndex : -1,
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
    public record RequestSnapshot(
            String id,
            String type,
            long timestamp,
            String productId,
            String description
    ) implements Describable {
        public static RequestSnapshot from(OrderRequest<?> request) {
            return new RequestSnapshot(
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

    @GenerateCodec
    public record OrdersSnapshot(
            String screenId,
            String title,
            long capturedAtMs,
            @Nullable String profileName,
            Map<Integer, Order> bySlot,
            @DefaultEmpty List<Order> offScreenOrders,
            List<ParsedEntrySnapshot> parsedEntries,
            List<RequestSnapshot> pendingRequests
    ) implements Debuggable.ScreenSnapshot {
        public OrdersSnapshot {
            bySlot = Map.copyOf(bySlot);
            offScreenOrders = List.copyOf(offScreenOrders);
            parsedEntries = List.copyOf(parsedEntries);
            pendingRequests = List.copyOf(pendingRequests);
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
            List<ParsedEntrySnapshot> sortedParsed = parsedEntries.stream()
                    .sorted(Comparator.comparingInt(ParsedEntrySnapshot::slot))
                    .toList();
            List<PendingRequestItem> pendingItems = pendingRequests.stream()
                    .map(request -> new PendingRequestItem(request, capturedAtMs))
                    .toList();

            dump.field("Screen", "[%s] \"%s\"".formatted(screenId, title))
                    .timestamp("Captured", capturedAtMs)
                    .field("Profile", profileName != null ? profileName : "<none>")
                    .list("Rendered Slots (" + bySlot.size() + ")", renderedItems)
                    .listIfNonEmpty("Off-Screen Orders (" + offScreenOrders.size() + ")", offScreenItems)
                    .list("Parsed Entries (" + parsedEntries.size() + ")", sortedParsed)
                    .list("Pending Requests at Load (" + pendingRequests.size() + ")", pendingItems);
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
            RequestSnapshot request,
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
