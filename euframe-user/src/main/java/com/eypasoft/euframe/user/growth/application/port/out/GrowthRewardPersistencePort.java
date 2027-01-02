package com.eypasoft.euframe.user.growth.application.port.out;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/** Immutable reward facts retain the business key required for idempotency; experience logs support bounded retention. */
public interface GrowthRewardPersistencePort {
    Optional<Reward> find(Long userId, String businessKey);
    long completedTaskCount(Long userId, String taskCode, Instant since);
    Map<String, Long> taskCompletions(Long userId, Instant since);
    Map<String, TaskCompletionSummary> taskCompletionSummaries(Long userId, Collection<String> taskCodes, Instant startOfToday);
    void record(Reward reward);
    void appendExperience(ExperienceChange change);
    PageResult<ExperienceLog> experienceLogs(Long userId, Instant since, PageWindow page);
    int deleteExperienceBefore(Instant cutoff, int limit);

    record TaskCompletionSummary(long todayDone, long totalDone) { }
    record Reward(Long userId, String businessType, String businessKey, String taskCode,
                  long experienceAmount, long pointsAmount, Long operatorUserId, String description) { }
    record ExperienceChange(Long userId, String taskCode, long amount, long experienceAfter,
                            String businessType, String businessKey, Long operatorUserId, String description) { }
    record ExperienceLog(String description, long amount, Instant createdAt) { }
}
