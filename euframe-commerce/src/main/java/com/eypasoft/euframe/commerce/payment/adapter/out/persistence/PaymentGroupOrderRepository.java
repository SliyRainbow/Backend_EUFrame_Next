package com.eypasoft.euframe.commerce.payment.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

/** Spring Data repository for {@link PaymentGroupOrderEntity}. */
interface PaymentGroupOrderRepository
        extends JpaRepository<PaymentGroupOrderEntity, PaymentGroupOrderEntity.Key> {

    List<PaymentGroupOrderEntity> findByIdGroupIdOrderByIdOrderIdAsc(Long groupId);

    List<PaymentGroupOrderEntity> findByIdGroupIdInOrderByIdGroupIdAscIdOrderIdAsc(Collection<Long> groupIds);
}
