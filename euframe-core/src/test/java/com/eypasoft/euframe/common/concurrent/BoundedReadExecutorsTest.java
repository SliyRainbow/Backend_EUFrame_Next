package com.eypasoft.euframe.common.concurrent;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BoundedReadExecutorsTest {

    @Test
    void createClampsBoundsAndSelectsQueueImplementation() {
        try (var zeroQueue = BoundedReadExecutors.create("clamped-read-", 0, -5);
             var boundedQueue = BoundedReadExecutors.create("bounded-read-", 4, 12)) {
            assertThat(zeroQueue.getCorePoolSize()).isEqualTo(1);
            assertThat(zeroQueue.getMaximumPoolSize()).isEqualTo(1);
            assertThat(zeroQueue.getQueueCapacity()).isZero();
            assertThat(zeroQueue.getQueue()).isInstanceOf(SynchronousQueue.class);
            assertThat(zeroQueue.getThreadNamePrefix()).isEqualTo("clamped-read-");
            assertThat(zeroQueue.getRejectedExecutionHandler()).isInstanceOf(ThreadPoolExecutor.CallerRunsPolicy.class);

            assertThat(boundedQueue.getCorePoolSize()).isEqualTo(4);
            assertThat(boundedQueue.getMaximumPoolSize()).isEqualTo(4);
            assertThat(boundedQueue.getQueueCapacity()).isEqualTo(12);
            assertThat(boundedQueue.getQueue()).isInstanceOf(LinkedBlockingQueue.class);
            assertThat(boundedQueue.getQueue().remainingCapacity()).isEqualTo(12);
            assertThat(boundedQueue.getThreadNamePrefix()).isEqualTo("bounded-read-");
            assertThat(boundedQueue.getRejectedExecutionHandler()).isInstanceOf(ThreadPoolExecutor.CallerRunsPolicy.class);
        }
    }

    @Test
    void createRejectsNullOrBlankPrefix() {
        assertThatThrownBy(() -> BoundedReadExecutors.create(null, 2, 4))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> BoundedReadExecutors.create("   ", 2, 4))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void createAppliesPrefixAndCallerRunsSaturationFallback() throws Exception {
        try (var pool = BoundedReadExecutors.create("custom-read-", 1, 0)) {
            CountDownLatch workerStarted = new CountDownLatch(1);
            CountDownLatch releaseWorker = new CountDownLatch(1);
            Set<String> threads = ConcurrentHashMap.newKeySet();
            String callerThread = Thread.currentThread().getName();

            var first = pool.submit(() -> {
                threads.add(Thread.currentThread().getName());
                workerStarted.countDown();
                try {
                    releaseWorker.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            });

            assertThat(workerStarted.await(5, TimeUnit.SECONDS)).isTrue();
            pool.execute(() -> {
                threads.add(Thread.currentThread().getName());
                releaseWorker.countDown();
            });
            first.get(5, TimeUnit.SECONDS);

            assertThat(threads).contains(callerThread);
            assertThat(threads).anyMatch(name -> name.startsWith("custom-read-"));
        }
    }

    @Test
    void shutdownGracefullyDrainsInFlightTasks() throws Exception {
        var pool = BoundedReadExecutors.create("drain-read-", 1, 2);
        CountDownLatch started = new CountDownLatch(1);
        AtomicBoolean completed = new AtomicBoolean(false);

        pool.execute(() -> {
            started.countDown();
            try {
                Thread.sleep(60L);
                completed.set(true);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });

        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        boolean terminated = pool.shutdownGracefully(2, TimeUnit.SECONDS);

        assertThat(terminated).isTrue();
        assertThat(completed).isTrue();
        assertThat(pool.isTerminated()).isTrue();
    }

    @Test
    void shutdownGracefullyForcesShutdownNowOnTimeout() throws Exception {
        var pool = BoundedReadExecutors.create("timeout-read-", 1, 0);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);

        pool.execute(() -> {
            started.countDown();
            try {
                Thread.sleep(10_000L);
            } catch (InterruptedException ex) {
                interrupted.countDown();
                Thread.currentThread().interrupt();
            }
        });

        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        boolean terminated = pool.shutdownGracefully(50, TimeUnit.MILLISECONDS);

        assertThat(terminated).isFalse();
        assertThat(pool.isShutdown()).isTrue();
        assertThat(interrupted.await(5, TimeUnit.SECONDS)).isTrue();
    }
}
