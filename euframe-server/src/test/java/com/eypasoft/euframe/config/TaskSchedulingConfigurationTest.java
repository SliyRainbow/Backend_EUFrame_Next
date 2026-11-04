package com.eypasoft.euframe.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import com.eypasoft.euframe.message.realtime.RealtimeOutboxDispatcher;
import com.eypasoft.euframe.message.realtime.RealtimeOutboxSchedulingConfiguration;

class TaskSchedulingConfigurationTest {
    @Test
    void blockedOutboxDoesNotOccupyMaintenanceOrBrokerScheduler() {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var dispatcher = mock(RealtimeOutboxDispatcher.class);
        doAnswer(call -> {
            entered.countDown();
            release.await(5, TimeUnit.SECONDS);
            return null;
        }).when(dispatcher).dispatch();
        new ApplicationContextRunner()
                .withUserConfiguration(TaskSchedulingConfiguration.class, RealtimeOutboxSchedulingConfiguration.class, BrokerScheduler.class)
                .withBean(RealtimeOutboxDispatcher.class, () -> dispatcher)
                .withPropertyValues("spring.task.scheduling.pool.size=4",
                        "spring.task.scheduling.thread-name-prefix=euframe-maintenance-",
                        "app.messaging.outbox.initial-delay-ms=0")
                .run(context -> {
                    try {
                        assertThat(context).hasNotFailed();
                        assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
                        var maintenance = context.getBean("taskScheduler", ThreadPoolTaskScheduler.class);
                        var outbox = context.getBean("realtimeOutboxScheduler", ThreadPoolTaskScheduler.class);
                        assertThat(maintenance.getScheduledThreadPoolExecutor().getCorePoolSize()).isEqualTo(4);
                        assertThat(maintenance).isNotSameAs(outbox);
                        var done = new CountDownLatch(1);
                        maintenance.execute(done::countDown);
                        assertThat(done.await(2, TimeUnit.SECONDS)).isTrue();
                        var probe = context.getBean(MaintenanceProbe.class);
                        assertThat(probe.ran.await(2, TimeUnit.SECONDS)).isTrue();
                        assertThat(probe.thread).startsWith("euframe-maintenance-");
                    } finally { release.countDown(); }
                });
    }
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    static class BrokerScheduler {
        @Bean ThreadPoolTaskScheduler messageBrokerTaskScheduler() { return new ThreadPoolTaskScheduler(); }
        @Bean MaintenanceProbe probe() { return new MaintenanceProbe(); }
    }

    static class MaintenanceProbe {
        final CountDownLatch ran = new CountDownLatch(1);
        volatile String thread;
        @Scheduled(fixedDelay = 100)
        public void tick() {
            thread = Thread.currentThread().getName();
            ran.countDown();
        }
    }
}
