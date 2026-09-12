package com.eypasoft.euframe.common.service;

import java.time.Duration;

/** Cross-instance lease boundary for idempotent maintenance jobs; not an exactly-once execution guarantee. */
public interface ScheduledTaskRunner {
    boolean tryRun(String taskName, Duration lease, Runnable task);
}
