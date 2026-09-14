package com.eypasoft.euframe.user.growth.adapter.out.persistence;

import com.eypasoft.euframe.user.growth.adapter.out.persistence.RewardFact;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface RewardFactRepository extends JpaRepository<RewardFact, Long> {
    long countByUserIdAndTaskCodeAndCreatedAtAfter(Long userId, String taskCode, Instant time);
    boolean existsByUserIdAndBusinessKey(Long userId, String businessKey);

    /**
     * 统计页的批量完成度（B15）：一条语句按 taskCode 分组返回窗口内完成数，
     * 替代逐任务 COUNT 的 N 次往返。日任务窗口 = 当天零点，一次性任务窗口 = 极早时间。
     */
    @Query("select f.taskCode as taskCode, count(f) as done from RewardFact f"
            + " where f.userId = :userId and f.createdAt >= :since"
            + " group by f.taskCode")
    List<TaskCompletion> countByTaskSince(@Param("userId") Long userId, @Param("since") Instant since);

    /** 分组投影：taskCode → 窗口内完成次数。 */
    interface TaskCompletion {
        String getTaskCode();
        long getDone();
    }
}
