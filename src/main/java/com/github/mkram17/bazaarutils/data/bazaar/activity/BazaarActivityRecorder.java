package com.github.mkram17.bazaarutils.data.bazaar.activity;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.data.TaxAPI;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversions;
import com.github.mkram17.bazaarutils.data.stored.BazaarActivityStorage;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.events.bazaar.activity.BazaarActivityRecordedEvent;
import com.github.mkram17.bazaarutils.events.bazaar.chat.market.InstantDealChatEvent;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;

import com.google.common.collect.ImmutableMap;
import org.jspecify.annotations.NullMarked;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;

import java.util.UUID;

/**
 * Records {@link UserOrderEvent} lifecycle transitions (routed per {@link ProfileKey})
 * and {@link InstantDealChatEvent} executions into {@link BazaarActivityStorage}.
 */
@NullMarked
@BazaarUtilsModule
public final class BazaarActivityRecorder {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(BazaarActivityRecorder.class);

    // ── Event adapters ────────────────────────────────────────────────────────

    @Subscription(priority = Priority.HIGHEST)
    private void onPlaced(UserOrderEvent.Placed event) {
        recordOrderEvent(event);
    }

    @Subscription(priority = Priority.HIGHEST)
    private void onPartiallyFilled(UserOrderEvent.PartiallyFilled event) {
        recordOrderEvent(event);
    }

    @Subscription(priority = Priority.HIGHEST)
    private void onFilled(UserOrderEvent.Filled event) {
        recordOrderEvent(event);
    }

    @Subscription(priority = Priority.HIGHEST)
    private void onClaimed(UserOrderEvent.Claimed event) {
        recordOrderEvent(event);
    }

    @Subscription(priority = Priority.HIGHEST)
    private void onExpired(UserOrderEvent.Expired event) {
        recordOrderEvent(event);
    }

    @Subscription(priority = Priority.HIGHEST)
    private void onCancelled(UserOrderEvent.Cancelled event) {
        recordOrderEvent(event);
    }

    @Subscription(priority = Priority.HIGHEST)
    private void onFlipped(UserOrderEvent.Flipped event) {
        recordOrderEvent(event);
    }

    @Subscription(priority = Priority.HIGHEST)
    private void onInstantBuy(InstantDealChatEvent.InstantBuy event) {
        recordInstantDeal(event);
    }

    @Subscription(priority = Priority.HIGHEST)
    private void onInstantSell(InstantDealChatEvent.InstantSell event) {
        recordInstantDeal(event);
    }

    // ── Exhaustive transitions ────────────────────────────────────────────────

    static BazaarActivityStorage.ActivityOp transitionFor(UserOrderEvent event) {
        return switch (event) {
            case UserOrderEvent.Placed placed -> BazaarActivityStorage.ActivityOp.append(BazaarActivityRecord.OrderActivity.fromOrder(placed.getOrder()));
            case UserOrderEvent.PartiallyFilled ignored -> BazaarActivityStorage.ActivityOp.upsertOrder(event.getOrder());
            case UserOrderEvent.Filled ignored -> BazaarActivityStorage.ActivityOp.upsertOrder(event.getOrder());
            case UserOrderEvent.Claimed ignored -> BazaarActivityStorage.ActivityOp.upsertOrder(event.getOrder());
            case UserOrderEvent.Expired ignored -> BazaarActivityStorage.ActivityOp.upsertOrder(event.getOrder());
            case UserOrderEvent.Cancelled ignored -> BazaarActivityStorage.ActivityOp.upsertOrder(event.getOrder());
            case UserOrderEvent.Flipped flipped -> BazaarActivityStorage.ActivityOp.recordFlip(flipped.getOrder(), flipped.getNewOrder());
        };
    }

    private static void recordOrderEvent(UserOrderEvent event) {
        ProfileKey profileKey = event.getProfileKey();
        ImmutableMap<UUID, BazaarActivityRecord> snapshot = BazaarActivityStorage.apply(profileKey, transitionFor(event));

        emitRecorded(profileKey, snapshot, event.getOrder().id());

        if (event instanceof UserOrderEvent.Flipped flipped) {
            emitRecorded(profileKey, snapshot, flipped.getNewOrder().id());
        }
    }

    private static void recordInstantDeal(InstantDealChatEvent event) {
        int amount = switch (event) {
            case InstantDealChatEvent.InstantBuy buy -> buy.amount;
            case InstantDealChatEvent.InstantSell sell -> sell.amount;
        };
        if (amount <= 0) return;

        String productName = switch (event) {
            case InstantDealChatEvent.InstantBuy buy -> buy.product;
            case InstantDealChatEvent.InstantSell sell -> sell.product;
        };
        ProductInfo product = ProductInfo.fromDisplayName(productName).orElse(null);
        if (product == null) {
            BazaarConversions.reportUnresolvedProduct(LOG, productName);
            return;
        }

        ProfileKey profileKey = ProfileKey.current().orElse(null);
        if (profileKey == null) {
            LOG.warn("Instant deal activity dropped (no active profile) — product={}", product.getProductId());

            return;
        }

        BazaarActivityRecord record = switch (event) {
            case InstantDealChatEvent.InstantBuy buy -> new BazaarActivityRecord.InstantBuy(
                    UUID.randomUUID(),
                    product.getProductId(),
                    buy.totalCoins,
                    buy.amount,
                    buy.receivedAt
            );
            case InstantDealChatEvent.InstantSell sell -> new BazaarActivityRecord.InstantSell(
                    UUID.randomUUID(),
                    product.getProductId(),
                    sell.totalCoins,
                    TaxAPI.effectiveTax(profileKey),
                    sell.amount,
                    sell.receivedAt
            );
        };

        ImmutableMap<UUID, BazaarActivityRecord> snapshot = BazaarActivityStorage.apply(profileKey, BazaarActivityStorage.ActivityOp.append(record));

        emitRecorded(profileKey, snapshot, record.id());
    }

    private static void emitRecorded(
            ProfileKey profileKey,
            ImmutableMap<UUID, BazaarActivityRecord> snapshot,
            UUID recordId
    ) {
        BazaarActivityRecord committed = snapshot.get(recordId);
        if (committed != null) {
            new BazaarActivityRecordedEvent(profileKey, committed).post(BazaarUtils.EVENT_BUS);
        }
    }
}
