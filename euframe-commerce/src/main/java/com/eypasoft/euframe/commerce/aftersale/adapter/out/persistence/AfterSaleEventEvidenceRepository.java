package com.eypasoft.euframe.commerce.aftersale.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

interface AfterSaleEventEvidenceRepository
        extends JpaRepository<AfterSaleEventEvidenceEntity, AfterSaleEventEvidenceEntity.Key> {

    List<AfterSaleEventEvidenceEntity> findByEventIdInOrderByEventIdAscSortOrderAsc(Collection<Long> eventIds);
}
