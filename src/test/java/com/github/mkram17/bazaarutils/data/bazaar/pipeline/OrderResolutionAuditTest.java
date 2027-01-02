package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.RequestFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.pipeline.OrderResolutionAuditFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.MutableClock;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("OrderResolutionAudit")
class OrderResolutionAuditTest {
    private static final ProfileKey PROFILE = RequestFixtures.profile("Cucumber");
    private static final long INITIAL_CLOCK_MS = 1_700_000_000_000L;

    private final MutableClock clock = MutableClock.at(Instant.ofEpochMilli(INITIAL_CLOCK_MS));

    @RegisterExtension
    final OrderResolutionAuditFixture audit = OrderResolutionAuditFixture.extension(clock::millis);

    @BeforeEach
    void setUp() {
        clock.set(Instant.ofEpochMilli(INITIAL_CLOCK_MS));
    }

    @Nested
    @DisplayName("Empty history")
    class EmptyHistory {
        @Test
        @DisplayName("recent() is empty and DUMP renders none placeholder")
        void recentIsEmptyAndDebugDumpRendersNonePlaceholder() {
            assertTrue(OrderResolutionAudit.recent().isEmpty());
            assertTrue(audit.entries().isEmpty());

            String body = audit.plainBody();
            assertTrue(body.contains("# Bazaar Utils - Order Resolution & Synthesis (last 20)"));
            assertTrue(body.contains("Recent Resolutions (newest -> oldest):"));
            assertTrue(body.contains("- none"));
        }
    }

    @Nested
    @DisplayName("Capacity eviction, batch flush, and clock timestamps")
    class CapacityEviction {
        @Test
        @DisplayName("retains the 20 newest entries in newest-first order across record() calls")
        void retainsTwentyNewestEntriesAcrossCapacityEviction() {
            Order order = OrderFixtures.buy("ENCHANTED_MITHRIL").price(10.0).amount(64).placedAt(500L).filledAt(1_000L).build();

            for (int index = 1; index <= 24; index++) {
                clock.set(Instant.ofEpochMilli(INITIAL_CLOCK_MS + index * 1_000L));
                OrderResolutionAudit.record(PROFILE, OrderResolutionAuditTest.class, "entry-" + index, "test-path", order);
            }

            List<OrderResolutionAudit.Entry> recent = OrderResolutionAudit.recent();
            assertEquals(20, recent.size());
            assertEquals("entry-24", recent.getFirst().summary());
            assertEquals("entry-5", recent.getLast().summary());
            assertEquals(INITIAL_CLOCK_MS + 24_000L, recent.getFirst().timestampMs());
            assertEquals(INITIAL_CLOCK_MS + 5_000L, recent.getLast().timestampMs());
        }

        @Test
        @DisplayName("DUMP formats entry clock timestamps and profile/path metadata")
        void debugDumpFormatsEntryClockTimestamps() {
            long recordedAt = 1_700_000_123_456L;
            clock.set(Instant.ofEpochMilli(recordedAt));
            Order order = OrderFixtures.buyOrder("ENCHANTED_MITHRIL", 10.0, 64, 500L);

            OrderResolutionAudit.record(PROFILE, OrderResolutionAuditTest.class, "placed-order", "request-hit", order);

            String body = audit.plainBody();
            assertTrue(body.contains(TimeUtil.formatLocalTime(recordedAt)));
            assertTrue(body.contains("OrderResolutionAuditTest -> placed-order"));
            assertTrue(body.contains("profile: Cucumber"));
            assertTrue(body.contains("path: request-hit"));
        }

        @Test
        @DisplayName("Batch.flush() records entries with injected clock exactly once")
        void batchFlushesWithInjectedAuditClockOnce() {
            clock.set(Instant.ofEpochMilli(100L));
            Order order = OrderFixtures.buyOrder("ENCHANTED_DIAMOND", 1_000.0, 64, 100L);

            OrderResolutionAudit.Batch batch = OrderResolutionAudit.newBatch();
            batch.record(PROFILE, OrderResolutionAuditTest.class, "Placed 64x", "request", order);
            batch.flush();
            batch.flush();

            assertEquals(1, audit.entries().size());
            OrderResolutionAudit.Entry recorded = audit.entries().getFirst();
            assertEquals(100L, recorded.timestampMs());
            assertEquals("Placed 64x", recorded.summary());
            assertEquals(order, recorded.order());
        }
    }

    @Nested
    @DisplayName("Flip entry and debug dump formatting")
    class FlipFormatting {
        @Test
        @DisplayName("recordFlip() preserves secondary sell order and renders newSell section after eviction")
        void recordFlipStoresSecondaryOrderAndFormatsNewSellSection() {
            Order buyOrder = OrderFixtures.buy("ENCHANTED_MITHRIL").price(10.0).amount(64).placedAt(500L).filledAt(1_000L).build();
            Order sellOrder = OrderFixtures.sell("ENCHANTED_MITHRIL")
                    .price(12.0)
                    .amount(64)
                    .slot(12)
                    .placedAt(2_000L)
                    .build();

            for (int index = 1; index <= 24; index++) {
                OrderResolutionAudit.record(PROFILE, OrderResolutionAuditTest.class, "entry-" + index, "test-path", buyOrder);
            }

            OrderResolutionAudit.recordFlip(PROFILE, OrderResolutionAuditTest.class, "flipped-order", "flip-path", buyOrder, sellOrder);

            List<OrderResolutionAudit.Entry> recent = OrderResolutionAudit.recent();
            assertEquals(20, recent.size());
            assertEquals("flipped-order", recent.getFirst().summary());
            assertSame(sellOrder, recent.getFirst().secondaryOrder());
            assertEquals("entry-24", recent.get(1).summary());
            assertEquals("entry-6", recent.getLast().summary());

            String body = audit.plainBody();
            assertTrue(body.contains("flipped-order"));
            assertTrue(body.contains("path: flip-path"));
            assertTrue(body.contains("newSell:"));
        }
    }
}
