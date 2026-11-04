package com.eypasoft.euframe.commerce.merchant.adapter.out.persistence;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

/** Spring Data 仓储。仅供同包适配器使用。 */
interface MerchantRepository extends JpaRepository<MerchantEntity, Long> {

    boolean existsByOwnerUserId(Long ownerUserId);

    /** 至多一行：uk_merchant_owner 保证一个用户只拥有一个商户，也正好是这条查询走的索引。 */
    Optional<MerchantEntity> findByOwnerUserId(Long ownerUserId);

    /** 平台处置先锁店铺行：并发的两次处置排队，后到的读到的是先到的结果。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from MerchantEntity m where m.id = :id")
    Optional<MerchantEntity> findByIdForUpdate(@Param("id") Long id);

    Page<MerchantEntity> findAllByOrderByIdDesc(Pageable pageable);

    /** 走 {@code idx_merchant_status (status, id)}。 */
    Page<MerchantEntity> findByStatusOrderByIdDesc(String status, Pageable pageable);
}
