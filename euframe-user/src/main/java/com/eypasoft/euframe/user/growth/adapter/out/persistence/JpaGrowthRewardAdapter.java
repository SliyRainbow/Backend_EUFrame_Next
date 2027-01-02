package com.eypasoft.euframe.user.growth.adapter.out.persistence;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.user.growth.application.port.out.GrowthRewardPersistencePort;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

@Repository
public class JpaGrowthRewardAdapter implements GrowthRewardPersistencePort {
    private final RewardFactRepository rewards;
    private final ExperienceEntryRepository entries;

    public JpaGrowthRewardAdapter(RewardFactRepository rewards, ExperienceEntryRepository entries) {
        this.rewards = rewards;
        this.entries = entries;
    }

    @Override
    public Optional<Reward> find(Long userId, String businessKey) {
        return rewards.findByUserIdAndBusinessKey(userId, businessKey).map(fact -> new Reward(fact.getUserId(), fact.getBusinessType(),
                fact.getBusinessKey(), fact.getTaskCode(), fact.getExperienceAmount(), fact.getPointsAmount(),
                fact.getOperatorUserId(), fact.getDescription()));
    }
    @Override
    public long completedTaskCount(Long userId, String taskCode, Instant since) {
        return rewards.countByUserIdAndTaskCodeAndCreatedAtAfter(userId, taskCode, since);
    }

    @Override
    public Map<String, Long> taskCompletions(Long userId, Instant since) {
        Map<String, Long> counts = new HashMap<>();
        for (var row : rewards.countByTaskSince(userId, since)) {
            if (row.getTaskCode() != null) counts.merge(row.getTaskCode(), row.getDone(), Math::max);
        }
        return Map.copyOf(counts);
    }

    @Override
    public Map<String, TaskCompletionSummary> taskCompletionSummaries(
            Long userId, Collection<String> taskCodes, Instant startOfToday) {
        if (taskCodes == null || taskCodes.isEmpty()) return Map.of();
        List<String> validCodes = taskCodes.stream()
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (validCodes.isEmpty()) return Map.of();
        Map<String, TaskCompletionSummary> summaries = new HashMap<>();
        for (var row : rewards.summarizeByTask(userId, validCodes, startOfToday)) {
            if (row.getTaskCode() != null) {
                summaries.put(row.getTaskCode(), new TaskCompletionSummary(row.getTodayDone(), row.getTotalDone()));
            }
        }
        return Map.copyOf(summaries);
    }

    @Override
    public void record(Reward reward) {
        rewards.saveAndFlush(RewardFact.create(reward.userId(), reward.businessType(), reward.businessKey(), reward.taskCode(),
                reward.experienceAmount(), reward.pointsAmount(), reward.operatorUserId(), reward.description()));
    }

    @Override
    public void appendExperience(ExperienceChange change) {
        entries.save(ExperienceEntry.create(change.userId(), change.taskCode(), change.amount(), change.experienceAfter(),
                change.businessType(), change.businessKey(), change.operatorUserId(), change.description()));
    }

    @Override
    public PageResult<ExperienceLog> experienceLogs(Long userId, Instant since, PageWindow page) {
        page.offset();
        Page<ExperienceEntry> result = entries.findByUserIdAndCreatedAtGreaterThanEqualOrderByCreatedAtDescIdDesc(
                userId, since, PageRequest.of(page.number(), page.size()));
        List<ExperienceLog> content = result.getContent().stream()
                .map(entry -> new ExperienceLog(entry.getDescription(), entry.getAmount(), entry.getCreatedAt()))
                .toList();
        return PageResult.of(content, page, result.getTotalElements());
    }

    @Override
    public int deleteExperienceBefore(Instant cutoff, int limit) {
        return entries.deleteCreatedBeforeBatch(cutoff, Math.clamp(limit, 1, 1000));
    }
}
