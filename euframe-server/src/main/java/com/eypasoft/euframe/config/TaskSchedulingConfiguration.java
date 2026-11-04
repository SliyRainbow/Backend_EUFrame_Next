package com.eypasoft.euframe.config;

import org.springframework.boot.autoconfigure.task.TaskSchedulingProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** WebSocket also declares a scheduler, causing Boot auto-configuration to back off. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TaskSchedulingProperties.class)
public class TaskSchedulingConfiguration {
    @Bean
    public ThreadPoolTaskScheduler mediaUploadScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(2);
        scheduler.setThreadNamePrefix("media-upload-work-");
        scheduler.setWaitForTasksToCompleteOnShutdown(false);
        return scheduler;
    }
    @Bean
    public ThreadPoolTaskScheduler taskScheduler(TaskSchedulingProperties properties) {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(properties.getPool().getSize());
        scheduler.setThreadNamePrefix(properties.getThreadNamePrefix());
        scheduler.setRemoveOnCancelPolicy(true);
        scheduler.setWaitForTasksToCompleteOnShutdown(properties.getShutdown().isAwaitTermination());
        if (properties.getShutdown().getAwaitTerminationPeriod() != null) {
            scheduler.setAwaitTerminationMillis(properties.getShutdown().getAwaitTerminationPeriod().toMillis());
        }
        return scheduler;
    }
}
