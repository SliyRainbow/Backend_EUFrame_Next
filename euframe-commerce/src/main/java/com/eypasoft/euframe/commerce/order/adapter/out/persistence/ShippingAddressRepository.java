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
     * 清掉这个人除 {@code keepId} 外的默认标记。
     *
     * <p>一条 UPDATE 而不是读出来逐条改：并发下的读-改-写会互相覆盖，
     * 地址多的账号也不该为了换默认把整本地址簿载进内存。</p>
     *
     * <p>必须先清旧的、再写新的：{@code uk_shipping_address_default} 是部分唯一索引，
     * 反过来做会在写入新默认的那一刻就撞上它。</p>
     *
     * <p>{@code flushAutomatically} 保证批量 UPDATE 之前的待写入先落库（否则
     * Hibernate 可能把 INSERT 排到 UPDATE 之后，正好踩上面那颗雷）；
     * {@code clearAutomatically} 让本事务后续的读不会拿到绕过一级缓存的陈旧标记。</p>
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("update ShippingAddressEntity a set a.defaultAddress = false, a.updatedAt = CURRENT_TIMESTAMP "
            + "where a.userId = :userId and a.id <> :keepId and a.defaultAddress = true")
    int clearDefaultExcept(@Param("userId") Long userId, @Param("keepId") Long keepId);
}
