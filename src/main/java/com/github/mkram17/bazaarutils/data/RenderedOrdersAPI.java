package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.ScreenConstrained;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DebugDump;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.bazaar.components.order.ParsedPageOrder;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.OrdersPageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderQuantity;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpBuilder;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpProvider;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.dumps.ErrorReport;
import com.github.mkram17.bazaarutils.utils.dumps.formatters.OrderDumpFormatter;
import com.github.mkram17.bazaarutils.utils.dumps.ScreenSnapshotHistory;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;
import tech.thatgravyboat.skyblockapi.api.events.screen.ContainerCloseEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/**
 * O(1) slot → order index for the currently or most-recently rendered Orders page.
 *
 * <p>Two write paths, exclusive by the {@code open} flag in {@link RenderedState}:
 * {@link #update} stamps the confirmed per-slot layout from one reconciliation tick and
 * marks the index open; {@link #refresh} rebuilds from the committed order list but is a
 * no-op while open, preventing a storage-derived rebuild from regressing reconciliation
 * data within the same tick. {@link #forceRefresh} bypasses {@code open} on profile
 * switch so stale orders from an outgoing profile never remain indexed.
 *
 * <p>The {@code open} flag is cleared — slot map kept — whenever the
 * player leaves the Orders page: loading a different Bazaar screen
 * ({@link #onNonOrders}) or closing the container while the Orders page was open
 * ({@link #onContainerClosed}).
 */
@Module
public final class RenderedOrdersAPI extends BUListener implements ScreenConstrained {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(RenderedOrdersAPI.class);

    private static final ScreenSnapshotHistory<OrdersSnapshot> SNAPSHOTS = new ScreenSnapshotHistory<>(
            "Bazaar Utils - Screen: Orders",
            "No orders snapshot found for screen id ",
            OrdersSnapshot::screenId,
            RenderedOrdersAPI::buildDebugDump,
            (snapshot, now) -> "\"%s\" · %d slots · %s".formatted(
                    snapshot.title(), snapshot.bySlot().size(), TimeUtil.formatAge(now, snapshot.capturedAtMs())));

    @DebugDump
    public static final DebugDumpProvider DEBUG_DUMP =
            SNAPSHOTS.provider(DebugDumpTopic.SCREEN_ORDERS, RenderedOrdersAPI::captureLiveSnapshot);

    public static @NotNull DebugDumpBuilder.RootDump buildLiveDebugDump() {
        return SNAPSHOTS.buildLiveDump(RenderedOrdersAPI::captureLiveSnapshot);
    }

    public static @NotNull DebugDumpBuilder.RootDump buildDebugDumpForScreenId(@Nullable String id) {
        return SNAPSHOTS.buildDumpForScreenId(id, RenderedOrdersAPI::captureLiveSnapshot);
    }

    private static DebugDumpBuilder.RootDump buildDebugDump(String title, OrdersSnapshot snapshot) {
        Map<Integer, Order> bySlot = snapshot.bySlot();
        List<Order> offScreenOrders = snapshot.offScreenOrders();
        List<ParsedEntrySnapshot> parsedEntries = snapshot.parsedEntries();
        List<RequestSnapshot> pendingRequests = snapshot.pendingRequests();

        var root = DebugDumpBuilder.root(title);
        root.field("Screen", "[%s] \"%s\"".formatted(snapshot.screenId(), snapshot.title()))
                .field("Captured", TimeUtil.formatTimestampWithAge(snapshot.capturedAtMs()))
                .field("Profile", snapshot.profileName() != null ? snapshot.profileName() : "<none>")
                .list("Rendered Slots (" + bySlot.size() + ")", list -> {
                    if (bySlot.isEmpty()) {
                        list.item("none");
                        return;
                    }

                    bySlot.entrySet().stream()
                            .sorted(Map.Entry.comparingByKey())
                            .forEach(entry -> list.item(
                                    "slot %d: %s".formatted(entry.getKey(), OrderDumpFormatter.orderHeader(entry.getValue())),
                                    nested -> OrderDumpFormatter.appendOrderFields(nested, entry.getValue(), false)));
                });

        if (!offScreenOrders.isEmpty()) {
            root.list("Off-Screen Orders (" + offScreenOrders.size() + ")", list -> {
                for (Order order : offScreenOrders) {
                    list.item(
                            "%s: %s".formatted(OrderDumpFormatter.formatSlotValue(order.slotPosition()), OrderDumpFormatter.orderHeader(order)),
                            nested -> OrderDumpFormatter.appendOrderFields(nested, order, false));
                }
            });
        }

        root.list("Parsed Entries (" + parsedEntries.size() + ")", list -> {
                    if (parsedEntries.isEmpty()) {
                        list.item("none");
                        return;
                    }

                    parsedEntries.stream()
                            .sorted(Comparator.comparingInt(ParsedEntrySnapshot::slot))
                            .forEach(entry -> list.item(
                                    "slot %d: %s %s @%s".formatted(
                                            entry.slot(),
                                            entry.info().productId(),
                                            entry.info().side(),
                                            entry.info().price().describe()),
                                    nested -> {
                                        nested.field("fill", "%s/%dx".formatted(entry.fill().describe(), entry.info().volume()))
                                                .field("claimable", entry.claimable().describe())
                                                .field("attrib", OrderDumpFormatter.formatAttribValue(entry.attribution()))
                                                .field("status", entry.observedStatus().describe())
                                                .field("contributors", entry.contributorCount() + (entry.contributorsTruncated() ? "+" : ""));
                                        if (entry.expiresAt() != null) {
                                            nested.field("expires", TimeUtil.formatLocalTime(entry.expiresAt()));
                                        }
                                    }));
                })
                .list("Pending Requests at Load (" + pendingRequests.size() + ")", list -> {
                    if (pendingRequests.isEmpty()) {
                        list.item("none");
                        return;
                    }

                    for (RequestSnapshot request : pendingRequests) {
                        long ageMs = Math.max(0L, snapshot.capturedAtMs() - request.timestamp());
                        list.item(request.describe(), nested -> nested.field(
                                "submitted",
                                "%s (%dms before load)".formatted(TimeUtil.formatLocalTime(request.timestamp()), ageMs)));
                    }
                });

        return root;
    }

    /**
     * Atomic snapshot of index state. {@code generation} increments monotonically on every
     * content update, inside the state record itself so generation and slot map are always
     * observed consistently together.
     *
     * @param generation monotonically increasing version counter bumped whenever state changes
     * @param open       {@code true} after {@link #update} has stamped confirmed reconciliation data
     * @param bySlot     slot index → order for the currently rendered Orders page
     * @param orders     flat order list that fed {@link #bySlot}; may include off-screen orders
     * @param key        the profile the state was captured under; {@code null} in the zero state
     * @param parsedEntries  lore-parsed entries observed at the last Orders page load, sorted by slot
     * @param pendingRequests in-flight requests pending when the last Orders page loaded
     */
    private record RenderedState(
            long generation,
            boolean open,
            @Nullable String screenId,
            @NotNull String title,
            @NotNull Map<Integer, Order> bySlot,
            @NotNull List<Order> orders,
            @Nullable ProfileKey key,
            @NotNull List<ParsedEntrySnapshot> parsedEntries,
            @NotNull List<RequestSnapshot> pendingRequests
    ) {
        static RenderedState closed() {
            return new RenderedState(0L, false, null, "", Map.of(), List.of(), null, List.of(), List.of());
        }

        RenderedState withClosed() {
            return new RenderedState(generation, false, screenId, title, bySlot, orders, key, parsedEntries, pendingRequests);
        }

        RenderedState withOrders(Map<Integer, Order> nextBySlot, List<Order> nextOrders) {
            return new RenderedState(generation + 1L, open, screenId, title, nextBySlot, nextOrders, key, parsedEntries, pendingRequests);
        }

        RenderedState refreshed(Map<Integer, Order> nextBySlot, List<Order> nextOrders, ProfileKey nextKey, boolean clearScreenMeta) {
            return new RenderedState(
                    generation + 1L,
                    false,
                    clearScreenMeta ? null : screenId,
                    clearScreenMeta ? "" : title,
                    nextBySlot,
                    nextOrders,
                    nextKey,
                    List.of(),
                    List.of());
        }
    }

    /** Codec-serializable view of one {@link ParsedPageOrder} observed on the Orders page. */
    public record ParsedEntrySnapshot(
            int slot,
            @NotNull OrderInfo info,
            @NotNull OrderQuantity.Fill.Confirmed fill,
            @NotNull OrderQuantity.Claimable claimable,
            @NotNull OrderAttribution attribution,
            @NotNull OrderStatus observedStatus,
            @Nullable Long expiresAt,
            int contributorCount,
            boolean contributorsTruncated
    ) {
        public static final Codec<ParsedEntrySnapshot> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.INT.fieldOf("slot").forGetter(ParsedEntrySnapshot::slot),
                OrderInfo.CODEC.fieldOf("info").forGetter(ParsedEntrySnapshot::info),
                OrderQuantity.Fill.CONFIRMED_CODEC.fieldOf("fill").forGetter(ParsedEntrySnapshot::fill),
                OrderQuantity.Claimable.CODEC.fieldOf("claimable").forGetter(ParsedEntrySnapshot::claimable),
                OrderAttribution.CODEC.fieldOf("attribution").forGetter(ParsedEntrySnapshot::attribution),
                OrderStatus.CODEC.fieldOf("observedStatus").forGetter(ParsedEntrySnapshot::observedStatus),
                Codec.LONG.optionalFieldOf("expiresAt").forGetter(snapshot -> Optional.ofNullable(snapshot.expiresAt())),
                Codec.INT.fieldOf("contributorCount").forGetter(ParsedEntrySnapshot::contributorCount),
                Codec.BOOL.fieldOf("contributorsTruncated").forGetter(ParsedEntrySnapshot::contributorsTruncated)
        ).apply(instance, (slot, info, fill, claimable, attribution, observedStatus, expiresAt, contributorCount, contributorsTruncated) ->
                new ParsedEntrySnapshot(
                        slot,
                        info,
                        fill,
                        claimable,
                        attribution,
                        observedStatus,
                        expiresAt.orElse(null),
                        contributorCount,
                        contributorsTruncated)));

        public static @NotNull ParsedEntrySnapshot from(@NotNull ParsedPageOrder entry) {
            Integer slotIndex = entry.item() != null ? entry.item().slotIndex() : null;

            return new ParsedEntrySnapshot(
                    slotIndex != null ? slotIndex : -1,
                    entry.info(),
                    entry.fill(),
                    entry.claimable(),
                    entry.attribution(),
                    entry.observedStatus(),
                    entry.expiresAt().orElse(null),
                    entry.contributors().contributions().size(),
                    entry.contributors().truncated());
        }
    }

    /** Codec-serializable view of one pending {@link OrderRequest} at Orders page load. */
    public record RequestSnapshot(
            @NotNull String id,
            @NotNull String type,
            long timestamp,
            @NotNull String productId,
            @NotNull String description
    ) implements Describable {
        public static final Codec<RequestSnapshot> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.STRING.fieldOf("id").forGetter(RequestSnapshot::id),
                Codec.STRING.fieldOf("type").forGetter(RequestSnapshot::type),
                Codec.LONG.fieldOf("timestamp").forGetter(RequestSnapshot::timestamp),
                Codec.STRING.fieldOf("productId").forGetter(RequestSnapshot::productId),
                Codec.STRING.fieldOf("description").forGetter(RequestSnapshot::description)
        ).apply(instance, RequestSnapshot::new));

        public static @NotNull RequestSnapshot from(@NotNull OrderRequest<?> request) {
            return new RequestSnapshot(
                    request.id().toString(),
                    request.getClass().getSimpleName(),
                    request.timestamp(),
                    request.productId(),
                    request.describe());
        }

        @Override
        public @NotNull String describe() {
            return "[%s] %s".formatted(id.length() >= 8 ? id.substring(0, 8) : id, description);
        }
    }

    public record OrdersSnapshot(
            @NotNull String screenId,
            @NotNull String title,
            long capturedAtMs,
            @Nullable String profileName,
            @NotNull Map<Integer, Order> bySlot,
            @NotNull List<Order> offScreenOrders,
            @NotNull List<ParsedEntrySnapshot> parsedEntries,
            @NotNull List<RequestSnapshot> pendingRequests
    ) {
        private static final Codec<Map<Integer, Order>> BY_SLOT_CODEC = Codec.unboundedMap(
                Codec.STRING.xmap(Integer::parseInt, Object::toString),
                Order.CODEC);

        public static final Codec<OrdersSnapshot> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.STRING.fieldOf("screenId").forGetter(OrdersSnapshot::screenId),
                Codec.STRING.fieldOf("title").forGetter(OrdersSnapshot::title),
                Codec.LONG.fieldOf("capturedAtMs").forGetter(OrdersSnapshot::capturedAtMs),
                Codec.STRING.optionalFieldOf("profileName").forGetter(snapshot -> Optional.ofNullable(snapshot.profileName())),
                BY_SLOT_CODEC.fieldOf("bySlot").forGetter(OrdersSnapshot::bySlot),
                Order.CODEC.listOf().optionalFieldOf("offScreenOrders", List.of()).forGetter(OrdersSnapshot::offScreenOrders),
                ParsedEntrySnapshot.CODEC.listOf().fieldOf("parsedEntries").forGetter(OrdersSnapshot::parsedEntries),
                RequestSnapshot.CODEC.listOf().fieldOf("pendingRequests").forGetter(OrdersSnapshot::pendingRequests)
        ).apply(instance, (screenId, title, capturedAtMs, profileName, bySlot, offScreenOrders, parsedEntries, pendingRequests) ->
                new OrdersSnapshot(screenId, title, capturedAtMs, profileName.orElse(null), bySlot, offScreenOrders, parsedEntries, pendingRequests)));

        public OrdersSnapshot {
            bySlot = Map.copyOf(bySlot);
            offScreenOrders = List.copyOf(offScreenOrders);
            parsedEntries = List.copyOf(parsedEntries);
            pendingRequests = List.copyOf(pendingRequests);
        }
    }

    private static final AtomicReference<RenderedState> STATE = new AtomicReference<>(RenderedState.closed());

    private static @NotNull OrdersSnapshot snapshotOf(@NotNull RenderedState state, long capturedAtMs) {
        List<Order> offScreen = state.orders().stream()
                .filter(order -> !order.isVisible())
                .toList();

        return new OrdersSnapshot(
                Objects.requireNonNullElse(state.screenId(), ScreenManager.UNKNOWN_SCREEN_ID),
                state.title(),
                capturedAtMs,
                state.key() != null ? state.key().profileName() : null,
                state.bySlot(),
                offScreen,
                state.parsedEntries(),
                state.pendingRequests());
    }

    /** Captures a point-in-time snapshot of the current rendered orders state. */
    public static @NotNull OrdersSnapshot captureLiveSnapshot() {
        return snapshotOf(STATE.get(), System.currentTimeMillis());
    }

    /** Bumped atomically every time the slot → order mapping changes. */
    public static long generation() {
        return STATE.get().generation();
    }

    /** Returns {@code true} while the Orders page reconciliation layout is currently open. */
    public static boolean isOpen() {
        return STATE.get().open();
    }

    /** Returns the unmodifiable slot → order map for the current or most recently rendered Orders page. */
    public static @NotNull Map<Integer, Order> bySlot() {
        return STATE.get().bySlot();
    }

    /**
     * Stamps the confirmed per-slot layout from one Orders page reconciliation and marks
     * the index open. Always writes; never guarded against the current state. Also records the
     * lore-parsed entries and pending requests observed at page load into the snapshot history
     * under {@code screenId}.
     */
    public static void update(
            Map<Integer, Order> onScreenBySlot,
            List<Order> orders,
            @NotNull ProfileKey key,
            List<ParsedEntrySnapshot> parsedEntries,
            List<RequestSnapshot> pendingRequests,
            @NotNull String screenId,
            @NotNull String title
    ) {
        String cleanTitle = Util.stripFormatCodes(title);
        Map<Integer, Order> slotCopy = Map.copyOf(onScreenBySlot);
        List<Order> orderCopy = List.copyOf(orders);
        List<ParsedEntrySnapshot> parsedCopy = parsedEntries.stream()
                .sorted(Comparator.comparingInt(ParsedEntrySnapshot::slot))
                .toList();
        List<RequestSnapshot> requestCopy = List.copyOf(pendingRequests);

        RenderedState next = STATE.updateAndGet(current ->
                new RenderedState(current.generation() + 1L, true, screenId, cleanTitle, slotCopy, orderCopy, key, parsedCopy, requestCopy));

        SNAPSHOTS.record(snapshotOf(next, System.currentTimeMillis()));

        LOG.debug("{} slots confirmed ({} parsed, {} pending requests)",
                slotCopy.size(), parsedCopy.size(), requestCopy.size());
    }

    /**
     * Rebuilds the slot map from {@code orders}, retaining only actionable orders with a visible
     * slot position. A no-op while the index is open — {@link #update} has already stamped
     * authoritative reconciliation data for this tick and rebuilding from storage would
     * regress it.
     */
    public static void refresh(List<Order> orders, ProfileKey key) {
        applyRefresh(orders, key, false);
    }

    /**
     * Unconditionally clears {@code open} and rebuilds the slot map for {@code key}.
     * Used on profile switches so switching away while the Orders screen was open never
     * leaves the outgoing profile's orders indexed.
     */
    public static void forceRefresh(List<Order> orders, ProfileKey key) {
        applyRefresh(orders, key, true);
    }

    private static void applyRefresh(List<Order> orders, ProfileKey key, boolean force) {
        if (force) SNAPSHOTS.clear();
        if (!force && STATE.get().open()) return;

        List<Order> orderCopy = List.copyOf(orders);
        SlotIndexResult indexed = indexVisible(orderCopy);

        RenderedState next = STATE.updateAndGet(current -> (!force && current.open())
                ? current
                : current.refreshed(indexed.bySlot(), orderCopy, key, force));

        if (next.bySlot() == indexed.bySlot()) {
            reportCollisions(indexed.collisions(), key, orderCopy);
        }
    }

    /**
     * Projects a confirmed terminal order removal (e.g. a filled claim reconciled from chat)
     * onto the frozen open snapshot without reading {@link UserOrdersStorage}. Remaining frozen
     * {@link Order} objects stay insulated from background mutations while shifting forward to
     * match Hypixel's post-claim menu layout until the refreshed screen's {@link #update} arrives.
     */
    public static void projectRemoval(@NotNull ProfileKey key, @NotNull UUID orderId) {
        RenderedState current = STATE.get();
        if (!current.open() || !key.equals(current.key())) return;

        STATE.updateAndGet(state -> {
            if (!state.open() || !key.equals(state.key())) return state;

            List<Order> remaining = state.orders().stream()
                    .filter(order -> !order.id().equals(orderId))
                    .toList();
            if (remaining.size() == state.orders().size()) return state;

            List<Order> reindexed = List.copyOf(OrdersPageLayout.reindexActive(remaining));
            SlotIndexResult indexed = indexVisible(reindexed);
            return state.withOrders(indexed.bySlot(), reindexed);
        });
    }

    private record SlotCollision(int slot, Order existing, Order replacement) {}

    private record SlotIndexResult(Map<Integer, Order> bySlot, List<SlotCollision> collisions) {}

    private static SlotIndexResult indexVisible(List<Order> orders) {
        Map<Integer, Order> map = new HashMap<>();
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
                Map.copyOf(map),
                collisions == null ? List.of() : List.copyOf(collisions));
    }

    private static void reportCollisions(List<SlotCollision> collisions, @Nullable ProfileKey key, List<Order> orders) {
        if (collisions.isEmpty()) return;

        long visibleActionableCount = orders.stream()
                .filter(order -> order.isActionable() && order.slotPosition().isVisible())
                .count();
        String profileName = key != null ? key.profileName() : "<none>";

        for (SlotCollision collision : collisions) {
            PlayerChat.error(
                    LOG,
                    "rendered-orders-slot-collision",
                    "Duplicate Orders screen slot collision detected at slot #" + collision.slot(),
                    ErrorReport.create()
                            .field("slot", collision.slot())
                            .field("profile", profileName)
                            .field("existing", collision.existing())
                            .field("replacement", collision.replacement())
                            .field("visibleActionableCount", visibleActionableCount)
                            .field("totalOrdersCount", orders.size())
                            .attach(DebugDumpTopic.RESOLUTION));
        }
    }

    /** Returns the order anchored at {@code slot}, or empty if no order occupies it. */
    public static Optional<Order> get(int slot) {
        return Optional.ofNullable(STATE.get().bySlot().get(slot));
    }

    /** Flat list of orders that fed the current slot map. Empty in the zero state. */
    public static List<Order> orders() {
        return STATE.get().orders();
    }

    /** The profile key the current state was captured under. */
    public static Optional<ProfileKey> key() {
        return Optional.ofNullable(STATE.get().key());
    }

    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarScreenMatcher.any().except(BazaarScreenType.ORDERS_PAGE);

    @Override
    public ScreenMatcher<BazaarScreenType> screenConstraints() {
        return SCREENS;
    }

    /** Clears the {@code open} flag and returns whether it was previously {@code true}. */
    private boolean clearOpen() {
        return STATE.getAndUpdate(current -> current.open() ? current.withClosed() : current).open();
    }

    private void closeAndRefresh() {
        if (!clearOpen()) return;

        ProfileKey.current().ifPresent(key -> refresh(UserOrdersStorage.orders(key), key));
    }

    @Subscription(priority = Priority.HIGH)
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(useConstraintsInterface = true)
    private void onNonOrders(ContainerLoadedEvent ignored) {
        closeAndRefresh();
    }

    @Subscription(priority = Priority.HIGH)
    @OnlyOnSkyBlock
    private void onContainerClosed(ContainerCloseEvent ignored) {
        closeAndRefresh();
    }

    @Subscription(priority = Priority.HIGH)
    private void onProfileChange(ProfileChangeEvent ignored) {
        SNAPSHOTS.clear();
    }
}