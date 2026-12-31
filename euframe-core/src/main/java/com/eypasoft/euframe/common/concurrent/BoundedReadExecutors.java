package com.eypasoft.euframe.common.concurrent;

import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 纯 JDK 有界只读线程池工厂。
 *
 * <p>统一参数下界钳制（线程池大小至少为 1、队列容量至少为 0）、队列策略（容量为 0 时使用
 * {@link SynchronousQueue}，正数时使用有界 {@link LinkedBlockingQueue}）、{@link ThreadPoolExecutor.CallerRunsPolicy}
 * 调用线程背压以及 10 秒优雅停机逻辑，不依赖 Spring 容器。</p>
 */
public final class BoundedReadExecutors {
    public static final int DEFAULT_AWAIT_TERMINATION_SECONDS = 10;

    private BoundedReadExecutors() {
    }

    public static BoundedReadExecutor create(String threadNamePrefix, int poolSize, int queueCapacity) {
        Objects.requireNonNull(threadNamePrefix, "threadNamePrefix");
        if (threadNamePrefix.isBlank()) {
            throw new IllegalArgumentException("threadNamePrefix must not be blank");
        }
        int boundedPoolSize = Math.max(1, poolSize);
        int boundedQueueCapacity = Math.max(0, queueCapacity);
        BlockingQueue<Runnable> queue = boundedQueueCapacity == 0
                ? new SynchronousQueue<>()
                : new LinkedBlockingQueue<>(boundedQueueCapacity);
        return new BoundedReadExecutor(
                boundedPoolSize,
                boundedQueueCapacity,
                threadNamePrefix,
                queue,
                new NamedThreadFactory(threadNamePrefix)
        );
    }

    /**
     * 带有界队列、调用线程背压与默认 10 秒优雅停机能力的有界线程池。
     */
    public static final class BoundedReadExecutor extends ThreadPoolExecutor {
        private final String threadNamePrefix;
        private final int queueCapacity;

        private BoundedReadExecutor(
                int poolSize,
                int queueCapacity,
                String threadNamePrefix,
                BlockingQueue<Runnable> workQueue,
                ThreadFactory threadFactory
        ) {
            super(poolSize, poolSize, 0L, TimeUnit.MILLISECONDS, workQueue, threadFactory, new CallerRunsPolicy());
            this.threadNamePrefix = threadNamePrefix;
            this.queueCapacity = queueCapacity;
        }

        public String getThreadNamePrefix() {
            return threadNamePrefix;
        }

        public int getQueueCapacity() {
            return queueCapacity;
        }

        public void shutdownGracefully() {
            shutdownGracefully(DEFAULT_AWAIT_TERMINATION_SECONDS, TimeUnit.SECONDS);
        }

        public boolean shutdownGracefully(long timeout, TimeUnit unit) {
            shutdown();
            try {
                if (!awaitTermination(timeout, unit)) {
                    shutdownNow();
                    return false;
                }
                return true;
            } catch (InterruptedException ex) {
                shutdownNow();
                Thread.currentThread().interrupt();
                return false;
            }
        }

        @Override
        public void close() {
            shutdownGracefully();
        }
    }

    private static final class NamedThreadFactory implements ThreadFactory {
        private final String prefix;
        private final AtomicLong sequence = new AtomicLong();

        private NamedThreadFactory(String prefix) {
            this.prefix = prefix;
        }

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, prefix + sequence.incrementAndGet());
            thread.setDaemon(false);
            return thread;
        }
    }
}
