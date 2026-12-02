package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequestBuffer;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.chat.BazaarChatEvent;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DebugDump;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.dev.dumps.DebugDumpBuilder;
import com.github.mkram17.bazaarutils.utils.dev.dumps.DebugDumpProvider;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Post-wire Transactional Outbox facade over the profile-scoped {@link OrderRequestBuffer}.
 *
 * <p>Records immutable, client-initiated {@link OrderRequest} commands the moment a Bazaar
 * action crosses the wire to Hypixel, bridges unordered chat and Orders-screen settlement via
 * reconciled tombstones, and aborts in-flight commands on venue rejection
 * ({@link BazaarChatEvent.Error}) or profile switch. Pre-submit UI state lives strictly in
 * {@link TransactionAPI} and {@link HandledOrderAPI}, never here.
 */
@Module
public final class OrderRequestAPI extends BUListener {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OrderRequestAPI.class);

    private static final OrderRequestBuffer BUFFER = new OrderRequestBuffer();

    @DebugDump
    public static final DebugDumpProvider DEBUG_DUMP = DebugDumpProvider.of("requests", 50, OrderRequestAPI::buildDebugDump);

    public static @NotNull DebugDumpBuilder.RootDump buildDebugDump() {
        OrderRequestBuffer.DebugSnapshot snapshot = BUFFER.captureDebugSnapshot();
        List<String> livePending = snapshot.livePending();
        List<String> liveTombstones = snapshot.liveTombstones();
        List<OrderRequestBuffer.RequestOutcome> outcomes = snapshot.recentOutcomes();

        DebugDumpBuilder.RootDump root = DebugDumpBuilder.root("Bazaar Utils - Request Buffer (last 20)");
        root.field("Live Now", "%d pending, %d tombstones".formatted(
                livePending.size(),
                liveTombstones.size()));

        if (!livePending.isEmpty()) {
            root.list("Live Pending", list -> livePending.forEach(list::item));
        }
        if (!liveTombstones.isEmpty()) {
            root.list("Live Tombstones", list -> liveTombstones.forEach(list::item));
        }

        root.list("Recent Outcomes (newest -> oldest)", list -> {
            if (outcomes.isEmpty()) {
                list.item("none");

                return;
            }

            for (OrderRequestBuffer.RequestOutcome outcome : outcomes) {
                String shortId = outcome.request().id().toString().substring(0, 8);
                String finishedAt = TimeUtil.formatTimestampWithAge(outcome.finishedAtMs());

                list.item("[%s] [%s] %s".formatted(finishedAt, shortId, outcome.request().describe()), nested ->
                        nested.field("result", outcome.kind().describe()));
            }
        });

        return root;
    }

    public static boolean submit(@NotNull ProfileKey key, @NotNull OrderRequest<?> request) {
        if (!BUFFER.submit(key, request)) {
            LOG.debug("Dropped duplicate request (dedup-rejected): {}", request);

            return false;
        }

        LOG.debug("Request submitted: {}", request);

        return true;
    }

    public static @NotNull List<OrderRequest<?>> pending(@NotNull ProfileKey key) {
        return BUFFER.pending(key);
    }

    public static <R extends OrderRequest<?>> @NotNull OrderRequestBuffer.Lookup<R> resolve(
            @NotNull ProfileKey key,
            @NotNull Class<R> type,
            @NotNull Predicate<R> match,
            @NotNull BazaarDataOrigin.UserPositionEvent caller,
            @NotNull Class<?> callerSource) {
        return BUFFER.resolve(key, type, match, caller, callerSource);
    }

    public static void reconcile(
            @NotNull ProfileKey key,
            @NotNull UUID requestId,
            @NotNull BazaarDataOrigin.UserPositionEvent by,
            @NotNull Class<?> source) {
        BUFFER.reconcile(key, requestId, by, source);
    }

    public static void reconcileAll(
            @NotNull ProfileKey key,
            @NotNull Collection<UUID> requestIds,
            @NotNull BazaarDataOrigin.UserPositionEvent by,
            @NotNull Class<?> source) {
        BUFFER.reconcileAll(key, requestIds, by, source);
    }

    public static @NotNull Optional<OrderRequest<?>> discard(
            @NotNull ProfileKey key,
            @NotNull UUID requestId) {
        return BUFFER.discard(key, requestId);
    }

    public static @NotNull Optional<OrderRequest<?>> abort(
            @NotNull ProfileKey key,
            @Nullable String reason) {
        var aborted = BUFFER.abort(key, reason);

        if (aborted.isEmpty()) {
            LOG.debug("Abort missed ({}) — no pending request", reason);
        } else {
            logAbort(aborted.get(), reason);
        }

        return aborted;
    }

    public static <R extends OrderRequest<?>> @NotNull Optional<R> abort(
            @NotNull ProfileKey key,
            @NotNull Class<R> type) {
        return abort(key, type, null);
    }

    public static <R extends OrderRequest<?>> @NotNull Optional<R> abort(
            @NotNull ProfileKey key,
            @NotNull Class<R> type,
            @Nullable String reason) {
        var aborted = BUFFER.abort(key, type, reason);

        if (aborted.isEmpty()) {
            LOG.debug("Abort missed ({}) — no pending {} request", reason, type.getSimpleName());
        } else {
            logAbort(aborted.get(), reason);
        }

        return aborted;
    }

    private static void logAbort(@NotNull OrderRequest<?> request, @Nullable String reason) {
        if (reason != null && !reason.isBlank()) {
            LOG.warn("Aborted request ({}): {}", reason, request);
        } else {
            LOG.debug("Request aborted: {}", request);
        }
    }

    public static @NotNull List<OrderRequestBuffer.RequestOutcome> recentOutcomes() {
        return BUFFER.recentOutcomes();
    }

    public static int pendingCount() {
        return BUFFER.pendingCount();
    }

    public static int tombstoneCount() {
        return BUFFER.tombstoneCount();
    }

    @Subscription
    private void onBazaarError(BazaarChatEvent.Error.Generic event) {
        ProfileKey.current().ifPresent(key -> abort(key, event.message));
    }

    @Subscription(priority = Priority.HIGH)
    private void onProfileChange(ProfileChangeEvent ignored) {
        OrderRequestBuffer.ClearCounts cleared = BUFFER.clear();

        if (cleared.pending() > 0 || cleared.tombstones() > 0) {
            LOG.debug("Cleared {} pending request(s) and {} tombstone(s) on profile change", cleared.pending(), cleared.tombstones());
        }
    }
}