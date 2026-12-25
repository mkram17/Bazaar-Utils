package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderProgress;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderSlotPosition;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import net.fabricmc.loader.api.FabricLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrderSettlementTest {
    @TempDir
    Path tempConfigDir;

    // ── Tests ─────────────────────────────────────────────────────────────

    @Test
    void doesNotRecordAuditWhenStorageApplyThrows() throws Exception {
        OrderResolutionAudit audit = new OrderResolutionAudit(OrderResolutionAudit.CAPACITY, () -> 100L);
        ProfileKey profile = new ProfileKey(UUID.randomUUID(), "TestProfile");
        BazaarDataOrigin.OrderPlaced origin = new BazaarDataOrigin.OrderPlaced(100L);

        FabricLoader loader = Mockito.mock(FabricLoader.class);
        Mockito.when(loader.getConfigDir()).thenReturn(tempConfigDir);

        OrderResolutionAudit.runWith(audit, () -> {
            try (MockedStatic<FabricLoader> fabricLoader = Mockito.mockStatic(FabricLoader.class)) {
                fabricLoader.when(FabricLoader::getInstance).thenReturn(loader);
                OrderResolutionAudit.Batch batch = OrderResolutionAudit.newBatch();
                batch.record(profile, OrderSettlementTest.class, "Placed 64x", "request", sampleOrder(100L));

                assertThrows(
                        IllegalStateException.class,
                        () -> {
                            OrderSettlement.commit(
                                    profile,
                                    List.of(),
                                    origin,
                                    orders -> {
                                        throw new IllegalStateException("disk failed");
                                    });
                            batch.flush();
                        });
            }
        });

        assertTrue(audit.recentEntries().isEmpty());
    }

    @Test
    void batchFlushesWithInjectedAuditClockOnce() throws Exception {
        OrderResolutionAudit audit = new OrderResolutionAudit(OrderResolutionAudit.CAPACITY, () -> 100L);
        ProfileKey profile = new ProfileKey(UUID.randomUUID(), "TestProfile");
        Order order = sampleOrder(100L);
        BazaarDataOrigin.OrderPlaced origin = new BazaarDataOrigin.OrderPlaced(100L);

        FabricLoader loader = Mockito.mock(FabricLoader.class);
        Mockito.when(loader.getConfigDir()).thenReturn(tempConfigDir);

        OrderResolutionAudit.runWith(audit, () -> {
            try (MockedStatic<FabricLoader> fabricLoader = Mockito.mockStatic(FabricLoader.class)) {
                fabricLoader.when(FabricLoader::getInstance).thenReturn(loader);
                OrderResolutionAudit.Batch batch = OrderResolutionAudit.newBatch();
                batch.record(profile, OrderSettlementTest.class, "Placed 64x", "request", order);

                OrderSettlement.commit(profile, List.of(), origin, orders -> orders);
                batch.flush();
                batch.flush();
                assertEquals(List.of(), UserOrdersStorage.orders(profile));
            }
        });

        assertEquals(1, audit.recentEntries().size());
        OrderResolutionAudit.Entry recorded = audit.recentEntries().getFirst();
        assertEquals(100L, recorded.timestampMs());
        assertEquals("Placed 64x", recorded.summary());
        assertEquals(order, recorded.order());
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static Order sampleOrder(long timestampMs) {
        return new Order(
                UUID.randomUUID(),
                "ENCHANTED_DIAMOND",
                TransactionType.Side.BUY,
                PriceInfo.exact(1000.0),
                64,
                OrderProgress.exact(0, 0),
                new OrderSlotPosition.OffScreen(0),
                OrderStatus.Set.INSTANCE,
                timestampMs,
                timestampMs,
                OrderAttribution.Self.INSTANCE,
                Optional.empty());
    }
}
