package com.eypasoft.euframe.commerce.merchant.adapter.out.persistence;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/**
 * Spring Data 仓储。只被同包的适配器调用，Spring Data 类型不会越过适配器边界。
 */
interface MerchantApplicationRepository extends JpaRepository<MerchantApplicationEntity, Long> {

    boolean existsByApplicantUserIdAndStatus(Long applicantUserId, String status);

    Optional<MerchantApplicationEntity> findFirstByApplicantUserIdOrderByIdDesc(Long applicantUserId);

    /** 审核队列按提交顺序处理；排序键与 idx_merchant_application_queue 对齐，避免额外排序。 */
    Page<MerchantApplicationEntity> findByStatusOrderByCreatedAtAscIdAsc(String status, Pageable pageable);

    /** 走 idx_merchant_application_queue 索引计数。 */
    long countByStatus(String status);
}
