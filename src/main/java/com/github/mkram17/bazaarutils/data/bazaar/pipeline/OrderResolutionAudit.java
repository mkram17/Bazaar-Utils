package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.HandledOrderAPI;
import com.github.mkram17.bazaarutils.data.TransactionAPI;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.utils.BoundedHistory;
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DebugDump;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpBuilder;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpProvider;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.dumps.formatters.OrderDumpFormatter;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;

import java.util.List;

/**
 * Bounded audit trail of recent order resolution transitions across screen and chat data sources.
 */
@Module
public final class OrderResolutionAudit extends BUListener {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OrderResolutionAudit.class);
    private static final int CAPACITY = 20;
    private static final BoundedHistory<Entry> HISTORY = new BoundedHistory<>(CAPACITY);

    @DebugDump
    public static final DebugDumpProvider DEBUG_DUMP = DebugDumpProvider.of(DebugDumpTopic.RESOLUTION, 60, OrderResolutionAudit::buildDebugDump);

    public OrderResolutionAudit() {}

    public static @NotNull DebugDumpBuilder.RootDump buildDebugDump() {
        var focusedOpt = HandledOrderAPI.get();
        var confirmOpt = TransactionAPI.get();

        List<Entry> entries = recent();

        var root = DebugDumpBuilder.root("Bazaar Utils - Order Resolution & Synthesis (last 20)");
        if (focusedOpt.isPresent() || confirmOpt.isPresent()) {
            root.section("Staged Now", staged -> staged
                    .field("focused", focusedOpt.map(Order::describe).orElse("none"))
                    .field("confirm", confirmOpt.map(TransactionConfirmationParser.ParsedConfirmation::describe).orElse("none")));
        }

        root.list("Recent Resolutions (newest -> oldest)", list -> {
            if (entries.isEmpty()) {
                list.item("none");
                return;
            }

            for (Entry entry : entries) {
                String ts = TimeUtil.formatTimestampWithAge(entry.timestampMs());

                list.item("[%s] %s -> %s".formatted(ts, entry.source(), entry.summary()), nested -> {
                    nested.field("profile", entry.profileName())
                            .field("path", entry.path());
                    if (entry.order() != null) {
                        nested.field("order", OrderDumpFormatter.orderHeader(entry.order()));
                        OrderDumpFormatter.appendOrderFields(nested, entry.order(), true);
                    }
                    if (entry.secondaryOrder() != null) {
                        nested.section("newSell", sellSection -> {
                            sellSection.field("order", OrderDumpFormatter.orderHeader(entry.secondaryOrder()));
                            OrderDumpFormatter.appendOrderFields(sellSection, entry.secondaryOrder(), true);
                        });
                    }
                    if (entry.detail() != null && !entry.detail().isBlank()) {
                        nested.field("detail", entry.detail());
                    }
                });
            }
        });

        return root;
    }

    public record Entry(
            long timestampMs,
            @NotNull String profileName,
            @NotNull String source,
            @NotNull String summary,
            @NotNull String path,
            @Nullable Order order,
            @Nullable Order secondaryOrder,
            @Nullable String detail
    ) implements Describable {
        @Override
        public @NotNull String describe() {
            String base = "%s [%s]: %s (%s)".formatted(source, profileName, summary, path);
            if (order != null) return base + " — " + order.describe();
            if (detail != null && !detail.isBlank()) return base + " — " + detail;
            return base;
        }
    }

    public static void record(
            @NotNull ProfileKey key,
            @NotNull Class<?> source,
            @NotNull String summary,
            @NotNull String path,
            @NotNull Order order) {
        HISTORY.record(new Entry(System.currentTimeMillis(), key.profileName(), source.getSimpleName(), summary, path, order, null, null));
    }

    public static void recordFlip(
            @NotNull ProfileKey key,
            @NotNull Class<?> source,
            @NotNull String summary,
            @NotNull String path,
            @NotNull Order buyAfter,
            @NotNull Order newSell) {
        HISTORY.record(new Entry(System.currentTimeMillis(), key.profileName(), source.getSimpleName(), summary, path, buyAfter, newSell, null));
    }

    public static void record(
            @NotNull ProfileKey key,
            @NotNull Class<?> source,
            @NotNull String summary,
            @NotNull String path,
            @NotNull String detail) {
        HISTORY.record(new Entry(System.currentTimeMillis(), key.profileName(), source.getSimpleName(), summary, path, null, null, detail));
    }

    public static @NotNull List<Entry> recent() {
        return HISTORY.snapshot();
    }

    @Subscription(priority = Priority.HIGH)
    private void onProfileChange(ProfileChangeEvent ignored) {
        int cleared = HISTORY.size();
        HISTORY.clear();

        if (cleared > 0) {
            LOG.debug("Cleared {} order resolution audit entry(ies) on profile change", cleared);
        }
    }
}