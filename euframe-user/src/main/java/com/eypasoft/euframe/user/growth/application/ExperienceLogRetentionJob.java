package com.eypasoft.euframe.user.growth.application;

import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import com.eypasoft.euframe.user.growth.application.port.out.GrowthRewardPersistencePort;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * 每日定时清理超过保留期（默认 30 天）的经验变动流水。
 *
 * <p>用户的等级与总经验保存在 {@code growth.user_growth_account}，任务完成与幂等事实保存在
 * {@code growth.reward_fact}；清理 {@code growth.experience_entry} 仅回收过期的展示流水。</p>
 */
@Slf4j
@Component
public class ExperienceLogRetentionJob {

    static final int PURGE_BATCH_SIZE = 500;
    private static final int MAX_BATCHES_PER_RUN = 20;

    private final GrowthRewardPersistencePort rewards;
    private final BusinessTimeProvider time;
    private final ScheduledTaskRunner taskLock;
    private final Duration retention;

    public ExperienceLogRetentionJob(
            GrowthRewardPersistencePort rewards,
            BusinessTimeProvider time,
            ScheduledTaskRunner taskLock,
            @Value("${app.growth.experience-log-retention-days:30}") int retentionDays
    ) {
        if (retentionDays < 1) {
            throw new IllegalArgumentException("app.growth.experience-log-retention-days 必须为正数");
        }
        this.rewards = rewards;
        this.time = time;
        this.taskLock = taskLock;
        this.retention = Duration.ofDays(retentionDays);
    }

    @Scheduled(cron = "${app.growth.experience-log-retention-cron:0 40 4 * * *}")
    public void purgeExpired() {
        taskLock.tryRun("growth:experience-log-retention", Duration.ofMinutes(15), this::purgeBatches);
    }

    private void purgeBatches() {
        Instant cutoff = time.now().minus(retention);
        int totalRemoved = 0;
        for (int batch = 0; batch < MAX_BATCHES_PER_RUN; batch++) {
            int removed = rewards.deleteExperienceBefore(cutoff, PURGE_BATCH_SIZE);
            totalRemoved += removed;
            if (removed < PURGE_BATCH_SIZE) {
                break;
            }
        }
        if (totalRemoved > 0) {
            log.info("Cleaned {} expired experience entries older than {}", totalRemoved, cutoff);
        }
    }
}
