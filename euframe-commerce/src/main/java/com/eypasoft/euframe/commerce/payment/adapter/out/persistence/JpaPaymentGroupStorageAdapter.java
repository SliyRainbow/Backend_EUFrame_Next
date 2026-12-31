package com.eypasoft.euframe.commerce.payment.adapter.out.persistence;

import com.eypasoft.euframe.commerce.payment.application.port.out.PaymentGroupPersistencePort;
import com.eypasoft.euframe.commerce.payment.domain.PaymentGroup;
import com.eypasoft.euframe.commerce.payment.domain.PaymentGroupOrder;
import com.eypasoft.euframe.commerce.payment.domain.PaymentGroupStatus;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** JPA adapter implementing {@link PaymentGroupPersistencePort}. */
@Component
class JpaPaymentGroupStorageAdapter implements PaymentGroupPersistencePort {

    private static final List<String> OPEN = List.of(PaymentGroupStatus.CREATED.name());
    private static final List<String> UNPAID =
            List.of(PaymentGroupStatus.CREATED.name(), PaymentGroupStatus.CANCELLED.name());

    private final PaymentGroupRepository groups;
    private final PaymentGroupOrderRepository groupOrders;

    JpaPaymentGroupStorageAdapter(PaymentGroupRepository groups, PaymentGroupOrderRepository groupOrders) {
        this.groups = groups;
        this.groupOrders = groupOrders;
    }

    @Override
    public PaymentGroup save(PaymentGroup group) {
        boolean isNew = group.id() == PaymentGroup.UNSAVED_ID;
        PaymentGroupEntity entity = isNew
                ? new PaymentGroupEntity(group.outTradeNo(), group.buyerUserId(), group.channel(),
                        group.totalAmount(), group.createdAt())
                : groups.findById(group.id()).orElseThrow(() ->
                        new IllegalStateException("payment group disappeared before save: " + group.id()));
        entity.setStatus(group.status().name());
        entity.setChannelTradeNo(group.channelTradeNo());
        entity.setRawNotify(group.rawNotify());
        entity.setNotifyCount(group.notifyCount());
        entity.setPaidAt(group.paidAt());
        entity.setCancelledAt(group.cancelledAt());
        PaymentGroupEntity saved = groups.save(entity);
        if (isNew) {
            List<PaymentGroupOrder> items = group.orders();
            int size = items.size();
            Long[] orderIds = new Long[size];
            BigDecimal[] shareAmounts = new BigDecimal[size];
            for (int i = 0; i < size; i++) {
                PaymentGroupOrder item = items.get(i);
                orderIds[i] = item.orderId();
                shareAmounts[i] = item.shareAmount();
            }
            groupOrders.insertBatch(saved.getId(), orderIds, shareAmounts);
            return toDomain(saved, items);
        }
        return toDomain(saved, loadOrders(saved.getId()));
    }

    @Override
    public Optional<PaymentGroup> findById(long groupId) {
        return groups.findById(groupId).map(entity -> toDomain(entity, loadOrders(entity.getId())));
    }

    @Override
    public Optional<PaymentGroup> findByOutTradeNo(String outTradeNo) {
        return groups.findByOutTradeNo(outTradeNo).map(entity -> toDomain(entity, loadOrders(entity.getId())));
    }

    @Override
    public List<PaymentGroup> findOpenByOrder(long orderId) {
        return hydrateAll(groups.findByOrderIdAndStatusInOrderByIdDesc(orderId, OPEN, Limit.unlimited()));
    }

    @Override
    public List<PaymentGroup> findOpenByOrderIds(Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) return List.of();
        return hydrateAll(groups.findByOrderIdInAndStatusInOrderByIdDesc(orderIds, OPEN));
    }

    @Override
    public void cancelOpenByOrderIds(Collection<Long> orderIds, Long excludeGroupId, Instant cancelledAt) {
        if (orderIds == null || orderIds.isEmpty()) return;
        if (excludeGroupId == null) {
            groups.cancelOpenByOrderIds(orderIds, PaymentGroupStatus.CREATED.name(),
                    PaymentGroupStatus.CANCELLED.name(), cancelledAt);
        } else {
            groups.cancelOpenByOrderIdsExcluding(orderIds, excludeGroupId, PaymentGroupStatus.CREATED.name(),
                    PaymentGroupStatus.CANCELLED.name(), cancelledAt);
        }
    }

    @Override
    public void cancelByIds(Collection<Long> groupIds, Instant cancelledAt) {
        if (groupIds == null || groupIds.isEmpty()) return;
        groups.cancelByIds(groupIds, PaymentGroupStatus.CREATED.name(),
                PaymentGroupStatus.CANCELLED.name(), cancelledAt);
    }

    @Override
    public List<PaymentGroup> findUnpaidByOrder(long orderId, int limit) {
        return hydrateAll(groups.findByOrderIdAndStatusInOrderByIdDesc(orderId, UNPAID, Limit.of(limit)));
    }

    private List<PaymentGroupOrder> loadOrders(long groupId) {
        return groupOrders.findByIdGroupIdOrderByIdOrderIdAsc(groupId).stream()
                .map(row -> new PaymentGroupOrder(row.getOrderId(), row.getShareAmount()))
                .toList();
    }

    private List<PaymentGroup> hydrateAll(List<PaymentGroupEntity> entities) {
        if (entities.isEmpty()) {
            return List.of();
        }
        List<Long> ids = entities.stream().map(PaymentGroupEntity::getId).toList();
        Map<Long, List<PaymentGroupOrder>> byGroup = new LinkedHashMap<>();
        for (PaymentGroupOrderEntity row : groupOrders.findByIdGroupIdInOrderByIdGroupIdAscIdOrderIdAsc(ids)) {
            byGroup.computeIfAbsent(row.getGroupId(), ignored -> new ArrayList<>())
                    .add(new PaymentGroupOrder(row.getOrderId(), row.getShareAmount()));
        }
        List<PaymentGroup> result = new ArrayList<>(entities.size());
        for (PaymentGroupEntity entity : entities) {
            List<PaymentGroupOrder> items = byGroup.getOrDefault(entity.getId(), List.of());
            result.add(toDomain(entity, items));
        }
        return result;
    }

    private static PaymentGroup toDomain(PaymentGroupEntity entity, List<PaymentGroupOrder> items) {
        return PaymentGroup.rehydrate(
                entity.getId(),
                entity.getOutTradeNo(),
                entity.getBuyerUserId(),
                entity.getChannel(),
                entity.getTotalAmount(),
                items,
                PaymentGroupStatus.valueOf(entity.getStatus()),
                entity.getChannelTradeNo(),
                entity.getRawNotify(),
                entity.getNotifyCount() == null ? 0 : entity.getNotifyCount(),
                entity.getCreatedAt(),
                entity.getPaidAt(),
                entity.getCancelledAt()
        );
    }
}
