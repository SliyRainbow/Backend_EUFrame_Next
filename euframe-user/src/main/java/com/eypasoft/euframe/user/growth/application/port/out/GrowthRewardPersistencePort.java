package com.eypasoft.euframe.user.growth.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Immutable reward and experience facts retain the business key required for idempotency. */
public interface GrowthRewardPersistencePort {
    Optional<Reward> find(Long userId, String businessKey);
    long completedTaskCount(Long userId, String taskCode, Instant since);
    Map<String, Long> taskCompletions(Long userId, Instant since);
    void record(Reward reward);
    void appendExperience(ExperienceChange change);
    List<ExperienceLog> recentExperience(Long userId, int limit);

    record Reward(Long userId, String businessType, String businessKey, String taskCode,
                  long experienceAmount, long pointsAmount, Long operatorUserId, String description) { }
    record ExperienceChange(Long userId, String taskCode, long amount, long experienceAfter,
                            String businessType, String businessKey, Long operatorUserId, String description) { }
    record ExperienceLog(String description, long amount, Instant createdAt) { }
}
