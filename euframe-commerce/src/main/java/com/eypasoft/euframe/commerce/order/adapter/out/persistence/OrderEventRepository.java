package com.eypasoft.euframe.commerce.order.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

/** Spring Data 仓储。只被同包的适配器调用。 */
interface OrderEventRepository extends JpaRepository<OrderEventEntity, Long> {

    List<OrderEventEntity> findByOrderIdOrderByIdAsc(Long orderId);

    @Modifying
    @Query(value = """
            INSERT INTO commerce.order_event (order_id, from_status, to_status, actor_type, actor_id, note)
            SELECT * FROM UNNEST(
                CAST(:orderIds AS bigint[]),
                CAST(:fromStatuses AS varchar[]),
                CAST(:toStatuses AS varchar[]),
                CAST(:actorTypes AS varchar[]),
                CAST(:actorIds AS bigint[]),
                CAST(:notes AS varchar[])
            )
            """, nativeQuery = true)
    int insertBatch(@Param("orderIds") Long[] orderIds,
                    @Param("fromStatuses") String[] fromStatuses,
                    @Param("toStatuses") String[] toStatuses,
                    @Param("actorTypes") String[] actorTypes,
                    @Param("actorIds") Long[] actorIds,
                    @Param("notes") String[] notes);
}
