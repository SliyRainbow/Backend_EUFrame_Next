package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.out.MediaUploadWorkPort;
import org.springframework.stereotype.Component;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** Dedicated renewal scheduler: remote I/O must not hold a database transaction. */
@Component
public class MediaUploadLeaseGuard implements AutoCloseable {
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2, task -> {
        var thread = new Thread(task, "media-upload-lease");
        thread.setDaemon(true);
        return thread;
    });
    private final MediaUploadWorkPort work;
    public MediaUploadLeaseGuard(MediaUploadWorkPort work) { this.work = work; }

    public Lease watch(MediaUploadWorkPort.Work claim) { return watch(() -> work.renewWork(claim, Duration.ofSeconds(90))); }
    public Lease watch(MediaUploadWorkPort.PartLease claim) { return watch(() -> work.renewPart(claim, Duration.ofSeconds(90))); }
    private Lease watch(BooleanSupplier renew) {
        Lease lease = new Lease(renew, Thread.currentThread());
        lease.task = scheduler.scheduleWithFixedDelay(lease::renewInBackground, 20, 20, TimeUnit.SECONDS);
        return lease;
    }
    @Override public void close() { scheduler.shutdownNow(); }

    public static final class Lease implements AutoCloseable {
        private final BooleanSupplier renew;
        private final Thread owner;
        private ScheduledFuture<?> task;
        private boolean lost;
        private boolean closed;

        private Lease(BooleanSupplier renew, Thread owner) {
            this.renew = renew;
            this.owner = owner;
        }

        private synchronized void renewInBackground() {
            if (closed || lost) return;
            try { lost = !renew.getAsBoolean(); }
            catch (RuntimeException unavailable) { lost = true; }
            if (lost) owner.interrupt();
        }

        public synchronized void check() {
            if (closed || lost || !renew.getAsBoolean()) {
                throw new BusinessException(409, "上传执行权已失效，请查询最新会话状态");
            }
        }

        @Override public synchronized void close() {
            closed = true;
            task.cancel(false);
            // Prevent a late renewal from interrupting a reused request thread.
            if (lost) Thread.interrupted();
        }
    }
}
