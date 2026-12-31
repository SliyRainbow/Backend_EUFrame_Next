package com.eypasoft.euframe.common.concurrent;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * 在指定有界执行器上并发提交独立只读任务，并在任一必需查询失败时立即取消其余任务、还原原始异常。
 */
public final class ParallelReads {
    private ParallelReads() {
    }

    public static <T> CompletableFuture<T> supply(Supplier<T> supplier, Executor executor) {
        return CompletableFuture.supplyAsync(supplier, executor);
    }

    public static void awaitAll(CompletableFuture<?>... futures) {
        if (futures == null || futures.length == 0) {
            return;
        }
        CompletableFuture<Void> all = CompletableFuture.allOf(futures);
        CompletableFuture<Void> failFast = new CompletableFuture<>();
        for (CompletableFuture<?> future : futures) {
            future.whenComplete((value, error) -> {
                if (error != null && failFast.completeExceptionally(error)) {
                    cancelAll(futures);
                }
            });
        }
        all.whenComplete((ignored, error) -> {
            if (error == null) {
                failFast.complete(null);
            } else if (failFast.completeExceptionally(error)) {
                cancelAll(futures);
            }
        });
        try {
            failFast.join();
        } catch (CompletionException ex) {
            cancelAll(futures);
            throw unwrap(ex);
        } catch (RuntimeException | Error ex) {
            cancelAll(futures);
            throw ex;
        }
    }

    public static void cancelAll(CompletableFuture<?>... futures) {
        if (futures == null) {
            return;
        }
        for (CompletableFuture<?> future : futures) {
            if (future != null && !future.isDone()) {
                future.cancel(true);
            }
        }
    }

    private static RuntimeException unwrap(Throwable ex) {
        Throwable current = ex;
        while (current instanceof CompletionException && current.getCause() != null) {
            current = current.getCause();
        }
        if (current instanceof RuntimeException runtime) {
            return runtime;
        }
        if (current instanceof Error error) {
            throw error;
        }
        return new CompletionException(current);
    }
}
