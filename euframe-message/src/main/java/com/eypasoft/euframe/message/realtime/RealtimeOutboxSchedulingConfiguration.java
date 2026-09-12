package com.eypasoft.euframe.message.realtime;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.time.Duration;

@Configuration(proxyBeanMethods = false)
public class RealtimeOutboxSchedulingConfiguration {
    @Bean
    ThreadPoolTaskScheduler realtimeOutboxScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("euframe-outbox-");
        scheduler.setRemoveOnCancelPolicy(true);
        scheduler.setAwaitTerminationSeconds(10);
        return scheduler;
    }

    @Bean(initMethod = "start", destroyMethod = "close")
    RealtimeOutboxSchedule realtimeOutboxSchedule(RealtimeOutboxDispatcher dispatcher,
            @Qualifier("realtimeOutboxScheduler") ThreadPoolTaskScheduler scheduler,
            @Value("${app.messaging.outbox.busy-delay-ms:100}") long busyDelayMs,
            @Value("${app.messaging.outbox.idle-delay-ms:1500}") long idleDelayMs,
            @Value("${app.messaging.outbox.initial-delay-ms:3000}") long initialDelayMs) {
        return new RealtimeOutboxSchedule(scheduler, dispatcher,
                Duration.ofMillis(busyDelayMs), Duration.ofMillis(idleDelayMs), Duration.ofMillis(initialDelayMs));
    }
}
