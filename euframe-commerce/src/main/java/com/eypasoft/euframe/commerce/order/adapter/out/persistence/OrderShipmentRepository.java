package com.eypasoft.euframe.commerce.order.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

/** Spring Data 仓储。只被同包的适配器调用。 */
interface OrderShipmentRepository extends JpaRepository<OrderShipmentEntity, Long> {

    /** 订单列表页批量装配发货记录：一次 IN，不逐单查。 */
    List<OrderShipmentEntity> findByOrderIdIn(Collection<Long> orderIds);
}
