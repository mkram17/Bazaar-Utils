package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequestBuffer;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.chat.BazaarChatEvent;
import com.github.mkram17.bazaarutils.misc.NotificationType;
import com.github.mkram17.bazaarutils.utils.PlayerActionUtil;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import org.jetbrains.annotations.NotNull;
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
    private static final OrderRequestBuffer BUFFER = new OrderRequestBuffer();

    public static boolean submit(@NotNull ProfileKey key, @NotNull OrderRequest<?> request) {
        if (!BUFFER.submit(key, request)) {
            Util.logMessage("OrderRequestAPI: dropped duplicate request (dedup-rejected): " + request.describe());

            return false;
        }

        PlayerActionUtil.notifyAll("Request submitted: " + request.describe(), NotificationType.ORDERDATA);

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

    public static <R extends OrderRequest<?>> @NotNull Optional<R> abort(
            @NotNull ProfileKey key,
            @NotNull Class<R> type) {
        var aborted = BUFFER.abort(key, type);

        if (aborted.isEmpty()) {
            Util.logMessage("OrderRequestAPI: abort missed — no pending %s request".formatted(type.getSimpleName()));
        } else {
            PlayerActionUtil.notifyAll("Request aborted: " + aborted.get().describe(), NotificationType.ORDERDATA);
        }

        return aborted;
    }

    @Subscription
    private void onBazaarError(BazaarChatEvent.Error.Generic event) {
        ProfileKey.current().ifPresent(key -> BUFFER.abort(key).ifPresentOrElse(
                aborted -> {
                    Util.logMessage("Aborted request on Bazaar error (%s): %s"
                            .formatted(event.message, aborted.describe()));
                    PlayerActionUtil.notifyAll(
                            "Request aborted: " + aborted.describe(), NotificationType.ORDERDATA);
                },
                () -> Util.logMessage("OrderRequestAPI: Bazaar error (%s) with no pending request to abort".formatted(event.message))
        ));
    }

    @Subscription(priority = Priority.HIGH)
    private void onProfileChange(ProfileChangeEvent ignored) {
        BUFFER.clear();
    }
}
