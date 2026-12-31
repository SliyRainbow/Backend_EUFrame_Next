package com.eypasoft.euframe.commerce.payment.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;

/** Spring Data repository for {@link PaymentGroupOrderEntity}. */
interface PaymentGroupOrderRepository
        extends JpaRepository<PaymentGroupOrderEntity, PaymentGroupOrderEntity.Key> {

    List<PaymentGroupOrderEntity> findByIdGroupIdOrderByIdOrderIdAsc(Long groupId);

    List<PaymentGroupOrderEntity> findByIdGroupIdInOrderByIdGroupIdAscIdOrderIdAsc(Collection<Long> groupIds);

    @Modifying
    @Query(value = """
            INSERT INTO commerce.payment_group_order (group_id, order_id, share_amount)
            SELECT :groupId, u.order_id, u.share_amount
            FROM UNNEST(
                CAST(:orderIds AS bigint[]),
                CAST(:shareAmounts AS numeric[])
            ) AS u(order_id, share_amount)
            """, nativeQuery = true)
    int insertBatch(@Param("groupId") Long groupId,
                    @Param("orderIds") Long[] orderIds,
                    @Param("shareAmounts") BigDecimal[] shareAmounts);
}
