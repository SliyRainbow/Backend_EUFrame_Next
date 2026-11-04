package com.eypasoft.euframe.commerce.order.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

/** Spring Data 仓储。只被同包的适配器调用。 */
interface OrderShipmentRepository extends JpaRepository<OrderShipmentEntity, Long> {

    /** 订单列表页批量装配发货记录：一次 IN，不逐单查。 */
    List<OrderShipmentEntity> findByOrderIdIn(Collection<Long> orderIds);

    /**
     * 自动确认收货扫描：发出去够久、买家还没确认的。
     *
     * <p>{@code shippedAt < before} 已经蕴含「已发货」，不必再判非空。
     * 走 {@code idx_order_shipment_pending_confirm} 部分索引。</p>
     */
    List<OrderShipmentEntity> findByShippedAtBeforeAndConfirmedAtIsNull(Instant before);
}
