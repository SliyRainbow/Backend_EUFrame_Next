package com.eypasoft.euframe.user.repository;

import com.eypasoft.euframe.user.entity.UserTransaction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface UserTransactionRepository extends JpaRepository<UserTransaction, Long> {

    /**
     * 查询某用户的特定类型流水（如余额或积分），按时间倒序排列
     * @param userId 用户ID
     * @param type 类型 (BALANCE / POINTS)
     * @return 流水列表
     */
    List<UserTransaction> findByUserIdAndTypeOrderByCreateTimeDesc(Long userId, String type);
}