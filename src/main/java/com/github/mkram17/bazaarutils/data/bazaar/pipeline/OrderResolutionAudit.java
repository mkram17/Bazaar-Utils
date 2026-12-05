package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.HandledOrderAPI;
import com.github.mkram17.bazaarutils.data.TransactionAPI;
import com.github.mkram17.bazaarutils.utils.BoundedHistory;
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DebugDump;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.dev.dumps.DebugDumpBuilder;
import com.github.mkram17.bazaarutils.utils.dev.dumps.DebugDumpProvider;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * Bounded audit trail of recent order resolution transitions across screen and chat data sources.
 */
public final class OrderResolutionAudit {
    private static final int CAPACITY = 20;
    private static final BoundedHistory<Entry> HISTORY = new BoundedHistory<>(CAPACITY);

    @DebugDump
    public static final DebugDumpProvider DEBUG_DUMP = DebugDumpProvider.of("resolution", 60, OrderResolutionAudit::buildDebugDump);

    public static @NotNull DebugDumpBuilder.RootDump buildDebugDump() {
        var focusedOpt = HandledOrderAPI.get();
        var confirmOpt = TransactionAPI.get();

        List<Entry> entries = recent();

        var root = DebugDumpBuilder.root("Bazaar Utils - Order Resolution & Synthesis (last 20)");
        if (focusedOpt.isPresent() || confirmOpt.isPresent()) {
            String focused = focusedOpt.map(Order::describe).orElse("none");
            String confirm = confirmOpt.map(OrderInfo::describe).orElse("none");
            root.field("Staged Now", "focused=%s | confirm=%s".formatted(focused, confirm));
        }

        root.list("Recent Resolutions (newest -> oldest)", list -> {
            if (entries.isEmpty()) {
                list.item("none");

                return;
            }

            for (Entry entry : entries) {
                String ts = TimeUtil.formatTimestampWithAge(entry.timestampMs());

                list.item("[%s] %s -> %s".formatted(ts, entry.source(), entry.summary()), nested -> {
                    if (entry.detail().isEmpty()) {
                        nested.field("path", entry.path());
                    } else {
                        nested.field("path", entry.path() + " | " + entry.detail());
                    }
                });
            }
        });

        return root;
    }

    private OrderResolutionAudit() {}

    public record Entry(
            long timestampMs,
            @NotNull String source,
            @NotNull String summary,
            @NotNull String path,
            @NotNull String detail
    ) implements Describable {
        @Override
        public @NotNull String describe() {
            return detail.isEmpty()
                    ? "%s: %s (%s)".formatted(source, summary, path)
                    : "%s: %s (%s) — %s".formatted(source, summary, path, detail);
        }
    }

    public static void record(
            @NotNull Class<?> source,
            @NotNull String summary,
            @NotNull String path,
            @NotNull String detail) {
        HISTORY.record(new Entry(System.currentTimeMillis(), source.getSimpleName(), summary, path, detail));
    }

    public static @NotNull List<Entry> recent() {
        return HISTORY.snapshot();
    }
}