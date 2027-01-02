package com.eypasoft.euframe.user.growth.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface RewardFactRepository extends JpaRepository<RewardFact, Long> {
    long countByUserIdAndTaskCodeAndCreatedAtAfter(Long userId, String taskCode, Instant time);
    Optional<RewardFact> findByUserIdAndBusinessKey(Long userId, String businessKey);

    /**
     * 统计页的批量完成度：一条语句按 taskCode 分组返回窗口内完成数，
     * 替代逐任务 COUNT 的 N 次往返。日任务窗口 = 当天零点，一次性任务窗口 = 极早时间。
     */
    @Query("select f.taskCode as taskCode, count(f) as done from RewardFact f"
            + " where f.userId = :userId and f.createdAt >= :since"
            + " group by f.taskCode")
    List<TaskCompletion> countByTaskSince(@Param("userId") Long userId, @Param("since") Instant since);

    /**
     * 统计页的单次条件聚合查询：仅扫描激活的 taskCodes，同时返回累计完成数和今日完成数，
     * 避免对全量历史（含 task_code IS NULL 签到记录）做两次全扫。
     */
    @Query("select f.taskCode as taskCode,"
            + " count(f) as totalDone,"
            + " sum(case when f.createdAt >= :startOfToday then 1L else 0L end) as todayDone"
            + " from RewardFact f"
            + " where f.userId = :userId and f.taskCode in :taskCodes"
            + " group by f.taskCode")
    List<TaskCompletionSummary> summarizeByTask(
            @Param("userId") Long userId,
            @Param("taskCodes") Collection<String> taskCodes,
            @Param("startOfToday") Instant startOfToday);

    /** 分组投影：taskCode → 窗口内完成次数。 */
    interface TaskCompletion {
        String getTaskCode();
        long getDone();
    }

    /** 分组投影：taskCode → 累计完成次数与今日完成次数。 */
    interface TaskCompletionSummary {
        String getTaskCode();
        long getTotalDone();
        long getTodayDone();
    }
}
