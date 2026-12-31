package com.eypasoft.euframe.common.concurrent;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ParallelReadsTest {

    @Test
    void supplyAndAwaitAllRunsTasksConcurrently() {
        try (var executor = BoundedReadExecutors.create("test-read-", 2, 4)) {
            CountDownLatch barrier = new CountDownLatch(2);
            Set<String> threads = ConcurrentHashMap.newKeySet();

            CompletableFuture<String> first = ParallelReads.supply(() -> {
                awaitBarrier(barrier, threads);
                return "a";
            }, executor);
            CompletableFuture<String> second = ParallelReads.supply(() -> {
                awaitBarrier(barrier, threads);
                return "b";
            }, executor);

            ParallelReads.awaitAll(first, second);

            assertThat(first.join()).isEqualTo("a");
            assertThat(second.join()).isEqualTo("b");
            assertThat(threads).hasSize(2).allSatisfy(name -> assertThat(name).startsWith("test-read-"));
        }
    }

    @Test
    void awaitAllHandlesEmptyAndNullArrays() {
        assertThatCode(ParallelReads::awaitAll).doesNotThrowAnyException();
        assertThatCode(() -> ParallelReads.awaitAll((CompletableFuture<?>[]) null)).doesNotThrowAnyException();
    }

    @Test
    void awaitAllFailsFastCancelsSiblingsAndUnwrapsBusinessException() {
        try (var executor = BoundedReadExecutors.create("test-fail-", 2, 4)) {
            BusinessException expected = new BusinessException(503, "read.unavailable", "上游不可用");
            CompletableFuture<String> failing = ParallelReads.supply(() -> {
                throw expected;
            }, executor);
            CompletableFuture<String> sibling = new CompletableFuture<>();

            long startNanos = System.nanoTime();
            assertThatThrownBy(() -> ParallelReads.awaitAll(failing, sibling))
                    .isSameAs(expected);
            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

            assertThat(elapsedMillis).isLessThan(1000L);
            assertThat(sibling.isCancelled()).isTrue();
        }
    }

    @Test
    void awaitAllUnwrapsNestedCompletionExceptionAndRethrowsError() {
        BusinessException nested = new BusinessException(500, "nested", "嵌套异常");
        CompletableFuture<String> nestedFailed = CompletableFuture.failedFuture(
                new CompletionException(new CompletionException(nested)));
        assertThatThrownBy(() -> ParallelReads.awaitAll(nestedFailed))
                .isSameAs(nested);

        AssertionError expectedError = new AssertionError("fatal");
        CompletableFuture<String> errorFuture = CompletableFuture.failedFuture(expectedError);
        assertThatThrownBy(() -> ParallelReads.awaitAll(errorFuture))
                .isSameAs(expectedError);

        IOException checked = new IOException("io-failure");
        CompletableFuture<String> checkedFuture = CompletableFuture.failedFuture(checked);
        assertThatThrownBy(() -> ParallelReads.awaitAll(checkedFuture))
                .isInstanceOf(CompletionException.class)
                .hasCause(checked);
    }

    @Test
    void cancelAllCancelsPendingFuturesAndIgnoresNullOrCompleted() {
        CompletableFuture<String> pending = new CompletableFuture<>();
        CompletableFuture<String> completed = CompletableFuture.completedFuture("done");

        ParallelReads.cancelAll(pending, null, completed);

        assertThat(pending.isCancelled()).isTrue();
        assertThat(completed.isCancelled()).isFalse();
        assertThatCode(() -> ParallelReads.cancelAll((CompletableFuture<?>[]) null)).doesNotThrowAnyException();
    }

    private static void awaitBarrier(CountDownLatch barrier, Set<String> threads) {
        threads.add(Thread.currentThread().getName());
        barrier.countDown();
        try {
            if (!barrier.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting for barrier");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted while awaiting barrier", ex);
        }
    }
}
