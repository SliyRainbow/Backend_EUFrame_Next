package com.eypasoft.euframe.commerce.order.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/** Spring Data 仓储。只被同包的适配器调用。 */
interface ShippingAddressRepository extends JpaRepository<ShippingAddressEntity, Long> {

    /** 默认地址在前，其余新的在前——结算页选地址时最常用的两条正好排在最上面。 */
    List<ShippingAddressEntity> findByUserIdOrderByDefaultAddressDescIdDesc(Long userId);

    Optional<ShippingAddressEntity> findByUserIdAndDefaultAddressIsTrue(Long userId);

    /**
     * 删除自己的地址。带 userId 条件而不是先查后删：少一次往返，
     * 也让「删别人的地址」在 SQL 这一层就不可能成立。
     *
     * <p>派生删除查询必须自带 {@code @Modifying + @Transactional}，否则 Spring Data
     * 会退化成「先查出实体再逐条 remove」，且要求调用处已有事务。</p>
     */
    @Modifying
    @Transactional
    int deleteByIdAndUserId(Long id, Long userId);

    /**
     * 批量清除指定地址以外的默认标记。
     *
     * <p>须在设置新默认地址之前执行，以满足部分唯一索引。
     * 自动刷新后清除持久化上下文，避免批量更新与实体缓存中的默认标记不一致。</p>
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("update ShippingAddressEntity a set a.defaultAddress = false, a.version = a.version + 1, "
            + "a.updatedAt = CURRENT_TIMESTAMP "
            + "where a.userId = :userId and a.id <> :keepId and a.defaultAddress = true")
    int clearDefaultExcept(@Param("userId") Long userId, @Param("keepId") Long keepId);
}
