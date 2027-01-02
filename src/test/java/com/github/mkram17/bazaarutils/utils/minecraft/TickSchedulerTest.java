package com.github.mkram17.bazaarutils.utils.minecraft;

import net.minecraft.client.Minecraft;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(MockitoExtension.class)
@Tag("unit")
@DisplayName("TickScheduler")
class TickSchedulerTest {
    @Mock
    private Minecraft client;

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Scheduling and ordering")
    class SchedulingAndOrdering {
        @Test
        @DisplayName("executes tasks in tick order and preserves FIFO order for same-tick ties")
        void executesInTickOrderWithFifoTieBreaking() {
            List<String> order = new ArrayList<>();

            TickScheduler.schedule(3, () -> order.add("t3"));
            TickScheduler.schedule(1, () -> order.add("t1-first"));
            TickScheduler.schedule(2, () -> order.add("t2-first"));
            TickScheduler.schedule(1, () -> order.add("t1-second"));
            TickScheduler.schedule(2, () -> order.add("t2-second"));

            TickScheduler.onClientTick(client);
            assertEquals(List.of("t1-first", "t1-second"), order);

            TickScheduler.onClientTick(client);
            assertEquals(List.of("t1-first", "t1-second", "t2-first", "t2-second"), order);

            TickScheduler.onClientTick(client);
            assertEquals(List.of("t1-first", "t1-second", "t2-first", "t2-second", "t3"), order);
        }

        @Test
        @DisplayName("clamps non-positive delays to execute on the next client tick")
        void clampsNonPositiveDelaysToNextTick() {
            List<String> order = new ArrayList<>();

            TickScheduler.schedule(0, () -> order.add("zero"));
            TickScheduler.schedule(-5, () -> order.add("negative"));

            assertTrue(order.isEmpty());

            TickScheduler.onClientTick(client);
            assertEquals(List.of("zero", "negative"), order);
        }

        @Test
        @DisplayName("allows tasks to re-entrantly schedule follow-up work for subsequent ticks")
        void supportsReentrantSchedulingFromRunningTask() {
            List<String> order = new ArrayList<>();

            TickScheduler.schedule(1, () -> {
                order.add("first");
                TickScheduler.schedule(2, () -> order.add("follow-up"));
            });

            TickScheduler.onClientTick(client);
            assertEquals(List.of("first"), order);

            TickScheduler.onClientTick(client);
            assertEquals(List.of("first"), order);

            TickScheduler.onClientTick(client);
            assertEquals(List.of("first", "follow-up"), order);
        }
    }
}
