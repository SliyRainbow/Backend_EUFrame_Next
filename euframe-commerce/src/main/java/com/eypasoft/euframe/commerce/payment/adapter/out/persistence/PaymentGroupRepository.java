package com.eypasoft.euframe.commerce.payment.adapter.out.persistence;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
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

    @Query("""
            SELECT g
            FROM PaymentGroupEntity g
            WHERE g.status IN :statuses
              AND EXISTS (
                  SELECT 1 FROM PaymentGroupOrderEntity o
                  WHERE o.id.groupId = g.id AND o.id.orderId IN :orderIds
              )
            ORDER BY g.id DESC
            """)
    List<PaymentGroupEntity> findByOrderIdInAndStatusInOrderByIdDesc(@Param("orderIds") Collection<Long> orderIds,
                                                                     @Param("statuses") Collection<String> statuses);

    @Modifying
    @Query("""
            UPDATE PaymentGroupEntity g
            SET g.status = :cancelledStatus, g.cancelledAt = :cancelledAt, g.version = g.version + 1
            WHERE g.status = :openStatus
              AND EXISTS (
                  SELECT 1 FROM PaymentGroupOrderEntity o
                  WHERE o.id.groupId = g.id AND o.id.orderId IN :orderIds
              )
            """)
    int cancelOpenByOrderIds(@Param("orderIds") Collection<Long> orderIds,
                             @Param("openStatus") String openStatus,
                             @Param("cancelledStatus") String cancelledStatus,
                             @Param("cancelledAt") Instant cancelledAt);

    @Modifying
    @Query("""
            UPDATE PaymentGroupEntity g
            SET g.status = :cancelledStatus, g.cancelledAt = :cancelledAt, g.version = g.version + 1
            WHERE g.status = :openStatus
              AND g.id <> :excludeGroupId
              AND EXISTS (
                  SELECT 1 FROM PaymentGroupOrderEntity o
                  WHERE o.id.groupId = g.id AND o.id.orderId IN :orderIds
              )
            """)
    int cancelOpenByOrderIdsExcluding(@Param("orderIds") Collection<Long> orderIds,
                                      @Param("excludeGroupId") Long excludeGroupId,
                                      @Param("openStatus") String openStatus,
                                      @Param("cancelledStatus") String cancelledStatus,
                                      @Param("cancelledAt") Instant cancelledAt);

    @Modifying
    @Query("""
            UPDATE PaymentGroupEntity g
            SET g.status = :cancelledStatus, g.cancelledAt = :cancelledAt, g.version = g.version + 1
            WHERE g.id IN :groupIds AND g.status = :openStatus
            """)
    int cancelByIds(@Param("groupIds") Collection<Long> groupIds,
                    @Param("openStatus") String openStatus,
                    @Param("cancelledStatus") String cancelledStatus,
                    @Param("cancelledAt") Instant cancelledAt);
}
