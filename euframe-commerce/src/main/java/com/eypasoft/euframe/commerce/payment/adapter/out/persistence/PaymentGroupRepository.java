package com.eypasoft.euframe.commerce.payment.adapter.out.persistence;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Spring Data repository for {@link PaymentGroupEntity}. */
interface PaymentGroupRepository extends JpaRepository<PaymentGroupEntity, Long> {

    Optional<PaymentGroupEntity> findByOutTradeNo(String outTradeNo);

    @Query("""
            SELECT g
            FROM PaymentGroupEntity g
            WHERE g.status IN :statuses
              AND EXISTS (
                  SELECT 1 FROM PaymentGroupOrderEntity o
                  WHERE o.id.groupId = g.id AND o.id.orderId = :orderId
              )
            ORDER BY g.id DESC
            """)
    List<PaymentGroupEntity> findByOrderIdAndStatusInOrderByIdDesc(@Param("orderId") Long orderId,
                                                                   @Param("statuses") Collection<String> statuses,
                                                                   Limit limit);
}
