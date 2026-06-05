package com.eypasoft.euframe.user.repository;

import com.eypasoft.euframe.user.entity.UserExpLog;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface UserExpLogRepository extends JpaRepository<UserExpLog, Long> {

    // 统计某用户在某时间之后的任务次数 (用于每日限制)
    long countByUserIdAndTaskCodeAndCreatedAtAfter(Long userId, String taskCode, LocalDateTime time);

    // 查询用户的经验日志，按时间倒序 (支持分页)
    List<UserExpLog> findByUserIdOrderByCreatedAtDesc(Long userId, Pageable pageable);
}