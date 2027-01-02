package com.github.mkram17.bazaarutils.core;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("integration")
@DisplayName("BazaarUtilsWorkerExecutor")
class BazaarUtilsWorkerExecutorTest {
    @Test
    void sequentialIoRunsTasksFifoOnVirtualThreads() throws InterruptedException {
        Executor sequential = BazaarUtilsWorkerExecutor.newSequentialIo();
        List<Integer> observedOrder = Collections.synchronizedList(new ArrayList<>());
        List<String> threadNames = Collections.synchronizedList(new ArrayList<>());
        AtomicBoolean allVirtual = new AtomicBoolean(true);
        int taskCount = 16;
        CountDownLatch done = new CountDownLatch(taskCount);

        for (int i = 0; i < taskCount; i++) {
            int index = i;
            sequential.execute(() -> {
                Thread current = Thread.currentThread();
                allVirtual.compareAndSet(true, current.isVirtual());
                threadNames.add(current.getName());
                observedOrder.add(index);
                done.countDown();
            });
        }

        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertEquals(List.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15), observedOrder);
        assertTrue(allVirtual.get());
        assertTrue(threadNames.stream().allMatch(name -> name.startsWith("BazaarUtils-IO-")));
    }

    @Test
    void sharedExecutorRunsOnNamedDaemonPlatformThread() throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<String> threadName = new AtomicReference<>();
        AtomicBoolean daemon = new AtomicBoolean();
        AtomicBoolean virtual = new AtomicBoolean(true);

        BazaarUtilsWorkerExecutor.shared().execute(() -> {
            Thread current = Thread.currentThread();
            threadName.set(current.getName());
            daemon.set(current.isDaemon());
            virtual.set(current.isVirtual());
            done.countDown();
        });

        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertEquals("BazaarUtils-Worker", threadName.get());
        assertTrue(daemon.get());
        assertFalse(virtual.get());
    }

    @Test
    void marketLaneRunsTasksFifoOnVirtualThreadsAndReusesSingleton() throws InterruptedException {
        Executor market = BazaarUtilsWorkerExecutor.market();
        assertTrue(market == BazaarUtilsWorkerExecutor.market());

        List<Integer> observedOrder = Collections.synchronizedList(new ArrayList<>());
        List<String> threadNames = Collections.synchronizedList(new ArrayList<>());
        AtomicBoolean allVirtual = new AtomicBoolean(true);
        int taskCount = 12;
        CountDownLatch done = new CountDownLatch(taskCount);

        for (int i = 0; i < taskCount; i++) {
            int index = i;
            market.execute(() -> {
                Thread current = Thread.currentThread();
                allVirtual.compareAndSet(true, current.isVirtual());
                threadNames.add(current.getName());
                observedOrder.add(index);
                done.countDown();
            });
        }

        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertEquals(List.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11), observedOrder);
        assertTrue(allVirtual.get());
        assertTrue(threadNames.stream().allMatch(name -> name.startsWith("BazaarUtils-IO-")));
    }
}
