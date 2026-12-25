package com.eypasoft.euframe.commerce.merchant.adapter.out.persistence;

import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.commerce.merchant.application.port.out.MerchantPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.Merchant;
import com.eypasoft.euframe.commerce.merchant.domain.MerchantEvent;
import com.eypasoft.euframe.commerce.merchant.domain.MerchantTier;
import com.eypasoft.euframe.commerce.merchant.domain.NewMerchant;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 商户主体存储端口的 JPA 实现。
 */
@Component
class JpaMerchantStorageAdapter implements MerchantPersistencePort {

    private final MerchantRepository merchants;
    private final MerchantEventRepository events;
    private final MerchantTierRepository tiers;
    private final Clock clock;

    @Autowired
    JpaMerchantStorageAdapter(MerchantRepository merchants, MerchantEventRepository events,
                              MerchantTierRepository tiers) {
        this(merchants, events, tiers, Clock.systemUTC());
    }

    JpaMerchantStorageAdapter(MerchantRepository merchants, MerchantEventRepository events,
                              MerchantTierRepository tiers, Clock clock) {
        this.merchants = merchants;
        this.events = events;
        this.tiers = tiers;
        this.clock = clock;
    }

    @Override
    public long create(NewMerchant merchant) {
        Instant now = clock.instant();
        // 商户刚开出即为 ACTIVE：它是审核通过的产物，不需要再走一次启用。
        return merchants.save(new MerchantEntity(
                merchant.ownerUserId(), merchant.displayName(),
                MerchantStatus.ACTIVE.name(), merchant.tierCode(), now)).getId();
    }

    @Override
    public boolean existsByOwner(long ownerUserId) {
        return merchants.existsByOwnerUserId(ownerUserId);
    }

    @Override
    public Optional<Merchant> findByOwner(long ownerUserId) {
        return merchants.findByOwnerUserId(ownerUserId).map(JpaMerchantStorageAdapter::toDomain);
    }

    @Override
    public List<Merchant> findAllByIds(Collection<Long> merchantIds) {
        if (merchantIds == null || merchantIds.isEmpty()) return List.of();
        return merchants.findAllById(merchantIds).stream().map(JpaMerchantStorageAdapter::toDomain).toList();
    }

    @Override
    public Merchant save(Merchant merchant) {
        MerchantEntity entity = merchants.findById(merchant.id()).orElseThrow(() ->
                new IllegalStateException("merchant disappeared before save: " + merchant.id()));
        entity.setDisplayName(merchant.displayName());
        entity.setSummary(merchant.summary());
        entity.setLogoUrl(merchant.logoUrl());
        entity.setUpdatedAt(clock.instant());
        return toDomain(merchants.save(entity));
    }

    @Override
    public Optional<Merchant> findByIdForUpdate(long merchantId) {
        return merchants.findByIdForUpdate(merchantId).map(JpaMerchantStorageAdapter::toDomain);
    }

    @Override
    public PageResult<Merchant> findAll(MerchantStatus status, PageWindow window) {
        PageRequest request = PageRequest.of(window.number(), window.size());
        Page<MerchantEntity> page = status == null
                ? merchants.findAllByOrderByIdDesc(request)
                : merchants.findByStatusOrderByIdDesc(status.name(), request);
        return PageResult.of(page.getContent().stream().map(JpaMerchantStorageAdapter::toDomain).toList(),
                window, page.getTotalElements());
    }

    @Override
    public Merchant recordAdministration(Merchant merchant, MerchantEvent event) {
        MerchantEntity entity = merchants.findById(merchant.id()).orElseThrow(() ->
                new IllegalStateException("merchant disappeared before administration: " + merchant.id()));
        entity.setStatus(merchant.status().name());
        entity.setTierCode(merchant.tierCode());
        entity.setUpdatedAt(clock.instant());
        Merchant saved = toDomain(merchants.save(entity));
        events.save(new MerchantEventEntity(event.merchantId(), event.action().name(), event.fromValue(),
                event.toValue(), event.actorUserId(), event.reason()));
        return saved;
    }

    @Override
    public List<MerchantEvent> findEvents(long merchantId) {
        return events.findByMerchantIdOrderByIdAsc(merchantId).stream()
                .map(entity -> new MerchantEvent(entity.getId(), entity.getMerchantId(),
                        MerchantEvent.Action.valueOf(entity.getAction()), entity.getFromValue(), entity.getToValue(),
                        entity.getActorUserId(), entity.getReason(), entity.getCreatedAt()))
                .toList();
    }

    @Override
    public List<MerchantTier> findTiers() {
        return tiers.findAllByOrderByPositionAscCodeAsc().stream()
                .map(entity -> new MerchantTier(entity.getCode(), entity.getDisplayName(),
                        entity.getCommissionRate(), entity.getDescription()))
                .toList();
    }

    private static Merchant toDomain(MerchantEntity entity) {
        return new Merchant(
                entity.getId(),
                entity.getOwnerUserId(),
                entity.getDisplayName(),
                entity.getSummary(),
                entity.getLogoUrl(),
                MerchantStatus.valueOf(entity.getStatus()),
                entity.getTierCode());
    }
}
