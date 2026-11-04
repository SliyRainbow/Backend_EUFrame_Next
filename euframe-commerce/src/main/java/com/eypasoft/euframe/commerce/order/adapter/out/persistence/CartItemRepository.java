package com.eypasoft.euframe.commerce.order.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

/** Spring Data 仓储。只被同包的适配器调用。 */
interface CartItemRepository extends JpaRepository<CartItemEntity, Long> {

    List<CartItemEntity> findByUserIdOrderByIdAsc(Long userId);

    Optional<CartItemEntity> findByUserIdAndSkuId(Long userId, Long skuId);

    /** 结算成功后清掉已下单的条目。限 userId：条目归属必须连同 id 一起成立。 */
    @Modifying
    @Query("DELETE FROM CartItemEntity i WHERE i.userId = :userId AND i.id IN :itemIds")
    int deleteByUserIdAndIdIn(@Param("userId") Long userId, @Param("itemIds") List<Long> itemIds);
}
