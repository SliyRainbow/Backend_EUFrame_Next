package com.eypasoft.euframe.user.growth.adapter.out.persistence;

import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserSignInRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;

/**
 * 签到流水仓储。
 *
 * 仅暴露日历视图必需的读写方法：
 * - existsByUserIdAndSignInDate：幂等判定，避免一日多签
 * - findByUserIdAndSignInDateBetween：日历区间查询
 */
@Repository
public interface UserSignInRecordRepository extends JpaRepository<UserSignInRecord, Long> {

    boolean existsByUserIdAndSignInDate(Long userId, LocalDate signInDate);

    List<UserSignInRecord> findByUserIdAndSignInDateBetween(Long userId, LocalDate from, LocalDate to);
}
