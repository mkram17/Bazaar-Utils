package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.data.HandledOrderAPI;
import com.github.mkram17.bazaarutils.data.TransactionAPI;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.utils.BoundedHistory;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.debug.DebugBuilder;
import com.github.mkram17.bazaarutils.utils.debug.DebugDump;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.Debuggable;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.LongSupplier;

/**
 * Bounded post-commit audit trail of recent order resolution transitions across screen and chat data sources.
 */
public final class OrderResolutionAudit {
    public static final int CAPACITY = 20;

    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OrderResolutionAudit.class);
    private static final OrderResolutionAudit DEFAULT = new OrderResolutionAudit();
    private static final ScopedValue<OrderResolutionAudit> SCOPED = ScopedValue.newInstance();

    private static @NotNull OrderResolutionAudit current() {
        return SCOPED.orElse(DEFAULT);
    }

    private final int capacity;
    private final BoundedHistory<Entry> history;
    private final LongSupplier clock;

    private OrderResolutionAudit() {
        this(CAPACITY, System::currentTimeMillis);
    }

    public OrderResolutionAudit(int capacity, @NotNull LongSupplier clock) {
        this.capacity = capacity;
        this.history = new BoundedHistory<>(capacity);
        this.clock = clock;
    }

    // ── Public API ────────────────────────────────────────────────────────────

    public static <T, X extends Throwable> @NotNull T callWith(
            @NotNull OrderResolutionAudit audit,
            @NotNull ScopedValue.CallableOp<T, X> op
    ) throws X {
        return ScopedValue.where(SCOPED, audit).call(op);
    }

    public static void runWith(@NotNull OrderResolutionAudit audit, @NotNull Runnable action) {
        ScopedValue.where(SCOPED, audit).run(action);
    }

    public static @NotNull Batch newBatch() {
        return current().createBatch();
    }

    public static void record(
            @NotNull ProfileKey key,
            @NotNull Class<?> source,
            @NotNull String summary,
            @NotNull String path,
            @NotNull Order order
    ) {
        current().recordEntry(key, source, summary, path, order);
    }

    public static void recordFlip(
            @NotNull ProfileKey key,
            @NotNull Class<?> source,
            @NotNull String summary,
            @NotNull String path,
            @NotNull Order buyAfter,
            @NotNull Order newSell
    ) {
        current().recordFlipEntry(key, source, summary, path, buyAfter, newSell);
    }

    public static @NotNull List<Entry> recent() {
        return current().recentEntries();
    }

    // ── Debug ─────────────────────────────────────────────────────────────────

    public static final @NotNull DebugDumpTopic TOPIC =
            DebugDumpTopic.of("orders/resolution", "Order Resolution & Synthesis");

    @DebugDump
    public static final DebugDumpEntry DUMP = DebugDumpEntry.live(TOPIC, dump -> {
        OrderResolutionAudit audit = current();
        dump.subtitle("(last " + audit.capacity + ")");

        Optional<Order> focused = HandledOrderAPI.get();
        Optional<TransactionConfirmationParser.ParsedConfirmation.Submitted> confirm = TransactionAPI.get();
        if (focused.isPresent() || confirm.isPresent()) {
            dump.section("Staged Now", section -> {
                section.field("focused", focused.map(Order::describe).orElse("none"));
                section.field("confirm", confirm.map(TransactionConfirmationParser.ParsedConfirmation::describe).orElse("none"));
            });
        }

        dump.list("Recent Resolutions (newest -> oldest)", audit.recentEntries());
    });

    // ── Internal Operations ───────────────────────────────────────────────────

    @NotNull Batch createBatch() {
        return new Batch();
    }

    void recordEntry(
            @NotNull ProfileKey key,
            @NotNull Class<?> source,
            @NotNull String summary,
            @NotNull String path,
            @NotNull Order order
    ) {
        record(new Entry(clock.getAsLong(), key.profileName(), source.getSimpleName(), summary, path, order, null));
    }

    void recordFlipEntry(
            @NotNull ProfileKey key,
            @NotNull Class<?> source,
            @NotNull String summary,
            @NotNull String path,
            @NotNull Order buyAfter,
            @NotNull Order newSell
    ) {
        record(new Entry(clock.getAsLong(), key.profileName(), source.getSimpleName(), summary, path, buyAfter, newSell));
    }

    public void clear() {
        history.clear();
    }

    public @NotNull List<Entry> recentEntries() {
        return history.snapshot();
    }

    private void clearOnProfileChange() {
        int cleared = history.size();
        history.clear();
        if (cleared > 0) {
            LOG.debug("Cleared {} order resolution audit entry(ies) on profile change", cleared);
        }
    }

    private void record(@NotNull Entry entry) {
        history.record(entry);
        if (entry.secondaryOrder() != null) {
            LOG.info("[{}] {} ({}) — {}: {} → {}",
                    entry.profileName(), entry.source(), entry.path(), entry.summary(),
                    entry.order(), entry.secondaryOrder());
        } else {
            LOG.info("[{}] {} ({}) — {}: {}",
                    entry.profileName(), entry.source(), entry.path(), entry.summary(), entry.order());
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────────

    @BazaarUtilsModule(priority = Priority.HIGH)
    public static final class Listener {
        @Subscription(priority = Priority.FIRST)
        private void onProfileChange(@NotNull ProfileChangeEvent ignored) {
            current().clearOnProfileChange();
        }
    }

    public record Entry(
            long timestampMs,
            @NotNull String profileName,
            @NotNull String source,
            @NotNull String summary,
            @NotNull String path,
            @Nullable Order order,
            @Nullable Order secondaryOrder
    ) implements Debuggable.Item {
        @Override
        public @NotNull Object debugHeader() {
            return "[%s] %s -> %s".formatted(TimeUtil.formatTimestampWithAge(timestampMs), source, summary);
        }

        @Override
        public void writeDebug(@NotNull DebugBuilder item) {
            item.field("profile", profileName)
                    .field("path", path);
            if (order != null) {
                item.field("order", order.debugHeader()).embed(order);
            }
            if (secondaryOrder != null) {
                item.section("newSell", section ->
                        section.field("order", secondaryOrder.debugHeader()).embed(secondaryOrder));
            }
        }
    }

    /** Staged multi-phase batch bound to the owning {@link OrderResolutionAudit}; flush strictly post-commit. */
    public final class Batch {
        private final List<Pending> pending = new ArrayList<>();

        private Batch() {}

        public void record(
                @NotNull ProfileKey key,
                @NotNull Class<?> source,
                @NotNull String summary,
                @NotNull String path,
                @NotNull Order order
        ) {
            pending.add(new Pending(key, source, summary, path, order, null));
        }

        public void recordFlip(
                @NotNull ProfileKey key,
                @NotNull Class<?> source,
                @NotNull String summary,
                @NotNull String path,
                @NotNull Order buyAfter,
                @NotNull Order newSell
        ) {
            pending.add(new Pending(key, source, summary, path, buyAfter, newSell));
        }

        public void flush() {
            for (Pending item : pending) {
                if (item.secondaryOrder() != null) {
                    OrderResolutionAudit.this.recordFlipEntry(
                            item.key(), item.source(), item.summary(), item.path(),
                            item.order(), item.secondaryOrder());
                } else {
                    OrderResolutionAudit.this.recordEntry(
                            item.key(), item.source(), item.summary(), item.path(),
                            item.order());
                }
            }

            pending.clear();
        }

        private record Pending(
                @NotNull ProfileKey key,
                @NotNull Class<?> source,
                @NotNull String summary,
                @NotNull String path,
                @NotNull Order order,
                @Nullable Order secondaryOrder
        ) {}
    }
}
