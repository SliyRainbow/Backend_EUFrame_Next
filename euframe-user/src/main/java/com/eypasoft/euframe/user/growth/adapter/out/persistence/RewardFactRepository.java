package com.eypasoft.euframe.user.growth.adapter.out.persistence;

import com.eypasoft.euframe.user.growth.adapter.out.persistence.RewardFact;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;

public interface RewardFactRepository extends JpaRepository<RewardFact, Long> {
    long countByUserIdAndTaskCodeAndCreatedAtAfter(Long userId, String taskCode, Instant time);
    boolean existsByUserIdAndBusinessKey(Long userId, String businessKey);
}
