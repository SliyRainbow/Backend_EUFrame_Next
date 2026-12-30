package com.eypasoft.euframe.commerce.aftersale.adapter.out.persistence;

import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSalePersistencePort;
import com.eypasoft.euframe.commerce.aftersale.domain.AfterSale;
import com.eypasoft.euframe.commerce.domain.AfterSaleStatus;
import com.eypasoft.euframe.commerce.domain.AfterSaleType;
import com.eypasoft.euframe.commerce.domain.RefundProgress;
import com.eypasoft.euframe.commerce.order.domain.OrderActor;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 售后单存储端口的 JPA 实现。职责只有实体与领域互转。 */
@Component
class JpaAfterSaleStorageAdapter implements AfterSalePersistencePort {

    /** 办结的状态，与 {@code uk_after_sale_order_open} 的条件一致。 */
    private static final List<String> FINISHED = List.of(AfterSaleStatus.REFUNDED.name(),
            AfterSaleStatus.WITHDRAWN.name(), AfterSaleStatus.CLOSED.name());

    /** 会被到期推进的状态，与 {@code ck_after_sale_due} 一致。 */
    private static final List<String> WAITING = List.of(AfterSaleStatus.REQUESTED.name(),
            AfterSaleStatus.REJECTED.name(), AfterSaleStatus.AWAITING_RETURN.name(),
            AfterSaleStatus.RETURN_SHIPPED.name());

    private final AfterSaleRepository afterSales;
    private final AfterSaleEventRepository events;
    private final AfterSaleEventEvidenceRepository evidences;
    private final Clock clock;

    @Autowired
    JpaAfterSaleStorageAdapter(AfterSaleRepository afterSales, AfterSaleEventRepository events,
                               AfterSaleEventEvidenceRepository evidences) {
        this(afterSales, events, evidences, Clock.systemUTC());
    }

    JpaAfterSaleStorageAdapter(AfterSaleRepository afterSales, AfterSaleEventRepository events,
                               AfterSaleEventEvidenceRepository evidences, Clock clock) {
        this.afterSales = afterSales;
        this.events = events;
        this.evidences = evidences;
        this.clock = clock;
    }

    @Override
    public AfterSale save(AfterSale afterSale) {
        AfterSaleEntity entity = afterSale.id() == AfterSale.UNSAVED_ID
                ? new AfterSaleEntity(afterSale.orderId(), afterSale.type().name(), afterSale.reason(),
                        afterSale.createdAt())
                : afterSales.findById(afterSale.id()).orElseThrow(() ->
                        new IllegalStateException("after-sale disappeared before save: " + afterSale.id()));
        entity.apply(afterSale.status().name(), afterSale.resolutionNote(), afterSale.dueAt(),
                afterSale.returnDestination(), afterSale.returnCarrier(), afterSale.returnTrackingNo(),
                afterSale.returnShippedAt(), afterSale.closedAt(), clock.instant());
        return toDomain(afterSales.save(entity));
    }

    @Override
    public Optional<AfterSale> findById(long afterSaleId) {
        return afterSales.findById(afterSaleId).map(JpaAfterSaleStorageAdapter::toDomain);
    }

    @Override
    public Optional<AfterSale> findByIdForUpdate(long afterSaleId) {
        return afterSales.findByIdForUpdate(afterSaleId).map(JpaAfterSaleStorageAdapter::toDomain);
    }

    @Override
    public List<AfterSale> findByOrder(long orderId) {
        return afterSales.findByOrderIdOrderByIdDesc(orderId).stream().map(JpaAfterSaleStorageAdapter::toDomain).toList();
    }

    @Override
    public Optional<AfterSale> findOpenByOrder(long orderId) {
        return afterSales.findFirstByOrderIdAndStatusNotIn(orderId, FINISHED).map(JpaAfterSaleStorageAdapter::toDomain);
    }

    @Override
    public PageResult<AfterSale> findByBuyer(long buyerUserId, PageWindow window) {
        return toPage(afterSales.findByBuyer(buyerUserId, request(window)), window);
    }

    @Override
    public PageResult<AfterSale> findByMerchant(long merchantId, AfterSaleStatus status, PageWindow window) {
        return toPage(afterSales.findByMerchant(merchantId, status == null ? null : status.name(), request(window)),
                window);
    }

    @Override
    public PageResult<AfterSale> findByStatus(AfterSaleStatus status, PageWindow window) {
        Page<AfterSaleEntity> page = status == null
                ? afterSales.findAllByOrderByIdDesc(request(window))
                : afterSales.findByStatusOrderByIdDesc(status.name(), request(window));
        return toPage(page, window);
    }

    @Override
    public long countByStatus(AfterSaleStatus status) {
        return status == null ? afterSales.count() : afterSales.countByStatus(status.name());
    }

    @Override
    public List<AfterSale> findOverdue(Instant now, int limit) {
        return afterSales.findOverdue(WAITING, now, Limit.of(limit)).stream()
                .map(JpaAfterSaleStorageAdapter::toDomain).toList();
    }

    @Override
    public void appendEvent(long afterSaleId, AfterSaleStatus from, AfterSaleStatus to, OrderActor actor, Long actorId,
                            String note, List<Long> evidenceAssetIds) {
        AfterSaleEventEntity savedEvent = events.save(new AfterSaleEventEntity(
                afterSaleId, from == null ? null : from.name(), to.name(), actor.name(), actorId, note, null));
        if (evidenceAssetIds != null && !evidenceAssetIds.isEmpty()) {
            List<AfterSaleEventEvidenceEntity> rows = new ArrayList<>(evidenceAssetIds.size());
            for (int i = 0; i < evidenceAssetIds.size(); i++) {
                rows.add(new AfterSaleEventEvidenceEntity(savedEvent.getId(), evidenceAssetIds.get(i), (short) i));
            }
            evidences.saveAll(rows);
        }
    }

    @Override
    public void appendRefundProgress(long afterSaleId, RefundProgress progress, OrderActor actor, Long actorId,
                                     String note) {
        String refunding = AfterSaleStatus.REFUNDING.name();
        events.save(new AfterSaleEventEntity(afterSaleId, refunding, refunding, actor.name(), actorId, note,
                progress.name()));
    }

    @Override
    public List<AfterSaleEventRecord> findEvents(long afterSaleId) {
        List<AfterSaleEventEntity> eventEntities = events.findByAfterSaleIdOrderByIdAsc(afterSaleId);
        if (eventEntities.isEmpty()) {
            return List.of();
        }
        List<Long> eventIds = eventEntities.stream().map(AfterSaleEventEntity::getId).toList();
        Map<Long, List<Long>> evidenceByEvent = new LinkedHashMap<>();
        for (AfterSaleEventEvidenceEntity row : evidences.findByEventIdInOrderByEventIdAscSortOrderAsc(eventIds)) {
            evidenceByEvent.computeIfAbsent(row.getEventId(), ignored -> new ArrayList<>())
                    .add(row.getMediaAssetId());
        }
        return eventEntities.stream()
                .map(entity -> new AfterSaleEventRecord(
                        entity.getFromStatus() == null ? null : AfterSaleStatus.valueOf(entity.getFromStatus()),
                        AfterSaleStatus.valueOf(entity.getToStatus()), OrderActor.valueOf(entity.getActorType()),
                        entity.getActorId(), entity.getNote(),
                        entity.getRefundProgress() == null ? null : RefundProgress.valueOf(entity.getRefundProgress()),
                        entity.getCreatedAt(),
                        evidenceByEvent.getOrDefault(entity.getId(), List.of())))
                .toList();
    }

    private static PageRequest request(PageWindow window) {
        return PageRequest.of(window.number(), window.size());
    }

    private static PageResult<AfterSale> toPage(Page<AfterSaleEntity> page, PageWindow window) {
        return PageResult.of(page.getContent().stream().map(JpaAfterSaleStorageAdapter::toDomain).toList(),
                window, page.getTotalElements());
    }

    private static AfterSale toDomain(AfterSaleEntity entity) {
        return AfterSale.rehydrate(entity.getId(), entity.getOrderId(), AfterSaleType.valueOf(entity.getType()),
                AfterSaleStatus.valueOf(entity.getStatus()), entity.getReason(), entity.getResolutionNote(),
                entity.getDueAt(), entity.getReturnDestination(), entity.getReturnCarrier(),
                entity.getReturnTrackingNo(), entity.getReturnShippedAt(), entity.getCreatedAt(), entity.getClosedAt());
    }
}
